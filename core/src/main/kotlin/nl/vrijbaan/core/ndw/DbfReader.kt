package nl.vrijbaan.core.ndw

import java.io.DataInputStream
import java.io.InputStream
import java.nio.charset.Charset

/**
 * Minimale lezer voor dBASE-tabellen (.dbf), het formaat waarin NDW de VILD
 * publiceert. Alleen wat daarvoor nodig is: veldnamen en tekstwaarden,
 * zonder memo's of indexen. Verwijderde records (eerste byte `*`) worden
 * overgeslagen.
 *
 * @param charset VILD gebruikt codepagina 1252 (byte 29 = 0x57).
 */
object DbfReader {

    fun read(input: InputStream, charset: Charset = Charset.forName("windows-1252")): List<Map<String, String>> {
        val data = DataInputStream(input.buffered())
        val header = ByteArray(32)
        data.readFully(header)
        val recordCount = le32(header, 4)
        val headerLength = le16(header, 8)
        val recordLength = le16(header, 10)

        val fields = mutableListOf<Pair<String, Int>>()
        var consumed = 32
        while (true) {
            val first = data.readUnsignedByte()
            consumed++
            if (first == 0x0D) break
            val rest = ByteArray(31)
            data.readFully(rest)
            consumed += 31
            val descriptor = byteArrayOf(first.toByte()) + rest
            val name = String(descriptor, 0, 11, Charsets.US_ASCII).substringBefore('\u0000').trim()
            fields.add(name to (descriptor[16].toInt() and 0xFF))
        }
        // Geen skipNBytes: :core draait ook op Android, waar dat pas sinds API 33 bestaat.
        data.readFully(ByteArray((headerLength - consumed).coerceAtLeast(0)))

        val record = ByteArray(recordLength)
        return buildList(recordCount) {
            repeat(recordCount) {
                data.readFully(record)
                if (record[0] == '*'.code.toByte()) return@repeat
                var offset = 1
                val row = LinkedHashMap<String, String>(fields.size)
                for ((name, length) in fields) {
                    row[name] = String(record, offset, length, charset).trim()
                    offset += length
                }
                add(row)
            }
        }
    }

    private fun le16(b: ByteArray, at: Int) = (b[at].toInt() and 0xFF) or ((b[at + 1].toInt() and 0xFF) shl 8)

    private fun le32(b: ByteArray, at: Int) = le16(b, at) or (le16(b, at + 2) shl 16)
}
