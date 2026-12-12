package nl.vrijbaan.driving

import nl.vrijbaan.api.LaneSpeed

/**
 * Welke stroken vaststaan als dat aan één kant is en de andere kant doorrijdt: de klassieke file bij een
 * afrit (rechts vast, links vrij) of andersom bij een invoeging links. Strook 1 is de linkerstrook, net als
 * op de matrixborden.
 *
 * @param right Of de vaste stroken rechts liggen.
 * @param count Hoeveel stroken vaststaan.
 */
data class LaneAdvice(val right: Boolean, val count: Int) {
    private val side get() = if (right) "rechter" else "linker"
    private val other get() = if (right) "links" else "rechts"
    private val lanes get() = if (count == 1) "${side}strook" else "${side}stroken"
    private val verb get() = if (count == 1) "staat" else "staan"

    /** "Rechterstrook vast", "Linkerstroken vast". */
    val title: String get() = "${lanes.replaceFirstChar(Char::uppercase)} vast"

    /** "De rechterstrook staat vast, links rijdt door." */
    val spoken: String get() = "De $lanes $verb vast, $other rijdt door."

    /** Na een plaatsbepaling: "staat de rechterstrook vast, links rijdt door". */
    val spokenAfter: String get() = "$verb de $lanes vast, $other rijdt door"

    companion object {
        /** Onder deze snelheid staat een strook vast. */
        const val JAMMED_BELOW_KMH = 50.0
        /** Vanaf deze snelheid rijdt een strook door. */
        const val FREE_FROM_KMH = 60.0

        /**
         * Null als het niet zo eenduidig is: alles vast, alles vrij, of vaste stroken in het midden of aan
         * beide kanten. Alleen een aaneengesloten blok vaste stroken aan één kant, met aan de andere kant
         * een strook die doorrijdt, telt.
         */
        fun of(lanes: List<LaneSpeed>): LaneAdvice? {
            val sorted = lanes.sortedBy { it.lane }
            if (sorted.size < 2) return null
            val jammed = sorted.map { it.averageSpeedKmh < JAMMED_BELOW_KMH }
            if (jammed.all { it } || jammed.none { it }) return null
            val fromRight = jammed.reversed().takeWhile { it }.size
            val fromLeft = jammed.takeWhile { it }.size
            val count = jammed.count { it }
            return when {
                fromRight == count && sorted.first().averageSpeedKmh >= FREE_FROM_KMH -> LaneAdvice(right = true, count)
                fromLeft == count && sorted.last().averageSpeedKmh >= FREE_FROM_KMH -> LaneAdvice(right = false, count)
                else -> null
            }
        }
    }
}
