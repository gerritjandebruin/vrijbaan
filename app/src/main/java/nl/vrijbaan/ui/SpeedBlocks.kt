package nl.vrijbaan.ui

import nl.vrijbaan.api.SpeedPoint

/** Kleurklasse van een gemeten snelheid; dezelfde grenzen als [speedColor]. */
enum class SpeedBand { JAM, SLOW, FREE, NO_DATA }

fun speedBand(kmh: Double?): SpeedBand = when {
    kmh == null -> SpeedBand.NO_DATA
    kmh < 50 -> SpeedBand.JAM
    kmh < 80 -> SpeedBand.SLOW
    else -> SpeedBand.FREE
}

/**
 * Een stuk weg met één kleur. [speedKmh] is bij file de laagste snelheid in het blok (hoe langzaam
 * wordt het), anders het gemiddelde van de meetpunten; null zonder meetpunten.
 */
data class SpeedBlock(val fromKm: Double, val toKm: Double, val band: SpeedBand, val speedKmh: Double?) {
    val lengthKm: Double get() = toKm - fromKm
}

/**
 * Maakt van losse meetpunten blokken per kleur, op schaal van 0 tot [lookaheadKm]. Elk meetpunt geldt
 * tot het volgende; ligt dat verder dan [maxGapKm], dan geldt het nog [reachKm] en is de rest grijs (geen
 * gegevens). Opeenvolgende stukken met dezelfde kleur worden één blok.
 */
fun speedBlocks(
    points: List<SpeedPoint>,
    lookaheadKm: Double,
    maxGapKm: Double = 1.5,
    reachKm: Double = 0.5,
): List<SpeedBlock> {
    if (points.isEmpty() || lookaheadKm <= 0) return emptyList()
    val sorted = points.sortedBy { it.km }
    val spans = mutableListOf<Triple<Double, Double, Double?>>()
    var cursor = 0.0
    sorted.forEachIndexed { i, point ->
        // Na het laatste punt telt het eind van de balk als "volgende".
        val next = sorted.getOrNull(i + 1)?.km ?: lookaheadKm
        // Het eerste punt net vóór je kleurt ook het stukje tussen jou en dat punt.
        val start = if (i == 0 && point.km in 0.0..reachKm) 0.0 else point.km
        val end = minOf(if (next - point.km <= maxGapKm) next else point.km + reachKm, lookaheadKm)
        if (end <= 0.0 || start >= lookaheadKm) return@forEachIndexed
        val from = maxOf(start, 0.0)
        if (from > cursor) spans += Triple(cursor, from, null)
        spans += Triple(maxOf(from, cursor), end, point.kmh)
        cursor = maxOf(cursor, end)
    }
    if (cursor < lookaheadKm) spans += Triple(cursor, lookaheadKm, null)

    val blocks = mutableListOf<SpeedBlock>()
    val speeds = mutableListOf<MutableList<Double>>()
    for ((from, to, kmh) in spans) {
        if (to - from <= 1e-9) continue
        val band = speedBand(kmh)
        if (blocks.isNotEmpty() && blocks.last().band == band) {
            blocks[blocks.lastIndex] = blocks.last().copy(toKm = to)
            kmh?.let { speeds.last() += it }
        } else {
            blocks += SpeedBlock(from, to, band, null)
            speeds += mutableListOf<Double>().also { list -> kmh?.let { list += it } }
        }
    }
    return blocks.mapIndexed { i, block ->
        val values = speeds[i]
        val speed = when {
            values.isEmpty() -> null
            block.band == SpeedBand.JAM -> values.min()
            else -> values.average()
        }
        block.copy(speedKmh = speed)
    }
}
