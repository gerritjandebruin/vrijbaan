package nl.vrijbaan.core.ndw

import java.util.concurrent.ConcurrentHashMap

/**
 * Onthoudt per feed-URL de validatie-headers uit de vorige respons, zodat een
 * volgende aanvraag met `If-None-Match` / `If-Modified-Since` kan vragen:
 * *stuur alleen iets als er wat veranderd is.* Antwoordt de server met 304,
 * dan kost de ronde vrijwel geen data.
 *
 * Bewust los van het netwerk, zodat deze boekhouding zonder verbinding te
 * testen is. Draagt geen respons-inhoud: alleen de twee headers.
 *
 * De app haalt meerdere feeds tegelijk op, dus de opslag is thread-safe.
 */
class ConditionalCache {

    private data class Validators(val eTag: String?, val lastModified: String?)

    private val byUrl = ConcurrentHashMap<String, Validators>()

    /** Headers voor de volgende aanvraag naar [url]; leeg als er niets bekend is. */
    fun requestHeaders(url: String): Map<String, String> {
        val validators = byUrl[url] ?: return emptyMap()
        return buildMap {
            validators.eTag?.let { put("If-None-Match", it) }
            validators.lastModified?.let { put("If-Modified-Since", it) }
        }
    }

    /**
     * Slaat de validatie-headers van een geslaagde respons op. Levert de
     * server geen van beide, dan wordt een eerdere registratie gewist: zonder
     * validator is elke volgende aanvraag toch onvoorwaardelijk.
     */
    fun remember(url: String, eTag: String?, lastModified: String?) {
        if (eTag == null && lastModified == null) {
            byUrl.remove(url)
        } else {
            byUrl[url] = Validators(eTag, lastModified)
        }
    }

    fun clear() = byUrl.clear()

    /** Of er voor [url] iets bekend is; vooral voor diagnose en tests. */
    fun knows(url: String): Boolean = byUrl.containsKey(url)
}

/**
 * Uitkomst van een voorwaardelijke aanvraag.
 *
 * [NotModified] betekent dat de server 304 gaf: de vorige gegevens gelden nog
 * en de app hoeft niets te herparsen of weg te gooien.
 */
sealed interface FeedResult<out T> {
    data class Updated<T>(val value: T, val bytes: Long) : FeedResult<T>
    data object NotModified : FeedResult<Nothing>

    /** De waarde, of null wanneer er niets nieuws was. */
    fun valueOrNull(): T? = (this as? Updated)?.value
}
