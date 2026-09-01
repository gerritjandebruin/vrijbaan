package nl.vrijbaan.core.ndw

import java.io.InputStream
import javax.xml.parsers.SAXParserFactory
import nl.vrijbaan.core.model.MatrixSignal
import nl.vrijbaan.core.model.SignalAspect
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/**
 * Parser voor de NDW-feed "Matrixsignaalinformatie" (DATEX II v2, VmsPublication).
 *
 * De feed is een groot XML-document met per matrixbord een `vmsUnit`-element:
 *
 * ```xml
 * <vmsUnit>
 *   <vmsUnitReference targetClass="VmsUnitTable" id="...unit-id..."/>
 *   <vms index="0">
 *     ... <pictogramDescription>lane_closed</pictogramDescription> ...
 *   </vms>
 * </vmsUnit>
 * ```
 *
 * De parser is bewust tolerant: hij leunt alleen op elementnamen
 * (namespace-onafhankelijk, via localName) en niet op de exacte nesting,
 * omdat NDW-schemaversies daarin kunnen verschillen. SAX is gekozen omdat de
 * feed te groot is om als DOM in het geheugen van een telefoon te laden, en
 * omdat org.xml.sax zowel op Android als op de JVM beschikbaar is.
 */
object MsiParser {

    /** @param observer Optionele extra handler (diagnostiek) die meeluistert. */
    fun parse(input: InputStream, observer: DefaultHandler? = null): List<MatrixSignal> {
        val handler = MsiHandler()
        val factory = SAXParserFactory.newInstance()
        factory.isNamespaceAware = true
        val root = if (observer == null) handler else MultiplexHandler(handler, observer)
        factory.newSAXParser().parse(input, root)
        return handler.signals
    }

    private class MsiHandler : DefaultHandler() {
        val signals = mutableListOf<MatrixSignal>()

        private var publicationTime: String? = null

        private var inUnit = false
        private var unitId: String? = null
        private var descriptions = mutableListOf<String>()
        private var speedKmh: Int? = null

        private var currentText = StringBuilder()
        private var captureText = false

        private fun name(localName: String, qName: String): String =
            localName.ifEmpty { qName.substringAfter(':') }

        override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
            when (val n = name(localName, qName)) {
                "vmsUnit" -> {
                    inUnit = true
                    unitId = null
                    descriptions = mutableListOf()
                    speedKmh = null
                }
                "vmsUnitReference" -> if (inUnit) {
                    unitId = attributes.getValue("id") ?: unitId
                }
                "publicationTime", "pictogramDescription" -> {
                    captureText = true
                    currentText = StringBuilder()
                }
                else -> if (inUnit && n.contains("speed", ignoreCase = true)) {
                    captureText = true
                    currentText = StringBuilder()
                }
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (captureText) currentText.appendRange(ch, start, start + length)
        }

        override fun endElement(uri: String, localName: String, qName: String) {
            val n = name(localName, qName)
            val text = currentText.toString().trim()
            when {
                n == "publicationTime" -> publicationTime = text.ifEmpty { publicationTime }
                n == "pictogramDescription" && inUnit -> if (text.isNotEmpty()) descriptions.add(text)
                inUnit && n.contains("speed", ignoreCase = true) -> {
                    text.toDoubleOrNull()?.let { speedKmh = it.toInt() }
                }
                n == "vmsUnit" -> {
                    val id = unitId
                    if (id != null) {
                        signals.add(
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
         * Eén bord kan meerdere pictogrammen melden; de meest restrictieve wint.
         */
        private fun dominantAspect(descriptions: List<String>): SignalAspect {
            if (descriptions.isEmpty()) return SignalAspect.BLANK
            val aspects = descriptions.map(SignalAspect.Companion::fromPictogramDescription)
            val priority = listOf(
                SignalAspect.RED_CROSS,
                SignalAspect.MERGE_LEFT,
                SignalAspect.MERGE_RIGHT,
                SignalAspect.SPEED_LIMIT,
                SignalAspect.END_OF_RESTRICTIONS,
                SignalAspect.BLANK,
                SignalAspect.UNKNOWN,
            )
            return priority.first { it in aspects }
        }
    }
}
