package nl.vrijbaan.core.ndw

import java.io.InputStream
import javax.xml.parsers.SAXParserFactory
import nl.vrijbaan.core.model.Carriageway
import nl.vrijbaan.core.model.LocationTable
import nl.vrijbaan.core.model.SiteLocation
import nl.vrijbaan.core.model.SiteNameParser
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/**
 * Parser voor de NDW-configuratietabel "measurement" (DATEX II v2,
 * MeasurementSiteTablePublication): de statische beschrijving van alle
 * meetlocaties waar de trafficspeed-feed naar verwijst.
 *
 * ```xml
 * <measurementSiteRecord id="RWS01_MONIBAS_0021hrl0088ra" version="1">
 *   <measurementSiteName><values><value lang="nl">A2 links 8.8</value></values></measurementSiteName>
 *   <measurementSiteLocation xsi:type="Point">
 *     <supplementaryPositionalDescription>
 *       <affectedCarriagewayAndLanes>
 *         <carriageway>mainCarriagewayLeft</carriageway>
 *       </affectedCarriagewayAndLanes>
 *     </supplementaryPositionalDescription>
 *     <locationForDisplay>
 *       <latitude>52.123</latitude><longitude>4.987</longitude>
 *     </locationForDisplay>
 *   </measurementSiteLocation>
 * </measurementSiteRecord>
 * ```
 *
 * Zelfde parseerstijl als [TrafficSpeedParser]: streamend (SAX, de tabel
 * bevat tienduizenden records) en tolerant — alleen elementnamen, geen
 * aannames over exacte nesting. Records zijn in de praktijk wisselend
 * volledig; ontbrekende velden blijven null en worden later aangevuld door
 * [LocationTable.resolve].
 *
 * Records met een ander `measurementSiteLocation xsi:type` dan `Point`
 * worden overgeslagen. Dat zijn (live ca. 75%) reistijdtrajecten
 * (`ItineraryByIndexedLocations`): die komen nooit voor in de
 * trafficspeed-feed, en hun weergavecoördinaat ligt aan het eind van het
 * traject terwijl de naam bij het begin hoort. Als referentie voor
 * GPS-koppeling zetten ze je honderden meters verkeerd.
 */
object MeasurementSiteTableParser {

    /** @param observer Optionele extra handler (diagnostiek) die meeluistert. */
    fun parse(input: InputStream, observer: DefaultHandler? = null): LocationTable {
        val handler = SiteTableHandler()
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = true
        val root = if (observer == null) handler else MultiplexHandler(handler, observer)
        factory.newSAXParser().parse(input, root)
        return LocationTable(handler.sites)
    }

    private const val XSI_NAMESPACE = "http://www.w3.org/2001/XMLSchema-instance"

    private class SiteTableHandler : DefaultHandler() {
        val sites = mutableMapOf<String, SiteLocation>()

        private var inRecord = false
        private var siteId: String? = null
        private var name: String? = null
        private var road: String? = null
        private var carriageway = Carriageway.UNKNOWN
        private var kilometer: Double? = null
        private var latitude: Double? = null
        private var longitude: Double? = null
        private var isItinerary = false

        private var inSiteName = false

        private var currentText = StringBuilder()
        private var captureText = false

        private fun name(localName: String, qName: String): String =
            localName.ifEmpty { qName.substringAfter(':') }

        private fun startCapture() {
            captureText = true
            currentText = StringBuilder()
        }

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            when (val n = name(localName, qName)) {
                "measurementSiteRecord" -> {
                    inRecord = true
                    siteId = attributes.getValue("id")
                    name = null
                    road = null
                    carriageway = Carriageway.UNKNOWN
                    kilometer = null
                    latitude = null
                    longitude = null
                    isItinerary = false
                }
                "measurementSiteLocation" -> if (inRecord) {
                    val type = attributes.getValue(XSI_NAMESPACE, "type") ?: attributes.getValue("xsi:type")
                    isItinerary = type != null && type.substringAfter(':') != "Point"
                }
                "measurementSiteName" -> inSiteName = inRecord
                "value" -> if (inSiteName && name == null) startCapture()
                "roadNumber", "roadName", "carriageway", "latitude", "longitude" -> if (inRecord) startCapture()
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (captureText) currentText.appendRange(ch, start, start + length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            val n = name(localName, qName)
            val text = currentText.toString().trim()
            when {
                n == "measurementSiteName" -> inSiteName = false
                !inRecord -> Unit
                n == "value" && inSiteName -> if (text.isNotEmpty() && name == null) name = text
                n == "roadNumber" || n == "roadName" -> if (text.isNotEmpty() && road == null) {
                    road = text.uppercase().replace(" ", "")
                }
                n == "carriageway" -> carriageway = when {
                    text.contains("left", ignoreCase = true) -> Carriageway.LEFT
                    text.contains("right", ignoreCase = true) -> Carriageway.RIGHT
                    else -> carriageway
                }
                n == "latitude" -> text.toDoubleOrNull()?.let { latitude = it }
                n == "longitude" -> text.toDoubleOrNull()?.let { longitude = it }
                n == "measurementSiteRecord" -> {
                    siteId?.takeIf { !isItinerary }?.let { id ->
                        // In de live tabel blijkt de naam de betrouwbaarste bron
                        // voor weg/kilometer/rijbaan; expliciete elementen (zoals
                        // roadNumber) winnen waar aanwezig. De afstandselementen
                        // (offsetDistance e.d.) zijn bewust genegeerd: die
                        // beschrijven de offset t.o.v. een AlertC-punt, niet de
                        // hectometrering.
                        val fromName = name?.let(SiteNameParser::parse)
                        sites[id] = SiteLocation(
                            road = road ?: fromName?.road,
                            carriageway = carriageway.takeIf { it != Carriageway.UNKNOWN }
                                ?: fromName?.carriageway
                                ?: Carriageway.UNKNOWN,
                            kilometer = kilometer ?: fromName?.kilometer,
                            latitude = latitude,
                            longitude = longitude,
                            name = name,
                        )
                    }
                    inRecord = false
                }
            }
            captureText = false
        }
    }
}
