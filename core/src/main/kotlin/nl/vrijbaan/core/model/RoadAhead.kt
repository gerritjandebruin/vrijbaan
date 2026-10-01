package nl.vrijbaan.core.model

import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Eén meetpunt met een bruikbare snelheid, al gekoppeld aan weg, rijbaan en
 * hectometrering. Zo hoeft de locatietabel niet bij elke GPS-fix opnieuw
 * geraadpleegd te worden.
 */
data class RoadSpeed(
    val road: String,
    val carriageway: Carriageway,
    val kilometer: Double,
    val speedKmh: Double,
)

/** Koppelt de ruwe metingen aan locaties; metingen zonder snelheid of locatie vallen af. */
fun resolveRoadSpeeds(measurements: List<SpeedMeasurement>, table: LocationTable): List<RoadSpeed> =
    measurements.mapNotNull { m ->
        val speed = m.averageSpeedKmh ?: return@mapNotNull null
        // Lage snelheid zonder passerend verkeer is een leeg of afgesloten
        // wegvak, geen file (zie ook JamDetector).
        if (m.flowVehiclesPerHour == 0) return@mapNotNull null
        val location = table.resolve(m.siteId) ?: return@mapNotNull null
        RoadSpeed(location.road, location.carriageway, location.kilometer, speed)
    }

/** Wat één matrixbord boven één rijstrook toont. */
data class LaneSign(val lane: Int?, val aspect: SignalAspect, val speedLimitKmh: Int?)

/** Hoe hard het verkeer op een wegvak rijdt. */
enum class SpeedLevel { FREE, SLOW, JAM }

/** Iets op de weg vóór je, op [distanceKm] in rijrichting. */
sealed interface AheadItem {
    val distanceKm: Double
}

/**
 * Een portaal met matrixborden, of een reeks opeenvolgende portalen die
 * hetzelfde tonen (70 70 70 over vijf kilometer is één regel, geen vijf).
 *
 * @param lanes Borden per strook, gesorteerd op strooknummer (1 = links).
 * @param untilDistanceKm Afstand tot het laatste portaal van de reeks;
 *   gelijk aan [distanceKm] bij één portaal.
 */
data class GantryAhead(
    override val distanceKm: Double,
    val untilDistanceKm: Double,
    val gantryCount: Int,
    val lanes: List<LaneSign>,
) : AheadItem {
    val hasClosure: Boolean get() = lanes.any { it.aspect in CLOSURE_ASPECTS }

    /** Laagste snelheid op het portaal, als er snelheden op staan. */
    val speedLimitKmh: Int? get() = lanes.mapNotNull { it.speedLimitKmh }.minOrNull()
}

/** Een wegvak vóór je waar het verkeer langzaam rijdt of stilstaat. */
data class SlowStretch(
    override val distanceKm: Double,
    val untilDistanceKm: Double,
    val averageSpeedKmh: Double,
    val minSpeedKmh: Double,
    val level: SpeedLevel,
) : AheadItem {
    val lengthKm: Double get() = untilDistanceKm - distanceKm

    /** Of je al op dit wegvak rijdt. */
    val isHere: Boolean get() = distanceKm <= 0.0
}

/** Gemiddelde gemeten snelheid over een stuk weg vóór je; null zonder meetpunten. */
data class SpeedBucket(val fromKm: Double, val toKm: Double, val averageSpeedKmh: Double?)

/**
 * Het complete beeld vooruit vanaf één positie.
 *
 * @param speedHereKmh Gemeten snelheid bij het dichtstbijzijnde meetpunt.
 * @param signHereKmh Snelheid op het laatst gepasseerde portaal; null als
 *   dat leeg was of er geen portaal vlak achter je staat.
 */
data class RoadAhead(
    val position: RoadPosition,
    val lookaheadKm: Double,
    val speedHereKmh: Double?,
    val signHereKmh: Int?,
    val profile: List<SpeedBucket>,
    val items: List<AheadItem>,
) {
    val directionKnown: Boolean get() = position.carriageway != Carriageway.UNKNOWN

    /** Hectometrering op [distanceKm] vóór je, bijv. om er een plaatsnaam bij te zoeken. */
    fun kilometerAt(distanceKm: Double): Double =
        if (position.carriageway == Carriageway.LEFT) {
            position.kilometer - distanceKm
        } else {
            position.kilometer + distanceKm
        }
}

private val CLOSURE_ASPECTS = setOf(
    SignalAspect.RED_CROSS,
    SignalAspect.MERGE_LEFT,
    SignalAspect.MERGE_RIGHT,
    SignalAspect.CLOSED_AHEAD,
)

/**
 * Bouwt de lijst "wat komt er aan" voor één positie: matrixborden en
 * gemeten snelheden op jouw weg, in jouw rijrichting, tot [lookaheadKm] ver.
 *
 * Alleen gegevens van je eigen rijbaan tellen mee. Meetpunten zonder
 * bekende rijbaan worden bewust genegeerd: die kunnen net zo goed van de
 * andere kant zijn, en een file aan de overkant als "vóór je" tonen is
 * precies de fout die deze app niet mag maken. Is je eigen rijrichting nog
 * onbekend, dan blijft de lijst leeg tot die bekend is.
 *
 * @param slowBelowKmh Onder deze snelheid geldt een wegvak als langzaam.
 * @param jamBelowKmh Onder deze snelheid geldt een wegvak als file.
 * @param maxGapKm Meetpunten met hetzelfde niveau die hoogstens zo ver uit
 *   elkaar liggen, vormen één wegvak.
 */
class RoadAheadBuilder(
    private val lookaheadKm: Double = 20.0,
    private val slowBelowKmh: Double = 80.0,
    private val jamBelowKmh: Double = 50.0,
    private val maxGapKm: Double = 1.5,
    private val profileBuckets: Int = 10,
) {

    fun build(position: RoadPosition, signals: List<MatrixSignal>, speeds: List<RoadSpeed>): RoadAhead {
        if (position.carriageway == Carriageway.UNKNOWN) {
            return RoadAhead(position, lookaheadKm, null, null, emptyList(), emptyList())
        }
        val ownSpeeds = speeds
            .filter { it.road.equals(position.road, ignoreCase = true) && it.carriageway == position.carriageway }
            .map { it to distance(position, it.kilometer) }
        val ownSigns = signals.mapNotNull { signal ->
            val location = signal.location ?: return@mapNotNull null
            if (!location.road.equals(position.road, ignoreCase = true)) return@mapNotNull null
            if (location.carriageway != position.carriageway) return@mapNotNull null
            val km = location.kilometer ?: return@mapNotNull null
            signal to distance(position, km)
        }

        val speedHere = ownSpeeds
            .filter { abs(it.second) <= 1.0 }
            .minByOrNull { abs(it.second) }
            ?.first?.speedKmh

        val gantries = gantries(ownSigns)
        val signHere = gantries
            .filter { it.distanceKm in -3.0..0.0 }
            .maxByOrNull { it.distanceKm }
            ?.speedLimitKmh

        val speedsAhead = ownSpeeds.filter { it.second in -maxGapKm..lookaheadKm }.sortedBy { it.second }
        val items = (collapse(gantries.filter { it.distanceKm in 0.0..lookaheadKm }) + stretches(speedsAhead))
            .sortedBy { it.distanceKm }

        return RoadAhead(
            position = position,
            lookaheadKm = lookaheadKm,
            speedHereKmh = speedHere,
            signHereKmh = signHere,
            profile = profile(speedsAhead),
            items = items,
        )
    }

    /** Afstand in rijrichting; negatief = achter je. */
    private fun distance(position: RoadPosition, kilometer: Double): Double =
        if (position.carriageway == Carriageway.LEFT) {
            position.kilometer - kilometer
        } else {
            kilometer - position.kilometer
        }

    /**
     * Groepeert borden per portaal: zelfde plek (binnen 50 m) is hetzelfde
     * portaal. Lege portalen blijven in de lijst, zodat ze een reeks
     * gelijke portalen kunnen onderbreken in [collapse].
     */
    private fun gantries(signs: List<Pair<MatrixSignal, Double>>): List<GantryAhead> =
        signs.groupBy { (it.second * 20).roundToInt() }
            .values
            .map { group ->
                val d = group.minOf { it.second }
                GantryAhead(
                    distanceKm = d,
                    untilDistanceKm = d,
                    gantryCount = 1,
                    lanes = group
                        .map { (signal, _) -> LaneSign(signal.location?.lane, signal.aspect, signal.speedLimitKmh) }
                        .distinctBy { it.lane }
                        .sortedBy { it.lane ?: Int.MAX_VALUE },
                )
            }
            .sortedBy { it.distanceKm }

    private fun GantryAhead.isBlank(): Boolean =
        lanes.all { it.aspect == SignalAspect.BLANK || it.aspect == SignalAspect.UNKNOWN }

    /**
     * Wat een portaal laat zien, zonder lege borden: een portaal met een
     * extra (lege) strook bij een op- of afrit toont hetzelfde als zijn buren.
     */
    private fun GantryAhead.shown(): List<LaneSign> =
        lanes.filter { it.aspect != SignalAspect.BLANK }

    /** Opeenvolgende portalen met hetzelfde beeld worden één regel. */
    private fun collapse(gantries: List<GantryAhead>): List<GantryAhead> {
        val result = mutableListOf<GantryAhead>()
        var run: GantryAhead? = null
        for (gantry in gantries) {
            val current = run
            run = when {
                gantry.isBlank() -> {
                    current?.let(result::add)
                    null
                }
                current != null && current.shown() == gantry.shown() -> current.copy(
                    untilDistanceKm = gantry.distanceKm,
                    gantryCount = current.gantryCount + 1,
                )
                else -> {
                    current?.let(result::add)
                    gantry
                }
            }
        }
        run?.let(result::add)
        return result
    }

    private fun level(speed: Double): SpeedLevel = when {
        speed < jamBelowKmh -> SpeedLevel.JAM
        speed < slowBelowKmh -> SpeedLevel.SLOW
        else -> SpeedLevel.FREE
    }

    /**
     * Aaneengesloten langzame wegvakken. Een wegvak dat vlak achter je begint,
     * telt mee met afstand 0: daar sta je dan al in.
     */
    private fun stretches(sorted: List<Pair<RoadSpeed, Double>>): List<SlowStretch> {
        val result = mutableListOf<SlowStretch>()
        var group = mutableListOf<Pair<RoadSpeed, Double>>()
        var groupLevel = SpeedLevel.FREE

        fun flush() {
            // Eén afwijkend meetpunt is vaak ruis van een enkele lus.
            if (groupLevel != SpeedLevel.FREE && group.size >= 2) {
                val start = group.first().second
                result.add(
                    SlowStretch(
                        distanceKm = start.coerceAtLeast(0.0),
                        untilDistanceKm = group.last().second,
                        averageSpeedKmh = group.map { it.first.speedKmh }.average(),
                        minSpeedKmh = group.minOf { it.first.speedKmh },
                        level = groupLevel,
                    ),
                )
            }
            group = mutableListOf()
        }

        for (point in sorted) {
            val pointLevel = level(point.first.speedKmh)
            val last = group.lastOrNull()
            if (last == null || pointLevel != groupLevel || point.second - last.second > maxGapKm) {
                flush()
                groupLevel = pointLevel
            }
            group.add(point)
        }
        flush()
        return result.filter { it.untilDistanceKm >= 0.0 }
    }

    private fun profile(sorted: List<Pair<RoadSpeed, Double>>): List<SpeedBucket> {
        val size = lookaheadKm / profileBuckets
        return (0 until profileBuckets).map { i ->
            val from = i * size
            val to = from + size
            val inBucket = sorted.filter { it.second >= from && it.second < to }
            SpeedBucket(from, to, inBucket.takeIf { it.isNotEmpty() }?.map { it.first.speedKmh }?.average())
        }
    }
}

/**
 * Bepaalt de rijrichting uit het verloop van de hectometrering: loopt die op
 * terwijl je rijdt, dan zit je op de rechterrijbaan, loopt hij af dan op de
 * linker. Dat is betrouwbaarder dan de kompasrichting, die in bochten, bij
 * knooppunten en bij lage snelheid alle kanten op kan wijzen.
 *
 * @param minKmChange Pas na zoveel kilometer verschuiving telt een richting;
 *   kleinere sprongen zijn ruis (bijv. wisselen tussen meetpunten van beide
 *   rijbanen op dezelfde plek).
 */
class DirectionTracker(private val minKmChange: Double = 0.3) {
    private var road: String? = null
    private var anchorKm: Double = 0.0

    var direction: Carriageway = Carriageway.UNKNOWN
        private set

    fun update(position: RoadPosition): Carriageway {
        if (position.road != road) {
            road = position.road
            anchorKm = position.kilometer
            direction = Carriageway.UNKNOWN
            return direction
        }
        val delta = position.kilometer - anchorKm
        if (abs(delta) >= minKmChange) {
            direction = if (delta > 0) Carriageway.RIGHT else Carriageway.LEFT
            anchorKm = position.kilometer
        }
        return direction
    }

    fun reset() {
        road = null
        direction = Carriageway.UNKNOWN
    }
}
