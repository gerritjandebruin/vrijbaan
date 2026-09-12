package nl.vrijbaan.core.ndw

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ConditionalCacheTest {

    private val url = NdwFeeds.MATRIX_SIGNALS

    @Test
    fun `zonder eerdere respons geen voorwaardelijke headers`() {
        assertTrue(ConditionalCache().requestHeaders(url).isEmpty())
    }

    @Test
    fun `onthoudt ETag en Last-Modified voor de volgende aanvraag`() {
        val cache = ConditionalCache()
        cache.remember(url, eTag = "\"abc123\"", lastModified = "Fri, 12 Sep 2026 09:00:00 GMT")
        assertEquals(
            mapOf(
                "If-None-Match" to "\"abc123\"",
                "If-Modified-Since" to "Fri, 12 Sep 2026 09:00:00 GMT",
            ),
            cache.requestHeaders(url),
        )
    }

    @Test
    fun `stuurt alleen de header die de server gaf`() {
        val cache = ConditionalCache()
        cache.remember(url, eTag = null, lastModified = "Fri, 12 Sep 2026 09:00:00 GMT")
        assertEquals(setOf("If-Modified-Since"), cache.requestHeaders(url).keys)

        cache.remember(url, eTag = "\"xyz\"", lastModified = null)
        assertEquals(setOf("If-None-Match"), cache.requestHeaders(url).keys)
    }

    @Test
    fun `een respons zonder validators wist wat er bekend was`() {
        val cache = ConditionalCache()
        cache.remember(url, "\"abc\"", null)
        assertTrue(cache.knows(url))

        cache.remember(url, null, null)
        assertFalse(cache.knows(url))
        assertTrue(cache.requestHeaders(url).isEmpty())
    }

    @Test
    fun `feeds worden los van elkaar bijgehouden`() {
        val cache = ConditionalCache()
        cache.remember(NdwFeeds.MATRIX_SIGNALS, "\"borden\"", null)
        cache.remember(NdwFeeds.TRAFFIC_SPEED, "\"snelheden\"", null)
        assertEquals("\"borden\"", cache.requestHeaders(NdwFeeds.MATRIX_SIGNALS)["If-None-Match"])
        assertEquals("\"snelheden\"", cache.requestHeaders(NdwFeeds.TRAFFIC_SPEED)["If-None-Match"])
        assertTrue(cache.requestHeaders(NdwFeeds.INCIDENTS).isEmpty())
    }

    @Test
    fun `clear vergeet alles`() {
        val cache = ConditionalCache()
        cache.remember(url, "\"abc\"", null)
        cache.clear()
        assertTrue(cache.requestHeaders(url).isEmpty())
    }
}

class FeedResultTest {

    @Test
    fun `Updated draagt waarde en bytes`() {
        val result: FeedResult<String> = FeedResult.Updated("data", bytes = 1234L)
        assertEquals("data", result.valueOrNull())
        assertEquals(1234L, (result as FeedResult.Updated).bytes)
    }

    @Test
    fun `NotModified heeft geen waarde`() {
        assertNull(FeedResult.NotModified.valueOrNull())
    }
}

class CountingInputStreamTest {

    @Test
    fun `telt gelezen bytes, ongeacht hoe er gelezen wordt`() {
        val perByte = CountingInputStream(ByteArrayInputStream(ByteArray(300)))
        perByte.use { while (it.read() >= 0) Unit }
        assertEquals(300L, perByte.bytesRead)

        val buffered = CountingInputStream(ByteArrayInputStream(ByteArray(5_000)))
        buffered.use { it.readBytes() }
        assertEquals(5_000L, buffered.bytesRead)
    }

    @Test
    fun `een lege stroom telt nul`() {
        val empty = CountingInputStream(ByteArrayInputStream(ByteArray(0)))
        empty.use { it.readBytes() }
        assertEquals(0L, empty.bytesRead)
    }
}
