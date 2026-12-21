package nl.vrijbaan.driving

/**
 * Merkt dat de autorit voorbij is, zodat de app zichzelf kan afsluiten. Een rit telt pas als je ten minste
 * één keer harder dan [movingKmh] ging; open je de app thuis of op kantoor, dan sluit hij dus niet vanzelf.
 *
 * Daarna is de rit voorbij als je langer dan [offRoadMs] niet harder ging dan lopen (geparkeerd, of uitgestapt
 * en weggelopen) terwijl je niet op een snelweg bent. Ook als de GPS wegvalt, zoals in een parkeergarage: dan
 * komen er geen nieuwe snelheden. Op de snelweg kan stilstaan een file zijn, dus daar geldt [onRoadMs] en in
 * een file nooit.
 *
 * De tijden komen van [android.os.SystemClock.elapsedRealtime], zodat de klok van de telefoon niet uitmaakt.
 */
class RideEndDetector(
    private val movingKmh: Double = 15.0,
    private val offRoadMs: Long = 5 * 60_000L,
    private val onRoadMs: Long = 15 * 60_000L,
) {
    private var lastMovingAt: Long? = null

    /** Of je deze rit al gereden hebt. */
    val hasDriven: Boolean get() = lastMovingAt != null

    /** Opnieuw beginnen, bijvoorbeeld als de demo-modus aan of uit gaat. */
    fun reset() {
        lastMovingAt = null
    }

    /** @param speedKmh Snelheid volgens de GPS, of null als de positie die niet heeft. */
    fun onSpeed(speedKmh: Double?, nowMs: Long) {
        if (speedKmh != null && speedKmh >= movingKmh) lastMovingAt = nowMs
    }

    /**
     * @param onHighway Of de server je laatst op een snelweg plaatste.
     * @param inJam Of je daar in of vlak voor een file staat.
     */
    fun isOver(nowMs: Long, onHighway: Boolean, inJam: Boolean): Boolean {
        val since = lastMovingAt ?: return false
        if (inJam) return false
        val limit = if (onHighway) onRoadMs else offRoadMs
        return nowMs - since >= limit
    }
}
