package nl.vrijbaan.core.ndw

import java.io.InputStream
import javax.xml.parsers.SAXParserFactory
import nl.vrijbaan.core.model.SpeedMeasurement
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/**
 * Parser voor de NDW-feed "trafficspeed" (DATEX II v2, MeasuredDataPublication).
 *
 * Per meetlocatie (`siteMeasurements`) publiceert NDW o.a. de gemiddelde
 * snelheid per rijstrook (`basicData xsi:type="TrafficSpeed"` → `speed`) en
 * de intensiteit (`TrafficFlow` → `vehicleFlowRate`):
 *
 * ```xml
 * <siteMeasurements>
 *   <measurementSiteReference targetClass="MeasurementSiteRecord"
 *                             id="RWS01_MONIBAS_0021hrl0088ra"/>
 *   <measurementTimeDefault>2026-08-28T07:00:00Z</measurementTimeDefault>
 *   <measuredValue index="1">
 *     ... <speed>93.0</speed> ...
 *   </measuredValue>
 * </siteMeasurements>
 * ```
 *
 * Net als [MsiParser] leunt deze parser alleen op elementnamen, niet op de
 * exacte nesting, en streamt hij (SAX) omdat de feed vele duizenden locaties
 * bevat. Snelheden kleiner dan 0 (NDW gebruikt -1 voor "geen meting") worden
 * genegeerd.
 *
 * Per locatie publiceert NDW een snelheid per rijstrook én per voertuigklasse
 * (lengtecategorie). Een kaal gemiddelde daarover laat één vrachtwagen op een
 * lege strook even zwaar wegen als honderd auto's op de middenstrook, en zat
 * daardoor structureel naast wat je onderweg zelf rijdt. Daarom weegt elke
 * waarde mee naar `numberOfInputValuesUsed` (het aantal voertuigen waarover
 * NDW middelde); waarden zonder voertuigen tellen niet mee.
 *
 * De snelweglussen (MONIBAS) geven dat attribuut niet mee, maar publiceren
 * per strook een intensiteit direct gevolgd door de snelheid (index 1 flow
 * strook 1, index 2 snelheid strook 1, ...). Daar weegt de snelheid mee naar
 * de intensiteit die er vlak voor staat. Is geen van beide bekend, dan telt
 * de waarde als één voertuig.
 *
 * Waarden met `<dataError>true</dataError>` (live ca. 80% van de MONICA- en
 * provinciale meetpunten, "Geen data") tellen nergens mee, ook niet als
 * intensiteit 0: anders lijkt een kapotte lus een lege weg.
 */
object TrafficSpeedParser {

    /** @param observer Optionele extra handler (diagnostiek) die meeluistert. */
    fun parse(input: InputStream, observer: DefaultHandler? = null): List<SpeedMeasurement> {
        val handler = SpeedHandler()
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = true
        val root = if (observer == null) handler else MultiplexHandler(handler, observer)
        factory.newSAXParser().parse(input, root)
        return handler.measurements
    }

    private class SpeedHandler : DefaultHandler() {
        val measurements = mutableListOf<SpeedMeasurement>()

        private var inSite = false
        private var siteId: String? = null
        private var weightedSpeedSum = 0.0
        private var speedWeight = 0.0
        private var flowSum = 0
        private var hasFlow = false
        private var measurementTime: String? = null

        // Per meetwaarde (averageVehicleSpeed of vehicleFlow).
        private var valueError = false
        private var pendingWeight: Int? = null
        private var pendingSpeed: Double? = null
        private var pendingFlow: Double? = null

        /** Intensiteit van de vorige meetwaarde, als gewicht voor de snelheid die erop volgt. */
        private var precedingFlow: Int? = null

        private var currentText = StringBuilder()
        private var captureText = false

        private fun name(localName: String, qName: String): String =
            localName.ifEmpty { qName.substringAfter(':') }

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            when (name(localName, qName)) {
                "siteMeasurements" -> {
                    inSite = true
                    siteId = null
                    weightedSpeedSum = 0.0
                    speedWeight = 0.0
                    flowSum = 0
                    hasFlow = false
                    measurementTime = null
                    precedingFlow = null
                }
                "measurementSiteReference" -> if (inSite) {
                    siteId = attributes.getValue("id") ?: siteId
                }
                "averageVehicleSpeed" -> {
                    valueError = false
                    pendingSpeed = null
                    pendingWeight = attributes.getValue("numberOfInputValuesUsed")?.trim()?.toIntOrNull()
                }
                "vehicleFlow" -> {
                    valueError = false
                    pendingFlow = null
                }
                "measurementTimeDefault", "speed", "vehicleFlowRate", "dataError" -> {
                    captureText = true
                    currentText = StringBuilder()
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (captureText) currentText.appendRange(ch, start, start + length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            val text = currentText.toString().trim()
            when (name(localName, qName)) {
                "measurementTimeDefault" -> if (inSite && text.isNotEmpty()) measurementTime = text
                "dataError" -> if (text.equals("true", ignoreCase = true)) valueError = true
                "speed" -> pendingSpeed = text.toDoubleOrNull()
                "vehicleFlowRate" -> pendingFlow = text.toDoubleOrNull()
                "vehicleFlow" -> if (inSite) {
                    val flow = pendingFlow?.takeIf { !valueError && it >= 0 }?.toInt()
                    if (flow != null) {
                        flowSum += flow
                        hasFlow = true
                    }
                    precedingFlow = flow
                }
                "averageVehicleSpeed" -> if (inSite) {
                    val speed = pendingSpeed
                    val weight = pendingWeight ?: precedingFlow ?: 1
                    if (!valueError && speed != null && speed >= 0 && weight > 0) {
                        weightedSpeedSum += speed * weight
                        speedWeight += weight
                    }
                    precedingFlow = null
                }
                "siteMeasurements" -> {
                    val id = siteId
                    if (id != null) {
                        measurements.add(
                            SpeedMeasurement(
                                siteId = id,
                                averageSpeedKmh = if (speedWeight > 0) weightedSpeedSum / speedWeight else null,
                                flowVehiclesPerHour = if (hasFlow) flowSum else null,
                                measurementTime = measurementTime,
                            ),
                        )
                    }
                    inSite = false
                }
            }
            captureText = false
        }
    }
}
