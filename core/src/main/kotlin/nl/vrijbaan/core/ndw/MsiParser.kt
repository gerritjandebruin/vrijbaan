package nl.vrijbaan.core.ndw

import java.io.InputStream
import javax.xml.parsers.SAXParserFactory
import nl.vrijbaan.core.model.Carriageway
import nl.vrijbaan.core.model.MatrixSignal
import nl.vrijbaan.core.model.SignalAspect
import nl.vrijbaan.core.model.SignalLocation
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/**
 * Parser voor de NDW-feed "Matrixsignaalinformatie".
 *
 * De live feed (waargenomen 2026-08) is géén DATEX II maar een eigen
 * NDW-formaat (`NdwVms`): een lijst `event`-elementen die elk één
 * bordwijziging beschrijven, mét locatie:
 *
 * ```xml
 * <event>
 *   <ts_state>2026-08-28T10:38:12Z</ts_state>
 *   <sign_id>...</sign_id>
 *   <lanelocation>
 *     <road>A2</road><carriageway>R</carriageway><lane>1</lane><km>57.435</km>
 *   </lanelocation>
 *   <display><lane_closed/></display>   <!-- of <speedlimit>50</speedlimit> -->
 * </event>
 * ```
 *
 * Waargenomen displaywaarden: blank, speedlimit, lane_closed, lane_open,
 * restriction_end, lane_closed_ahead, merge_left, merge_right.
 *
 * Elk bord staat in de live feed (2026-10) als twee events met dezelfde
 * sign_id: één met alleen de `lanelocation` (vaak maanden oud) en één met
 * alleen de `display`. Die worden per sign_id samengevoegd; zonder dat
 * samenvoegen heeft geen enkel bord een locatie. Meerdere displays voor
 * hetzelfde bord: laatste wint (de feed is chronologisch).
 *
 * De rijbaan is `R` of `L` voor de hoofdrijbanen; kleine letters (`m`,
 * `n`, `r`, ...) zijn verbindingswegen en parallelbanen en blijven
 * [Carriageway.UNKNOWN].
 *
 * De oudere DATEX II-vorm (VmsPublication met `vmsUnit`/`pictogramDescription`)
 * wordt door dezelfde handler nog herkend, zodat de parser blijft werken als
 * NDW ooit teruggaat naar het gedocumenteerde formaat.
 */
object MsiParser {

    /** @param observer Optionele extra handler (diagnostiek) die meeluistert. */
    fun parse(input: InputStream, observer: DefaultHandler? = null): List<MatrixSignal> {
        val handler = MsiHandler()
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = true
        val root = if (observer == null) handler else MultiplexHandler(handler, observer)
        factory.newSAXParser().parse(input, root)
        return handler.result()
    }

    private class MsiHandler : DefaultHandler() {
        private val datexSignals = mutableListOf<MatrixSignal>()
        private val eventSignals = LinkedHashMap<String, MatrixSignal>()

        private val eventLocations = HashMap<String, SignalLocation>()

        fun result(): List<MatrixSignal> = datexSignals + eventSignals.values.map { signal ->
            if (signal.location != null) signal else signal.copy(location = eventLocations[signal.unitId])
        }

        // -- NdwVms-eventformaat --
        private var inEvent = false
        private var signId: String? = null
        private var tsState: String? = null
        private var road: String? = null
        private var carriageway = Carriageway.UNKNOWN
        private var lane: Int? = null
        private var km: Double? = null
        private var hasLocation = false
        private var inDisplay = false
        private var displayName: String? = null
        private var displayText: String? = null

        // -- DATEX II-formaat (fallback) --
        private var publicationTime: String? = null
        private var inUnit = false
        private var unitId: String? = null
        private var descriptions = mutableListOf<String>()
        private var speedKmh: Int? = null

        private var currentText = StringBuilder()
        private var captureText = false

        private fun name(localName: String, qName: String): String =
            localName.ifEmpty { qName.substringAfter(':') }

        private fun startCapture() {
            captureText = true
            currentText = StringBuilder()
        }

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            val n = name(localName, qName)
            when {
                n == "event" -> {
                    inEvent = true
                    signId = null
                    tsState = null
                    road = null
                    carriageway = Carriageway.UNKNOWN
                    lane = null
                    km = null
                    hasLocation = false
                    inDisplay = false
                    displayName = null
                    displayText = null
                }
                n == "display" && inEvent -> inDisplay = true
                n == "lanelocation" && inEvent -> hasLocation = true
                inDisplay -> {
                    // Het kindelement ván <display> ís de displaywaarde
                    // (bijv. <lane_closed/>); speedlimit heeft de snelheid als tekst.
                    displayName = n
                    startCapture()
                }
                inEvent && n in setOf("sign_id", "ts_state", "road", "carriageway", "lane", "km") -> startCapture()

                n == "vmsUnit" -> {
                    inUnit = true
                    unitId = null
                    descriptions = mutableListOf()
                    speedKmh = null
                }
                n == "vmsUnitReference" && inUnit -> unitId = attributes.getValue("id") ?: unitId
                n == "publicationTime" || n == "pictogramDescription" -> startCapture()
                inUnit && n.contains("speed", ignoreCase = true) -> startCapture()
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (captureText) currentText.appendRange(ch, start, start + length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            val n = name(localName, qName)
            val text = currentText.toString().trim()
            when {
                inEvent && n == "sign_id" -> signId = text.ifEmpty { null }
                inEvent && n == "ts_state" -> tsState = text.ifEmpty { null }
                inEvent && n == "road" -> road = text.ifEmpty { null }
                inEvent && n == "carriageway" -> carriageway = when {
                    text == "R" || text.equals("right", ignoreCase = true) -> Carriageway.RIGHT
                    text == "L" || text.equals("left", ignoreCase = true) -> Carriageway.LEFT
                    else -> Carriageway.UNKNOWN
                }
                inEvent && n == "lane" -> lane = Regex("""\d+""").find(text)?.value?.toIntOrNull()
                inEvent && n == "km" -> km = text.replace(',', '.').toDoubleOrNull()
                n == "display" -> inDisplay = false
                inDisplay && n == displayName -> displayText = text.ifEmpty { null }
                n == "event" -> {
                    val id = signId
                    val display = displayName
                    val location = if (hasLocation) {
                        SignalLocation(road = road, kilometer = km, lane = lane, carriageway = carriageway)
                    } else {
                        null
                    }
                    if (id != null && location != null) eventLocations[id] = location
                    if (id != null && display != null) {
                        eventSignals[id] = MatrixSignal(
                            unitId = id,
                            aspect = SignalAspect.fromPictogramDescription(display),
                            speedLimitKmh = displayText?.toDoubleOrNull()?.toInt(),
                            rawDescriptions = listOf(display),
                            publicationTime = tsState,
                            // Ontbreekt hier, dan komt hij uit het locatie-event (zie result()).
                            location = location,
                        )
                    }
                    inEvent = false
                }

                n == "publicationTime" -> publicationTime = text.ifEmpty { publicationTime }
                n == "pictogramDescription" && inUnit -> if (text.isNotEmpty()) descriptions.add(text)
                inUnit && n.contains("speed", ignoreCase = true) -> {
                    text.toDoubleOrNull()?.let { speedKmh = it.toInt() }
                }
                n == "vmsUnit" -> {
                    unitId?.let { id ->
                        datexSignals.add(
                            MatrixSignal(
                                unitId = id,
                                aspect = dominantAspect(descriptions),
                                speedLimitKmh = speedKmh,
                                rawDescriptions = descriptions.toList(),
                                publicationTime = publicationTime,
                            ),
                        )
                    }
                    inUnit = false
                }
            }
            captureText = false
        }

        /**
         * Eén DATEX II-bord kan meerdere pictogrammen melden; de meest
         * restrictieve wint.
         */
        private fun dominantAspect(descriptions: List<String>): SignalAspect {
            if (descriptions.isEmpty()) return SignalAspect.BLANK
            val aspects = descriptions.map(SignalAspect.Companion::fromPictogramDescription)
            return SignalAspect.entries.first { it in aspects }
        }
    }
}
