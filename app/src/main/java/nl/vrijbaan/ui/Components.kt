package nl.vrijbaan.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import nl.vrijbaan.api.LaneSign
import nl.vrijbaan.api.LaneSpeed
import nl.vrijbaan.api.SignalAspect
import nl.vrijbaan.api.SpeedBucket
import nl.vrijbaan.api.SpeedPoint
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.rememberTextMeasurer

/**
 * Wegnummer zoals op de bewegwijzering: rood schild met witte letters voor
 * rijkswegen (A), geel met zwart voor provinciale wegen (N).
 */
@Composable
fun RoadShield(road: String, modifier: Modifier = Modifier, large: Boolean = false) {
    val isMotorway = road.startsWith("A", ignoreCase = true)
    val background = if (isMotorway) Color(0xFFD5202A) else Color(0xFFFFCC00)
    val foreground = if (isMotorway) Color.White else Color(0xFF111111)
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(if (large) 10.dp else 6.dp))
            .background(background)
            .border(if (large) 2.dp else 1.5.dp, foreground.copy(alpha = 0.9f), RoundedCornerShape(if (large) 10.dp else 6.dp))
            .padding(horizontal = if (large) 12.dp else 7.dp, vertical = if (large) 4.dp else 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            road.uppercase(),
            color = foreground,
            fontWeight = FontWeight.Black,
            fontSize = if (large) 30.sp else 15.sp,
        )
    }
}

/** Rond verkeersbord met rode rand en de maximumsnelheid. */
@Composable
fun SpeedSign(speed: Int, size: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .background(Color.White, CircleShape)
            .border(size * 0.11f, Color(0xFFD5202A), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "$speed",
            color = Color(0xFF111111),
            fontWeight = FontWeight.Black,
            fontSize = (size.value * 0.36f).sp,
            style = NumberStyle,
        )
    }
}

/**
 * Eén matrixbord zoals het boven de strook hangt: zwart vlak, met een rood
 * kruis, een witte invoegpijl, een snelheid in rode ring of de grijze
 * "einde"-schijf. Getekend, niet als teken uit een lettertype, zodat het op
 * elk toestel scherp en herkenbaar is.
 */
@Composable
fun LaneBoard(sign: LaneSign, size: Dp = 44.dp) {
    val traffic = VrijbaanTheme.traffic
    Box(
        modifier = Modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.14f))
            .background(traffic.board)
            .border(1.dp, traffic.boardEdge, RoundedCornerShape(size * 0.14f)),
        contentAlignment = Alignment.Center,
    ) {
        when (sign.aspect) {
            SignalAspect.SPEED_LIMIT -> sign.speedLimitKmh?.let { BoardSpeed(it, size * 0.82f) }
            SignalAspect.RED_CROSS -> BoardCanvas(size) { drawCross(Color(0xFFFF3B30)) }
            SignalAspect.MERGE_LEFT -> BoardCanvas(size) { drawMergeArrow(toLeft = true) }
            SignalAspect.MERGE_RIGHT -> BoardCanvas(size) { drawMergeArrow(toLeft = false) }
            SignalAspect.CLOSED_AHEAD -> BoardCanvas(size) { drawWarning() }
            SignalAspect.LANE_OPEN -> BoardCanvas(size) { drawOpenArrow() }
            SignalAspect.END_OF_RESTRICTIONS -> BoardCanvas(size) { drawEnd() }
            SignalAspect.BLANK -> Unit
            SignalAspect.UNKNOWN -> Text("?", color = Color.White, fontWeight = FontWeight.Bold)
        }
    }
}

/** Snelheid op een matrixbord: witte cijfers in een rode ring, op zwart. */
@Composable
private fun BoardSpeed(speed: Int, size: Dp) {
    Box(
        modifier = Modifier
            .size(size)
            .border(size * 0.1f, Color(0xFFFF3B30), CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "$speed",
            color = Color.White,
            fontWeight = FontWeight.Black,
            fontSize = (size.value * 0.4f).sp,
            style = NumberStyle,
        )
    }
}

@Composable
private fun BoardCanvas(size: Dp, draw: DrawScope.() -> Unit) {
    Canvas(modifier = Modifier.size(size * 0.62f), onDraw = draw)
}

private fun DrawScope.stroke() = this.size.minDimension * 0.16f

private fun DrawScope.drawCross(color: Color) {
    val w = stroke()
    drawLine(color, Offset(0f, 0f), Offset(size.width, size.height), w, StrokeCap.Round)
    drawLine(color, Offset(size.width, 0f), Offset(0f, size.height), w, StrokeCap.Round)
}

/** Schuine pijl naar beneden-links of -rechts, zoals de invoegpijl op de borden. */
private fun DrawScope.drawMergeArrow(toLeft: Boolean) {
    val w = stroke()
    val start = if (toLeft) Offset(size.width, 0f) else Offset(0f, 0f)
    val tip = if (toLeft) Offset(size.width * 0.12f, size.height * 0.88f) else Offset(size.width * 0.88f, size.height * 0.88f)
    drawLine(Color.White, start, tip, w, StrokeCap.Round)
    val head = size.minDimension * 0.42f
    val horizontal = if (toLeft) Offset(tip.x + head, tip.y) else Offset(tip.x - head, tip.y)
    drawLine(Color.White, tip, horizontal, w, StrokeCap.Round)
    drawLine(Color.White, tip, Offset(tip.x, tip.y - head), w, StrokeCap.Round)
}

private fun DrawScope.drawOpenArrow() {
    val w = stroke()
    val green = Color(0xFF34C759)
    val tip = Offset(size.width / 2, size.height)
    drawLine(green, Offset(size.width / 2, 0f), tip, w, StrokeCap.Round)
    drawLine(green, tip, Offset(size.width * 0.15f, size.height * 0.62f), w, StrokeCap.Round)
    drawLine(green, tip, Offset(size.width * 0.85f, size.height * 0.62f), w, StrokeCap.Round)
}

private fun DrawScope.drawWarning() {
    val w = stroke()
    val amber = Color(0xFFFFB020)
    drawLine(amber, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height * 0.62f), w, StrokeCap.Round)
    drawCircle(amber, w * 0.65f, Offset(size.width / 2, size.height * 0.92f))
}

/** Grijze ring met schuine strepen: einde van alle beperkingen. */
private fun DrawScope.drawEnd() {
    val w = stroke() * 0.55f
    val grey = Color(0xFFBFC5CD)
    val r = size.minDimension / 2
    drawCircle(grey, r - w / 2, style = Stroke(w))
    listOf(-0.35f, 0f, 0.35f).forEach { shift ->
        val dx = shift * r
        drawLine(
            grey,
            Offset(center.x - r * 0.55f + dx, center.y + r * 0.55f + dx),
            Offset(center.x + r * 0.55f + dx, center.y - r * 0.55f + dx),
            w,
            StrokeCap.Round,
        )
    }
}

/**
 * Gemeten snelheid vóór je als één doorlopende balk; daaronder de afstanden. Zo zie je in één blik
 * waar het vastloopt. Met losse meetpunten ([points]) zijn het blokken per kleur op schaal, met een
 * getal als het past; zonder (oudere server) de tien vakken uit [profile].
 */
@Composable
fun SpeedProfileBar(
    profile: List<SpeedBucket>,
    lookaheadKm: Double,
    modifier: Modifier = Modifier,
    points: List<SpeedPoint> = emptyList(),
) {
    val blocks = remember(points, lookaheadKm) { speedBlocks(points, lookaheadKm) }
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (blocks.isNotEmpty()) {
            SpeedBlocksBar(blocks, lookaheadKm)
        } else Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(SPEED_BAR_HEIGHT)
                .clip(RoundedCornerShape(8.dp)),
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            profile.forEach { bucket ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(speedColor(bucket.averageSpeedKmh)),
                    contentAlignment = Alignment.Center,
                ) {
                    bucket.averageSpeedKmh?.let {
                        Text(
                            nl("%.0f", it),
                            color = Color.Black.copy(alpha = 0.78f),
                            fontSize = SPEED_BAR_NUMBER_SP,
                            fontWeight = FontWeight.Bold,
                            style = NumberStyle,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth()) {
            listOf(0.0, lookaheadKm / 2, lookaheadKm).forEachIndexed { i, km ->
                Text(
                    nl("%.0f km", km),
                    modifier = Modifier.weight(1f),
                    textAlign = when (i) {
                        0 -> TextAlign.Start
                        1 -> TextAlign.Center
                        else -> TextAlign.End
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private val SPEED_BAR_HEIGHT = 48.dp
private val SPEED_BAR_NUMBER_SP = 19.sp

/** Blokken op schaal; het getal alleen als het in het blok past, anders is het blok alleen kleur. */
@Composable
private fun SpeedBlocksBar(blocks: List<SpeedBlock>, lookaheadKm: Double) {
    val traffic = VrijbaanTheme.traffic
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val numberStyle = NumberStyle.copy(fontSize = SPEED_BAR_NUMBER_SP, fontWeight = FontWeight.Bold)
    val gap = 2.dp
    BoxWithConstraints(modifier = Modifier.fillMaxWidth().height(SPEED_BAR_HEIGHT).clip(RoundedCornerShape(8.dp))) {
        val total = maxWidth
        Row(modifier = Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(gap)) {
            blocks.forEach { block ->
                val color = when (block.band) {
                    SpeedBand.JAM -> traffic.jam
                    SpeedBand.SLOW -> traffic.slow
                    SpeedBand.FREE -> traffic.free
                    SpeedBand.NO_DATA -> traffic.noData
                }
                Box(
                    modifier = Modifier
                        .weight(block.lengthKm.toFloat())
                        .fillMaxHeight()
                        .background(color),
                    contentAlignment = Alignment.Center,
                ) {
                    block.speedKmh?.let { speed ->
                        val text = nl("%.0f", speed)
                        val width = total * (block.lengthKm / lookaheadKm).toFloat() - gap
                        val textWidth = with(density) { measurer.measure(text, numberStyle).size.width.toDp() }
                        if (textWidth + 8.dp <= width) {
                            Text(text, color = Color.Black.copy(alpha = 0.78f), style = numberStyle, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}

/**
 * Snelheid per rijstrook naast elkaar, links de linkerstrook, zoals je de weg voor je ziet. Laat bij een
 * afritfile zien welke strook vaststaat terwijl het gemiddelde nog "langzaam" zegt.
 */
@Composable
fun LaneSpeeds(lanes: List<LaneSpeed>, modifier: Modifier = Modifier, height: Dp = 26.dp) {
    if (lanes.size < 2) return
    Row(modifier = modifier, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        lanes.forEach { lane ->
            Box(
                modifier = Modifier
                    .height(height)
                    .width(height * 1.45f)
                    .clip(RoundedCornerShape(6.dp))
                    .background(speedColor(lane.averageSpeedKmh)),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    nl("%.0f", lane.averageSpeedKmh),
                    color = Color.Black.copy(alpha = 0.78f),
                    fontSize = (height.value * 0.46f).sp,
                    fontWeight = FontWeight.Bold,
                    style = NumberStyle,
                    maxLines = 1,
                )
            }
        }
    }
}

/** Gekleurde stip + korte tekst, bijv. hoe vers de gegevens zijn. */
@Composable
fun StatusDot(color: Color, modifier: Modifier = Modifier) {
    Box(modifier = modifier.size(8.dp).background(color, CircleShape))
}

/** Verticale lijn met een stip: de "weg" van de tijdlijn in de Onderweg-lijst. */
@Composable
fun TimelineRail(color: Color, first: Boolean, last: Boolean, modifier: Modifier = Modifier) {
    val rail = VrijbaanTheme.traffic.rail
    Box(modifier = modifier.width(20.dp).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
        Column(modifier = Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.width(3.dp).height(22.dp).background(if (first) Color.Transparent else rail))
            Spacer(Modifier.height(14.dp))
            Box(Modifier.width(3.dp).weight(1f).background(if (last) Color.Transparent else rail))
        }
        // Op hoogte van het midden van de afstand ernaast (28 sp).
        Box(
            modifier = Modifier
                .padding(top = 20.dp)
                .size(18.dp)
                .background(MaterialTheme.colorScheme.background, CircleShape)
                .padding(3.dp)
                .background(color, CircleShape),
        )
    }
}

/**
 * De app is Nederlandstalig, dus getallen altijd met decimale komma
 * ("km 58,3"), ongeacht de taalinstelling van het toestel.
 */
val Dutch: java.util.Locale = java.util.Locale.forLanguageTag("nl-NL")

fun nl(pattern: String, vararg args: Any?): String = String.format(Dutch, pattern, *args)

fun formatDistance(km: Double): String =
    if (km < 1.0) nl("%.0f m", (km * 1000 / 50).toInt() * 50.0) else nl("%.1f km", km)

/**
 * Knooppunt-icoon: een klaverblad van bovenaf, twee kruisende wegen met
 * een lus in elk kwadrant. Vervangt het woord "knooppunt" in plaatsnamen
 * (zie [PlaceText]).
 */
@Composable
fun JunctionIcon(color: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val s = size.minDimension
        val c = center
        val road = s * 0.11f
        val loop = s * 0.075f
        // Twee wegen die elkaar kruisen.
        drawLine(color, Offset(c.x - s / 2, c.y), Offset(c.x + s / 2, c.y), road, StrokeCap.Round)
        drawLine(color, Offset(c.x, c.y - s / 2), Offset(c.x, c.y + s / 2), road, StrokeCap.Round)
        // Vier lussen, elk in een kwadrant, die beide wegen raken.
        val r = s * 0.15f
        val d = r + road / 2
        listOf(-1f to -1f, 1f to -1f, -1f to 1f, 1f to 1f).forEach { (dx, dy) ->
            drawCircle(color, r, Offset(c.x + dx * d, c.y + dy * d), style = Stroke(loop))
        }
    }
}

private const val JUNCTION_ICON = "knooppunt"

/** "knp. Oudenrijn" (VILD-punten) en "Knooppunt Watergraafsmeer" (richtingnamen). */
private val junctionWords = Regex("""(?<![\p{L}])(knp\.|[Kk]nooppunt)\s+""")

/**
 * Tekst met plaatsnamen, waarin het woord "knooppunt" (of "knp.") een
 * icoon wordt: "tussen [icoon] Oudenrijn en afrit 9 Nieuwegein".
 */
@Composable
fun PlaceText(
    text: String,
    modifier: Modifier = Modifier,
    style: androidx.compose.ui.text.TextStyle = MaterialTheme.typography.bodyMedium,
    color: Color = MaterialTheme.colorScheme.onSurface,
    maxLines: Int = Int.MAX_VALUE,
    overflow: androidx.compose.ui.text.style.TextOverflow = androidx.compose.ui.text.style.TextOverflow.Clip,
) {
    val annotated = androidx.compose.ui.text.buildAnnotatedString {
        var last = 0
        junctionWords.findAll(text).forEach { match ->
            append(text.substring(last, match.range.first))
            appendInlineContent(JUNCTION_ICON, "knooppunt ")
            last = match.range.last + 1
        }
        append(text.substring(last))
    }
    val inline = mapOf(
        JUNCTION_ICON to androidx.compose.foundation.text.InlineTextContent(
            androidx.compose.ui.text.Placeholder(
                width = 1.3.em,
                height = 1.em,
                placeholderVerticalAlign = androidx.compose.ui.text.PlaceholderVerticalAlign.TextCenter,
            ),
        ) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.CenterStart) {
                JunctionIcon(color, Modifier.fillMaxHeight().aspectRatio(1f))
            }
        },
    )
    Text(
        annotated,
        modifier = modifier,
        style = style,
        color = color,
        maxLines = maxLines,
        overflow = overflow,
        inlineContent = inline,
    )
}

/** Eigen symbolen; de standaardset (material-icons-core) heeft geen klok of afstand. */
object VrijbaanIcons {
    private fun outline(name: String, block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit) =
        ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).path(
            stroke = SolidColor(Color.Black),
            strokeLineWidth = 2f,
            strokeLineCap = StrokeCap.Round,
            strokeLineJoin = StrokeJoin.Round,
            pathBuilder = block,
        ).build()

    /** Stopwatch: tijd. */
    val Timer: ImageVector by lazy {
        outline("Timer") {
            moveTo(9.5f, 2f); lineTo(14.5f, 2f)
            moveTo(12f, 2f); lineTo(12f, 5f)
            moveTo(20f, 13f); arcTo(8f, 8f, 0f, true, true, 4f, 13f); arcTo(8f, 8f, 0f, true, true, 20f, 13f)
            moveTo(12f, 13f); lineTo(12f, 8.5f)
            moveTo(18.5f, 5.5f); lineTo(19.8f, 6.8f)
        }
    }

    /** Pijl tussen twee strepen: afstand. */
    val Distance: ImageVector by lazy {
        outline("Distance") {
            moveTo(3f, 6f); lineTo(3f, 18f)
            moveTo(21f, 6f); lineTo(21f, 18f)
            moveTo(6.5f, 12f); lineTo(17.5f, 12f)
            moveTo(9.5f, 9f); lineTo(6.5f, 12f); lineTo(9.5f, 15f)
            moveTo(14.5f, 9f); lineTo(17.5f, 12f); lineTo(14.5f, 15f)
        }
    }
}
