package nl.vrijbaan.core.model

/** Een afsluiting die vóór je ligt, met de afstand tot je eigen positie. */
data class AheadClosure(val closure: ClosedLane, val distanceKm: Double)

/** Een file die vóór je ligt; [distanceKm] is 0 als je er al in staat. */
data class AheadJam(val jam: TrafficJam, val distanceKm: Double) {
    val isAlreadyInJam: Boolean get() = distanceKm <= 0.0
}

/**
 * Beantwoordt de kernvraag van de app voor één concrete positie: wat ligt er
 * vóór mij op deze weg, in de richting waarin ik rijd?
 *
 * "Vóór" volgt de rijrichting: op de rechterrijbaan loopt de hectometrering
 * op, op de linkerrijbaan af. Is de rijrichting onbekend (stilstaand, geen
 * kompasrichting), dan kijken we beide kanten op en is de afstand absoluut —
 * liever iets te veel tonen dan de afsluiting missen waar het om gaat.
 *
 * @param lookaheadKm Hoe ver vooruit we kijken. 10 km is ongeveer wat er
 *   tijdens een file toe doet: verder weg is de situatie toch veranderd
 *   tegen de tijd dat je er bent.
 */
class AheadFinder(private val lookaheadKm: Double = 10.0) {

    fun closuresAhead(position: RoadPosition, closures: List<ClosedLane>): List<AheadClosure> =
        closures.asSequence()
            .filter { it.location.road.equals(position.road, ignoreCase = true) }
            .filter { matchesCarriageway(it.location.carriageway, position.carriageway) }
            .mapNotNull { closure ->
                val km = closure.location.kilometer ?: return@mapNotNull null
                val distance = signedDistanceKm(position, km) ?: return@mapNotNull null
                AheadClosure(closure, distance)
            }
            .sortedBy { it.distanceKm }
            .toList()

    fun jamsAhead(position: RoadPosition, jams: List<TrafficJam>): List<AheadJam> =
        jams.asSequence()
            .filter { it.road.equals(position.road, ignoreCase = true) }
            .filter { matchesCarriageway(it.carriageway, position.carriageway) }
            .mapNotNull { jam ->
                // Sta je al tussen begin en eind, dan is de afstand 0: je staat erin.
                if (position.kilometer in jam.kmFrom..jam.kmTo) return@mapNotNull AheadJam(jam, 0.0)
                val nearEdge = if (position.carriageway == Carriageway.LEFT) jam.kmTo else jam.kmFrom
                val distance = signedDistanceKm(position, nearEdge) ?: return@mapNotNull null
                AheadJam(jam, distance)
            }
            .sortedBy { it.distanceKm }
            .toList()

    /**
     * Afstand vanaf [position] tot [kilometer] in de rijrichting, of null als
     * het punt achter je ligt of buiten het kijkvenster valt.
     */
    private fun signedDistanceKm(position: RoadPosition, kilometer: Double): Double? {
        val delta = when (position.carriageway) {
            Carriageway.RIGHT -> kilometer - position.kilometer
            Carriageway.LEFT -> position.kilometer - kilometer
            Carriageway.UNKNOWN -> return kotlin.math.abs(kilometer - position.kilometer)
                .takeIf { it <= lookaheadKm }
        }
        return delta.takeIf { it >= 0.0 && it <= lookaheadKm }
    }

    private fun matchesCarriageway(candidate: Carriageway, own: Carriageway): Boolean =
        candidate == Carriageway.UNKNOWN || own == Carriageway.UNKNOWN || candidate == own
}
