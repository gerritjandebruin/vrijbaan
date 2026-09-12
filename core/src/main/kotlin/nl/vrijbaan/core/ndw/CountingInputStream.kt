package nl.vrijbaan.core.ndw

import java.io.FilterInputStream
import java.io.InputStream

/**
 * Telt hoeveel bytes er daadwerkelijk over de verbinding komen.
 *
 * Moet om de rúwe stream zitten, vóór het uitpakken: de feeds zijn
 * gzip-gecomprimeerd, dus alleen dáár staat wat het mobiele abonnement kost.
 */
class CountingInputStream(source: InputStream) : FilterInputStream(source) {

    @Volatile
    var bytesRead: Long = 0L
        private set

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) bytesRead++
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) bytesRead += n
        return n
    }

    override fun skip(n: Long): Long {
        val skipped = super.skip(n)
        if (skipped > 0) bytesRead += skipped
        return skipped
    }
}
