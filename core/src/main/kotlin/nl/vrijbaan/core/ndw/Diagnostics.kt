package nl.vrijbaan.core.ndw

import java.io.File
import java.io.FilterInputStream
import java.io.InputStream
import java.io.OutputStream
import org.xml.sax.Attributes
import org.xml.sax.helpers.DefaultHandler

/**
 * Hulpmiddelen om de échte NDW-feeds te doorgronden. De parsers in dit
 * project zijn gebouwd op de gedocumenteerde DATEX II-structuur; deze
 * diagnostiek (gebruikt door tools/ValidateFeeds.kt) laat zien waar de
 * werkelijkheid daarvan afwijkt: welke elementnamen komen er echt voor, en
 * hoe zien de eerste kilobytes van het document eruit.
 */

/** Telt hoe vaak elke elementnaam (localName) voorkomt. */
class ElementHistogram : DefaultHandler() {
    private val counts = mutableMapOf<String, Int>()

    override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) {
        val name = localName.ifEmpty { qName.substringAfter(':') }
        counts.merge(name, 1, Int::plus)
    }

    fun top(n: Int): List<Pair<String, Int>> =
        counts.entries.sortedByDescending { it.value }.take(n).map { it.key to it.value }
}

/** Stuurt SAX-events door naar meerdere handlers (domeinparser + diagnostiek). */
class MultiplexHandler(private vararg val handlers: DefaultHandler) : DefaultHandler() {
    override fun startDocument() = handlers.forEach { it.startDocument() }
    override fun endDocument() = handlers.forEach { it.endDocument() }
    override fun startElement(uri: String, localName: String, qName: String, attributes: Attributes) =
        handlers.forEach { it.startElement(uri, localName, qName, attributes) }

    override fun endElement(uri: String, localName: String, qName: String) =
        handlers.forEach { it.endElement(uri, localName, qName) }

    override fun characters(ch: CharArray, start: Int, length: Int) =
        handlers.forEach { it.characters(ch, start, length) }
}

/**
 * Schrijft de eerste [limitBytes] van de (gedecomprimeerde) stream naar
 * [target] terwijl de stream gewoon gelezen wordt — zo levert één download
 * zowel de parse als een inspecteerbaar sample op.
 */
fun InputStream.sampleTo(target: File, limitBytes: Int = 512 * 1024): InputStream {
    target.parentFile?.mkdirs()
    val out: OutputStream = target.outputStream()
    var written = 0
    return object : FilterInputStream(this) {
        private fun capture(b: ByteArray, off: Int, len: Int) {
            if (written < limitBytes && len > 0) {
                val n = minOf(len, limitBytes - written)
                out.write(b, off, n)
                written += n
            }
        }

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) capture(byteArrayOf(b.toByte()), 0, 1)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) capture(b, off, n)
            return n
        }

        override fun close() {
            runCatching { out.close() }
            super.close()
        }
    }
}
