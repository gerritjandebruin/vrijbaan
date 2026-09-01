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
 * genegeerd; per locatie wordt het gemiddelde over de rijstroken genomen.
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
        private var speeds = mutableListOf<Double>()
        private var flowSum = 0
        private var hasFlow = false
        private var measurementTime: String? = null

        private var currentText = StringBuilder()
        private var captureText = false

        private fun name(localName: String, qName: String): String =
            localName.ifEmpty { qName.substringAfter(':') }

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            when (name(localName, qName)) {
                "siteMeasurements" -> {
                    inSite = true
                    siteId = null
                    speeds = mutableListOf()
                    flowSum = 0
                    hasFlow = false
                    measurementTime = null
                }
                "measurementSiteReference" -> if (inSite) {
                    siteId = attributes.getValue("id") ?: siteId
                }
                "measurementTimeDefault", "speed", "vehicleFlowRate" -> {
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
                "speed" -> if (inSite) {
                    text.toDoubleOrNull()?.takeIf { it >= 0 }?.let(speeds::add)
                }
                "vehicleFlowRate" -> if (inSite) {
                    text.toDoubleOrNull()?.takeIf { it >= 0 }?.let {
                        flowSum += it.toInt()
                        hasFlow = true
                    }
                }
                "siteMeasurements" -> {
                    val id = siteId
                    if (id != null) {
                        measurements.add(
                            SpeedMeasurement(
                                siteId = id,
                                averageSpeedKmh = speeds.takeIf { it.isNotEmpty() }?.average(),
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
