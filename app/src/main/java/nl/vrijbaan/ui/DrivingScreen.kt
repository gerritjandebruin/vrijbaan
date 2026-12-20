package nl.vrijbaan.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Slider
import androidx.compose.material3.TextButton
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Typography
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.vrijbaan.R
import nl.vrijbaan.api.BridgeAhead
import nl.vrijbaan.api.GantryAhead
import nl.vrijbaan.api.IncidentAhead
import nl.vrijbaan.api.LaneSign
import nl.vrijbaan.api.RoadAhead
import nl.vrijbaan.api.PlannedAhead
import nl.vrijbaan.api.SectionControl
import nl.vrijbaan.api.SignalAspect
import nl.vrijbaan.api.SlowStretch
import nl.vrijbaan.api.SpeedLevel
import nl.vrijbaan.api.delayText
import nl.vrijbaan.driving.LocationStatus
import nl.vrijbaan.driving.SectionProgress
import nl.vrijbaan.driving.SimulationState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import kotlinx.coroutines.delay

/**
 * Het hoofdscherm tijdens het rijden: waar je bent, en daaronder als
 * tijdlijn alles wat er op jouw weg in jouw richting aankomt.
 */
@Composable
fun DrivingScreen(
    trackingRequested: Boolean,
    status: LocationStatus,
    lookaheadKm: Int,
    onLookaheadChange: (Int) -> Unit,
    onEnableLocation: () -> Unit,
    modifier: Modifier = Modifier,
    sectionProgress: SectionProgress? = null,
    simulation: SimulationState? = null,
    onSimulationToggle: () -> Unit = {},
    onSimulationSeek: (Double) -> Unit = {},
) = MaterialTheme(colorScheme = MaterialTheme.colorScheme, typography = drivingTypography(MaterialTheme.typography)) {
    Column(modifier = modifier.fillMaxSize()) {
        if (trackingRequested && simulation?.route != null) {
            SimulationBar(simulation, onSimulationToggle, onSimulationSeek)
        }
        Box(modifier = Modifier.fillMaxWidth().weight(1f)) {
            if (!trackingRequested) {
                EmptyState(
                    icon = Icons.Filled.LocationOn,
                    title = stringResource(R.string.location_off_title),
                    body = stringResource(R.string.location_off),
                    action = stringResource(R.string.enable_location) to onEnableLocation,
                )
                return@Box
            }
            when (status) {
                LocationStatus.Disabled, LocationStatus.Searching -> EmptyState(
                    title = stringResource(R.string.location_searching),
                    busy = true,
                )
                LocationStatus.AwaitingData -> EmptyState(
                    title = stringResource(R.string.location_awaiting_data),
                    busy = true,
                )
                is LocationStatus.OffRoad -> {
                    val section = status.sections.firstOrNull()
                    if (sectionProgress?.positionLost == true) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp)) { SectionProgressCard(sectionProgress) }
                    } else if (section != null) {
                        Column(modifier = Modifier.padding(horizontal = 16.dp)) {
                            if (section.isHere && sectionProgress != null) SectionProgressCard(sectionProgress) else SectionControlCard(section)
                        }
                    } else {
                        EmptyState(
                            icon = Icons.Filled.Place,
                            title = stringResource(R.string.location_off_road_title),
                            body = stringResource(R.string.location_off_road),
                        )
                    }
                }
                is LocationStatus.OnRoad -> RoadAheadContent(status.ahead, lookaheadKm, onLookaheadChange, sectionProgress)
            }
        }
    }
}

/**
 * Demo-modus: welke route er gereden wordt, waar je bent, en knoppen om te pauzeren, terug te spoelen of
 * te verspringen. Zo zie je meteen dat dit geen echte rit is.
 */
@Composable
private fun SimulationBar(simulation: SimulationState, onToggle: () -> Unit, onSeek: (Double) -> Unit) {
    val route = simulation.route ?: return
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 8.dp),
    ) {
        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.simulation_bar, route.road),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                    )
                    val km = simulation.fix?.km
                    Text(
                        if (km != null) nl("km %.1f · %d km/u", km, if (simulation.playing) simulation.speedKmh else 0) else stringResource(R.string.simulation_loading_short),
                        style = MaterialTheme.typography.labelMedium,
                    )
                }
                TextButton(onClick = { onSeek(0.0) }, enabled = simulation.points.size > 1) {
                    Text(stringResource(R.string.simulation_restart))
                }
                FilledTonalButton(onClick = onToggle, enabled = simulation.points.size > 1) {
                    Text(stringResource(if (simulation.playing) R.string.simulation_pause else R.string.simulation_play))
                }
            }
            if (simulation.points.size > 1) {
                Slider(
                    value = simulation.travelledKm.toFloat(),
                    onValueChange = { onSeek(it.toDouble()) },
                    valueRange = 0f..simulation.lengthKm.toFloat().coerceAtLeast(0.1f),
                    modifier = Modifier.fillMaxWidth().height(32.dp),
                )
            }
            simulation.error?.let {
                Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.error)
            }
        }
    }
}

/**
 * Tijdens het rijden lees je in een blik, op armlengte in een houder: geen tekst onder de 17 sp,
 * lopende tekst 20 sp. Geldt voor het hele rijscherm; overzicht en instellingen houden de gewone maten.
 */
fun drivingTypography(base: Typography): Typography = base.copy(
    labelSmall = base.labelSmall.copy(fontSize = 17.sp, lineHeight = 22.sp),
    labelMedium = base.labelMedium.copy(fontSize = 17.sp, lineHeight = 22.sp),
    labelLarge = base.labelLarge.copy(fontSize = 18.sp, lineHeight = 24.sp),
    bodySmall = base.bodySmall.copy(fontSize = 18.sp, lineHeight = 24.sp),
    bodyMedium = base.bodyMedium.copy(fontSize = 20.sp, lineHeight = 26.sp),
    bodyLarge = base.bodyLarge.copy(fontSize = 21.sp, lineHeight = 28.sp),
    titleMedium = base.titleMedium.copy(fontSize = 23.sp, lineHeight = 30.sp),
    titleLarge = base.titleLarge.copy(fontSize = 27.sp, lineHeight = 34.sp),
    headlineMedium = base.headlineMedium.copy(fontSize = 34.sp, lineHeight = 40.sp),
)

/** Getallen in de tijdlijn: afstand en snelheid, het eerste waar je oog op valt. */
private val TIMELINE_NUMBER_SP = 28.sp

@Composable
private fun RoadAheadContent(
    ahead: RoadAhead,
    lookaheadKm: Int,
    onLookaheadChange: (Int) -> Unit,
    sectionProgress: SectionProgress?,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
    ) {
        if (!ahead.directionKnown) {
            item {
                Text(
                    stringResource(R.string.direction_unknown),
                    modifier = Modifier.padding(top = 20.dp, start = 4.dp, end = 4.dp),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            return@LazyColumn
        }
        val section = ahead.sectionControls.firstOrNull()
        when {
            // Positie even kwijt: de laatste stand blijft staan, ook als de server je niet meer in de sectie ziet.
            sectionProgress?.positionLost == true -> item { SectionProgressCard(sectionProgress) }
            section != null -> item {
                if (section.isHere && sectionProgress != null) SectionProgressCard(sectionProgress) else SectionControlCard(section)
            }
        }
        if (ahead.signHereKmh != null || ahead.legalSpeedKmh != null) {
            item { SpeedHere(ahead) }
        }
        item { ProfileSection(ahead, lookaheadKm, onLookaheadChange) }
        val timeline = ahead.timeline
        if (timeline.isEmpty()) {
            item { ClearRoad(ahead.lookaheadKm) }
        }
        itemsIndexed(timeline) { index, item ->
            val first = index == 0
            val last = index == timeline.lastIndex
            when (item) {
                is GantryAhead -> GantryRow(item, first, last)
                is SlowStretch -> StretchRow(item, first, last)
                is IncidentAhead -> IncidentRow(item, first, last)
                is BridgeAhead -> BridgeRow(item, first, last)
                is PlannedAhead -> PlannedRow(item, first, last)
            }
        }
    }
}

/**
 * Hoe hard je hier mag: het matrixbord van het laatste portaal als dat een snelheid toont, anders het
 * verkeersbord langs de weg (RWS), met het tijdvak eronder als dat er is ("6-19 u 100, anders 130").
 */
@Composable
private fun SpeedHere(ahead: RoadAhead) {
    val matrix = ahead.signHereKmh
    val kmh = matrix ?: ahead.legalSpeedKmh ?: return
    Row(modifier = Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        SpeedSign(kmh, 56.dp)
        Spacer(Modifier.width(14.dp))
        Column {
            Text(
                stringResource(if (matrix != null) R.string.speed_here_matrix else R.string.speed_here_legal),
                style = MaterialTheme.typography.titleMedium,
            )
            ahead.legalSpeedNote?.takeIf { matrix == null }?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileSection(ahead: RoadAhead, lookaheadKm: Int, onLookaheadChange: (Int) -> Unit) {
    Column(modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.ahead_title), style = MaterialTheme.typography.titleMedium)
                // Wat alle files samen kosten: het getal waarmee je kiest tussen doorrijden en afslaan.
                delayText(ahead.delayMinutes)?.let {
                    Spacer(Modifier.width(10.dp))
                    Text(
                        it.replace(' ', '\u00A0'),
                        style = NumberStyle.copy(fontSize = TIMELINE_NUMBER_SP),
                        color = VrijbaanTheme.traffic.jam,
                        maxLines = 1,
                    )
                }
            }
            val options = listOf(10, 20, 30)
            SingleChoiceSegmentedButtonRow(modifier = Modifier.height(44.dp)) {
                options.forEachIndexed { index, km ->
                    SegmentedButton(
                        selected = lookaheadKm == km,
                        onClick = { onLookaheadChange(km) },
                        shape = SegmentedButtonDefaults.itemShape(index, options.size),
                        icon = {},
                        label = { Text("$km km", style = MaterialTheme.typography.labelMedium) },
                    )
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        SpeedProfileBar(ahead.profile, ahead.lookaheadKm, points = ahead.speedPoints)
    }
}

/** Trajectcontrole vóór je (of hier, zonder meting): hoe ver nog, en het maximum. Bron in Over de app. */
@Composable
private fun SectionControlCard(section: SectionControl) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.secondaryContainer,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    ) {
        Row(modifier = Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Info, null, tint = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(14.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    if (section.isHere) {
                        stringResource(R.string.section_here, formatDistance(section.untilDistanceKm))
                    } else {
                        stringResource(R.string.section_ahead, formatDistance(section.distanceKm))
                    },
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                if (section.matrixSpeedsKmh.isNotEmpty()) {
                    Text(
                        stringResource(R.string.section_status_matrix, section.matrixSpeedsKmh.joinToString(" en ")),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }
            section.maxSpeedKmh?.let {
                Spacer(Modifier.width(12.dp))
                SpeedSign(it, 64.dp)
            }
        }
    }
}

/**
 * In een trajectcontrole, zonder leeswerk: hoe hard je gemiddeld nog mag (het grootste getal: daar stuur
 * je op), je gemiddelde en hoe lang je minstens nog onderweg moet zijn. Twee balken voor afstand en tijd:
 * groen zolang de tijd vóór de afstand loopt (gemiddeld onder het maximum), anders rood. Tekst alleen als
 * de cijfers niet te vertrouwen zijn. De tijd telt per seconde door.
 */
@Composable
fun SectionProgressCard(progress: SectionProgress, modifier: Modifier = Modifier) {
    var now by remember(progress.computedAtMs) { mutableLongStateOf(progress.computedAtMs) }
    LaunchedEffect(progress.computedAtMs) {
        while (true) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    val traffic = VrijbaanTheme.traffic
    val muted = MaterialTheme.colorScheme.onSurfaceVariant
    // Zonder positie zijn het de laatste waarden: gedimd, zodat je ziet dat ze niet meer meelopen.
    val dim = if (progress.positionLost) 0.45f else 1f
    val limit = progress.limitKmh
    val average = progress.averageKmh
    val averageColor = when {
        average == null || limit == null -> muted
        average > limit -> traffic.jam
        average > limit - 3 -> traffic.slow
        else -> traffic.free
    }
    val allowed = progress.allowedKmh
    val allowedColor = when {
        progress.unlimited -> traffic.free
        allowed == null || limit == null -> muted
        allowed < limit - 10 -> traffic.jam
        allowed < limit -> traffic.slow
        else -> traffic.free
    }
    val timeFraction = progress.timeFractionAt(now)
    val distanceFraction = progress.distanceFraction
    val onTrack = timeFraction == null || timeFraction + 0.005 >= distanceFraction
    val barColor = (if (onTrack) traffic.free else traffic.jam).copy(alpha = dim)
    val matrix = progress.matrixSpeedsKmh.takeIf { it.isNotEmpty() }?.joinToString(" en ")
    val warning = when {
        progress.positionLost -> stringResource(R.string.section_status_lost)
        matrix != null -> stringResource(R.string.section_status_matrix, matrix)
        else -> null
    }
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth().padding(top = 12.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                SectionStat(
                    stringResource(R.string.section_allowed),
                    if (progress.unlimited) stringResource(R.string.section_free) else allowed?.let { nl("%.0f", it) } ?: "–",
                    if (progress.unlimited) "" else "km/u",
                    allowedColor.copy(alpha = dim),
                    Modifier.weight(1f),
                    valueSize = 64,
                )
                limit?.let { SpeedSign(it, 76.dp) }
            }
            Row(modifier = Modifier.padding(top = 10.dp)) {
                SectionStat(
                    stringResource(R.string.section_average),
                    average?.let { nl("%.0f", it) } ?: "–",
                    "km/u",
                    averageColor.copy(alpha = dim),
                    Modifier.weight(1f),
                )
                SectionStat(
                    stringResource(R.string.section_min_time),
                    progress.minRemainingSecondsAt(now)?.let(::formatDuration) ?: "–",
                    "",
                    MaterialTheme.colorScheme.onSurface.copy(alpha = dim),
                    Modifier.weight(1f),
                )
            }
            Column(modifier = Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                BarRow(VrijbaanIcons.Distance, stringResource(R.string.section_distance), distanceFraction, barColor)
                timeFraction?.let { BarRow(VrijbaanIcons.Timer, stringResource(R.string.section_time), it, barColor) }
            }
            warning?.let {
                Text(
                    it,
                    modifier = Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = traffic.slow,
                )
            }
        }
    }
}

/** Symbool en balk: [icon] ████░░. Kleur van de balken: groen als de tijd vóór de afstand loopt. */
@Composable
private fun BarRow(icon: ImageVector, description: String, fraction: Double, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, contentDescription = description, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(30.dp))
        Spacer(Modifier.width(12.dp))
        SectionBar(fraction, color, Modifier.weight(1f))
    }
}

/** Een gevulde balk, 0..1. */
@Composable
private fun SectionBar(fraction: Double, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(22.dp)
            .clip(RoundedCornerShape(11.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant)
            // Rand om de hele baan: zo zie je waar de balk eindigt, ook als hij bijna leeg is.
            .border(2.dp, MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f), RoundedCornerShape(11.dp)),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.toFloat().coerceIn(0.02f, 1f))
                .fillMaxHeight()
                .clip(RoundedCornerShape(11.dp))
                .background(color),
        )
    }
}

@Composable
private fun SectionStat(
    label: String,
    value: String,
    unit: String,
    color: Color,
    modifier: Modifier = Modifier,
    valueSize: Int = 40,
) {
    Column(modifier = modifier) {
        Text(label.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, letterSpacing = 1.sp)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, style = NumberStyle.copy(fontSize = valueSize.sp), color = color, maxLines = 1)
            if (unit.isNotEmpty()) {
                Text(
                    " $unit",
                    modifier = Modifier.padding(bottom = (valueSize / 8).dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

/** 4:05, of 1:02:30 boven het uur. */
fun formatDuration(seconds: Double): String {
    val total = seconds.toLong()
    val h = total / 3600
    val m = (total % 3600) / 60
    val s = total % 60
    return if (h > 0) String.format(Dutch, "%d:%02d:%02d", h, m, s) else String.format(Dutch, "%d:%02d", m, s)
}

@Composable
private fun ClearRoad(lookaheadKm: Double) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
    ) {
        Row(modifier = Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.CheckCircle, null, tint = VrijbaanTheme.traffic.free, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(14.dp))
            Column {
                Text(stringResource(R.string.clear_road_title), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.nothing_ahead, nl("%.0f", lookaheadKm)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// --- Tijdlijn ---------------------------------------------------------------

/** Eén regel van de tijdlijn: afstand links, de "weg" in het midden, inhoud rechts. */
@Composable
private fun TimelineRow(
    distanceKm: Double,
    dotColor: Color,
    first: Boolean,
    last: Boolean,
    content: @Composable () -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
        Distance(distanceKm, Modifier.width(DISTANCE_WIDTH).padding(top = 12.dp))
        Spacer(Modifier.width(6.dp))
        TimelineRail(dotColor, first, last)
        Spacer(Modifier.width(12.dp))
        Box(modifier = Modifier.weight(1f).padding(top = 10.dp, bottom = 14.dp)) { content() }
    }
}

@Composable
private fun Distance(distanceKm: Double, modifier: Modifier = Modifier) {
    val (number, unit) = when {
        distanceKm <= 0.05 -> stringResource(R.string.here) to ""
        distanceKm < 1.0 -> nl("%.0f", (distanceKm * 1000 / 50).toInt() * 50.0) to "m"
        else -> nl("%.1f", distanceKm) to "km"
    }
    Column(modifier = modifier, horizontalAlignment = Alignment.End) {
        Text(number, style = NumberStyle.copy(fontSize = TIMELINE_NUMBER_SP), textAlign = TextAlign.End, maxLines = 1)
        if (unit.isNotEmpty()) {
            Text(unit, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun GantryRow(gantry: GantryAhead, first: Boolean, last: Boolean) {
    val traffic = VrijbaanTheme.traffic
    val dot = when {
        gantry.hasClosure -> traffic.jam
        gantry.lanes.all { it.aspect == SignalAspect.END_OF_RESTRICTIONS || it.aspect == SignalAspect.BLANK } -> traffic.free
        else -> MaterialTheme.colorScheme.primary
    }
    TimelineRow(gantry.distanceKm, dot, first, last) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            LaneBoards(gantry.lanes)
            // Wat de borden zeggen, zie je aan de borden zelf; alleen hoe ver
            // een reeks gelijke portalen doorloopt, staat er niet op.
            if (gantry.gantryCount > 1) {
                Text(
                    stringResource(R.string.gantry_run, formatDistance(gantry.untilDistanceKm)),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            gantry.causeLabel?.let {
                Text(it.replaceFirstChar(Char::uppercase), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            }
        }
    }
}

/** "Brug open tot 10:06" in de kleur van file, of "Brug open 10:54-11:00" als hij nog dicht is. */
@Composable
private fun BridgeRow(bridge: BridgeAhead, first: Boolean, last: Boolean) {
    val traffic = VrijbaanTheme.traffic
    val color = if (bridge.isOpen) traffic.jam else traffic.slow
    TimelineRow(bridge.distanceKm, color, first, last) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                if (bridge.isOpen) {
                    stringResource(R.string.bridge_open_until, clockTime(bridge.closesAt))
                } else {
                    stringResource(R.string.bridge_opens, clockTime(bridge.opensAt), clockTime(bridge.closesAt))
                },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = color,
            )
            bridge.near?.let { PlaceLine(it.label) }
        }
    }
}

/** Een afsluiting uit de planning: "Rijbaan dicht vanaf 21:00 tot zo 05:00", of "tot 05:00" als hij al geldt. */
@Composable
private fun PlannedRow(planned: PlannedAhead, first: Boolean, last: Boolean) {
    val color = if (planned.active) VrijbaanTheme.traffic.jam else VrijbaanTheme.traffic.slow
    TimelineRow(planned.distanceKm, color, first, last) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                plannedText(planned.label, planned.active, planned.start, planned.end),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = color,
            )
            Text(
                stringResource(R.string.planned_length, formatDistance(planned.untilDistanceKm - planned.distanceKm)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "Rijbaan dicht tot 05:00", "Weg dicht vanaf za 21:00 tot zo 05:00" of alleen "Rijbaan dicht". */
@Composable
fun plannedText(label: String, active: Boolean, start: Double?, end: Double?): String {
    val what = label.replaceFirstChar(Char::uppercase)
    return when {
        active && end != null -> stringResource(R.string.planned_until, what, dayTime(end))
        !active && start != null && end != null -> stringResource(R.string.planned_window, what, dayTime(start), dayTime(end))
        !active && start != null -> stringResource(R.string.planned_from, what, dayTime(start))
        else -> what
    }
}

/** "21:00" vandaag, "za 21:00" binnen een week, anders "18 jan 12:00". */
fun dayTime(epochSeconds: Double, now: java.time.ZonedDateTime = java.time.ZonedDateTime.now()): String {
    val moment = java.time.Instant.ofEpochSecond(epochSeconds.toLong()).atZone(now.zone)
    val days = java.time.temporal.ChronoUnit.DAYS.between(now.toLocalDate(), moment.toLocalDate())
    val time = "%02d:%02d".format(moment.hour, moment.minute)
    return when {
        days == 0L -> time
        days in -6..6 -> "${listOf("ma", "di", "wo", "do", "vr", "za", "zo")[moment.dayOfWeek.value - 1]} $time"
        else -> "${moment.dayOfMonth} ${listOf("jan", "feb", "mrt", "apr", "mei", "jun", "jul", "aug", "sep", "okt", "nov", "dec")[moment.monthValue - 1]} $time"
    }
}

/** 10:06, in de tijdzone van het toestel. */
fun clockTime(epochSeconds: Double): String =
    java.time.format.DateTimeFormatter.ofPattern("HH:mm")
        .format(java.time.Instant.ofEpochSecond(epochSeconds.toLong()).atZone(java.time.ZoneId.systemDefault()))

/** Een ongeval of pechgeval zonder file: één woord, in de kleur van "langzaam" bij gevaar. */
@Composable
private fun IncidentRow(incident: IncidentAhead, first: Boolean, last: Boolean) {
    val color = if (incident.isHazard) VrijbaanTheme.traffic.slow else MaterialTheme.colorScheme.onSurfaceVariant
    TimelineRow(incident.distanceKm, color, first, last) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, contentDescription = null, tint = color, modifier = Modifier.size(28.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                incident.label.replaceFirstChar(Char::uppercase),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = if (incident.isHazard) FontWeight.Bold else FontWeight.Normal,
                color = if (incident.isHazard) color else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

@Composable
private fun StretchRow(stretch: SlowStretch, first: Boolean, last: Boolean) {
    val color = if (stretch.level == SpeedLevel.JAM) VrijbaanTheme.traffic.jam else VrijbaanTheme.traffic.slow
    TimelineRow(stretch.distanceKm, color, first, last) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            // "File 10 km/u · 2,5 km": wat, hoe hard en hoe lang, zonder zinnen. Eén tekst, zodat hij
            // bij grote letters doorloopt naar een tweede regel in plaats van afgekapt te worden; harde
            // spaties houden "68 km/u" en "· 2,5 km" bij elkaar.
            val title = stringResource(if (stretch.level == SpeedLevel.JAM) R.string.stretch_jam_title else R.string.stretch_slow_title)
            val muted = MaterialTheme.colorScheme.onSurfaceVariant
            val number = NumberStyle.copy(fontSize = TIMELINE_NUMBER_SP).toSpanStyle().copy(color = color)
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(color = color)) { append(title) }
                    append("  ")
                    // Woordverbinder (U+2060) na de "/": anders breekt Android "km/" en "u" uit elkaar.
                    withStyle(number) { append(nl("%.0f", stretch.averageSpeedKmh) + " km/⁠u") }
                    withStyle(SpanStyle(color = muted)) {
                        append(" · " + formatDistance(stretch.lengthKm).replace(' ', ' '))
                    }
                    // De reden achteraan, vet: "ongeval" verandert je keuze meer dan de lengte.
                    stretch.causeLabel?.let {
                        withStyle(SpanStyle(color = muted)) { append(" · ") }
                        withStyle(SpanStyle(fontWeight = FontWeight.Bold)) { append(it.replace(' ', '\u00A0')) }
                    }
                    delayText(stretch.delayMinutes)?.let {
                        withStyle(SpanStyle(color = muted)) { append(" · ") }
                        withStyle(SpanStyle(color = color, fontWeight = FontWeight.Bold)) { append(it.replace(' ', '\u00A0')) }
                    }
                },
                style = MaterialTheme.typography.titleMedium,
            )
            LaneSpeeds(stretch.lanes, height = 40.dp)
        }
    }
}

/**
 * De borden van één portaal naast elkaar. Bij veel stroken (zes is geen
 * uitzondering) worden ze kleiner, zodat ook op een smal toestel alles past.
 */
@Composable
private fun LaneBoards(lanes: List<LaneSign>) {
    // Geen BoxWithConstraints: die mag niet binnen de tijdlijnrij, die zijn
    // hoogte via intrinsieke metingen bepaalt. De beschikbare breedte is
    // de schermbreedte min de vaste kolommen van de tijdlijn.
    val gap = 5.dp
    val available = LocalConfiguration.current.screenWidthDp.dp - TIMELINE_FIXED_WIDTH
    val fit = (available - gap * (lanes.size - 1).coerceAtLeast(0)) / lanes.size.coerceAtLeast(1)
    val size = minOf(58.dp, fit)
    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
        lanes.forEach { LaneBoard(it, size) }
    }
}

/** Breed genoeg voor "12,5" in [TIMELINE_NUMBER_SP]. */
private val DISTANCE_WIDTH = 76.dp

/** Schermrand (2 x 16) + afstand + tussenruimte (6) + rail (20) + tussenruimte (12). */
private val TIMELINE_FIXED_WIDTH = 70.dp + DISTANCE_WIDTH

@Composable
fun PlaceLine(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(
            Icons.Filled.Place,
            contentDescription = null,
            modifier = Modifier.size(15.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(4.dp))
        PlaceText(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** Lege of wachtende toestand: groot icoon of spinner, korte uitleg, eventueel een knop. */
@Composable
fun EmptyState(
    title: String,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    body: String? = null,
    busy: Boolean = false,
    action: Pair<String, () -> Unit>? = null,
) {
    Column(
        modifier = modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (busy) {
            CircularProgressIndicator(modifier = Modifier.size(40.dp), strokeWidth = 3.dp)
        } else if (icon != null) {
            Surface(shape = RoundedCornerShape(28.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                Icon(icon, null, modifier = Modifier.padding(20.dp).size(36.dp), tint = MaterialTheme.colorScheme.primary)
            }
        }
        Spacer(Modifier.height(20.dp))
        Text(title, style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
        body?.let {
            Spacer(Modifier.height(8.dp))
            Text(
                it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
        action?.let { (label, onClick) ->
            Spacer(Modifier.height(20.dp))
            Button(onClick = onClick) { Text(label, fontWeight = FontWeight.SemiBold) }
        }
    }
}
