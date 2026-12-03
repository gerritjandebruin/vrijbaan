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
import androidx.compose.material3.Button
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import nl.vrijbaan.R
import nl.vrijbaan.api.Carriageway
import nl.vrijbaan.api.GantryAhead
import nl.vrijbaan.api.LaneSign
import nl.vrijbaan.api.Place
import nl.vrijbaan.api.RoadAhead
import nl.vrijbaan.api.SectionControl
import nl.vrijbaan.api.SignalAspect
import nl.vrijbaan.api.SlowStretch
import nl.vrijbaan.api.SpeedLevel
import nl.vrijbaan.driving.LocationStatus
import nl.vrijbaan.driving.SectionProgress
import nl.vrijbaan.driving.fineThresholdKmh
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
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
) = MaterialTheme(colorScheme = MaterialTheme.colorScheme, typography = drivingTypography(MaterialTheme.typography)) {
    Box(modifier = modifier.fillMaxSize()) {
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

/**
 * Tijdens het rijden lees je in een blik, op armlengte: geen tekst onder de 15 sp, lopende tekst 18 sp.
 * Geldt voor het hele rijscherm; overzicht en instellingen houden de gewone maten.
 */
fun drivingTypography(base: Typography): Typography = base.copy(
    labelSmall = base.labelSmall.copy(fontSize = 15.sp, lineHeight = 20.sp),
    labelMedium = base.labelMedium.copy(fontSize = 15.sp, lineHeight = 20.sp),
    labelLarge = base.labelLarge.copy(fontSize = 16.sp, lineHeight = 22.sp),
    bodySmall = base.bodySmall.copy(fontSize = 16.sp, lineHeight = 22.sp),
    bodyMedium = base.bodyMedium.copy(fontSize = 18.sp, lineHeight = 24.sp),
    bodyLarge = base.bodyLarge.copy(fontSize = 18.sp, lineHeight = 24.sp),
    titleMedium = base.titleMedium.copy(fontSize = 20.sp, lineHeight = 26.sp),
    titleLarge = base.titleLarge.copy(fontSize = 24.sp, lineHeight = 30.sp),
    headlineMedium = base.headlineMedium.copy(fontSize = 30.sp, lineHeight = 36.sp),
)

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
        item { HeroCard(ahead) }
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
        item { ProfileSection(ahead, lookaheadKm, onLookaheadChange) }
        if (ahead.items.isEmpty()) {
            item { ClearRoad(ahead.lookaheadKm) }
        }
        itemsIndexed(ahead.items) { index, item ->
            val first = index == 0
            val last = index == ahead.items.lastIndex
            when (item) {
                    is GantryAhead -> GantryRow(item, first, last)
                is SlowStretch -> StretchRow(item, first, last)
            }
        }
    }
}

/** Kop: wegschild, richting, tussen welke afritten, en de snelheden hier. */
@Composable
private fun HeroCard(ahead: RoadAhead) {
    val position = ahead.position
    val here = ahead.place
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoadShield(position.road, large = true)
                Spacer(Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        stringResource(R.string.towards),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    PlaceText(
                        here.towards ?: directionLabel(position.carriageway),
                        style = MaterialTheme.typography.headlineMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            (here.label ?: placesLabel(here.previous, here.next))?.let {
                PlaceText(
                    it,
                    modifier = Modifier.padding(top = 10.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HorizontalDivider(
                modifier = Modifier.padding(vertical = 12.dp),
                color = MaterialTheme.colorScheme.outlineVariant,
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                Stat(stringResource(R.string.stat_sign), Modifier.weight(1f)) {
                    val sign = ahead.signHereKmh
                    if (sign != null) {
                        SpeedSign(sign, 40.dp)
                    } else {
                        Text("–", style = NumberStyle.copy(fontSize = 32.sp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                Stat(stringResource(R.string.stat_measured), Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(
                            ahead.speedHereKmh?.let { nl("%.0f", it) } ?: "–",
                            style = NumberStyle.copy(fontSize = 36.sp),
                            color = if (ahead.speedHereKmh == null) MaterialTheme.colorScheme.onSurfaceVariant else speedColor(ahead.speedHereKmh),
                        )
                        Text(
                            " km/u",
                            modifier = Modifier.padding(bottom = 6.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Stat(stringResource(R.string.stat_position), Modifier.weight(1f)) {
                    Column {
                        Text(
                            nl("km %.1f", position.km),
                            style = MaterialTheme.typography.titleLarge,
                        )
                        Text(
                            directionLabel(position.carriageway),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            if (ahead.laneSpeedsHere.size > 1) {
                Row(modifier = Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.stat_lanes).uppercase(),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(end = 12.dp),
                    )
                    LaneSpeeds(ahead.laneSpeedsHere, height = 30.dp)
                }
            }
        }
    }
}

@Composable
private fun Stat(label: String, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            label.uppercase(),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 1.sp,
        )
        Box(modifier = Modifier.heightIn(min = 40.dp), contentAlignment = Alignment.CenterStart) { content() }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ProfileSection(ahead: RoadAhead, lookaheadKm: Int, onLookaheadChange: (Int) -> Unit) {
    Column(modifier = Modifier.padding(top = 16.dp, bottom = 4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.ahead_title),
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.weight(1f),
            )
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
        SpeedProfileBar(ahead.profile, ahead.lookaheadKm)
    }
}

/** Trajectcontrole: zit je erin, dan hoe ver nog tot het eind; anders hoe ver tot het begin. */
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
                Text(
                    "${section.name} · ${formatDistance(section.lengthKm)}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                )
                if (section.matrixSpeedsKmh.isNotEmpty()) {
                    Text(
                        stringResource(R.string.section_matrix, section.matrixSpeedsKmh.joinToString(" en ")),
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
                // Bronvermelding: geen rij-informatie, dus bewust klein.
                Text(
                    stringResource(R.string.osm_attribution),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.6f),
                )
            }
            section.maxSpeedKmh?.let {
                Spacer(Modifier.width(12.dp))
                SpeedSign(it, 52.dp)
            }
        }
    }
}

/**
 * In een trajectcontrole: hoe hard je gemiddeld nog mag (het grootste getal: daar stuur je op), je
 * gemiddelde en hoe lang je minstens nog onderweg moet zijn, met één gekleurde regel als oordeel.
 * De uitleg staat achter een tik op de kaart, voor als je stilstaat. De tijd telt per seconde door.
 */
@Composable
fun SectionProgressCard(progress: SectionProgress, modifier: Modifier = Modifier, expandedInitially: Boolean = false) {
    var now by remember(progress.computedAtMs) { mutableLongStateOf(progress.computedAtMs) }
    LaunchedEffect(progress.computedAtMs) {
        while (true) {
            delay(1_000)
            now = System.currentTimeMillis()
        }
    }
    var expanded by rememberSaveable { mutableStateOf(expandedInitially) }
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
    val matrix = progress.matrixSpeedsKmh.takeIf { it.isNotEmpty() }?.joinToString(" en ")
    val status: Pair<String, Color>? = when {
        progress.positionLost -> stringResource(R.string.section_status_lost) to traffic.slow
        matrix != null -> stringResource(R.string.section_status_matrix, matrix) to traffic.slow
        progress.isTooFast -> stringResource(R.string.section_status_too_fast) to traffic.jam
        progress.unlimited -> stringResource(R.string.section_status_free) to traffic.free
        average != null && limit != null -> stringResource(R.string.section_status_ok) to traffic.free
        else -> null
    }
    Surface(
        onClick = { expanded = !expanded },
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = modifier.fillMaxWidth().padding(top = 12.dp),
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        progress.name,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        stringResource(R.string.section_remaining_short, formatDistance(progress.sectionRemainingKm)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = muted,
                    )
                }
                limit?.let { SpeedSign(it, 64.dp) }
            }
            status?.let { (text, color) ->
                Text(
                    text,
                    modifier = Modifier.padding(top = 10.dp),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = color,
                )
            }
            Row(modifier = Modifier.padding(top = 12.dp), verticalAlignment = Alignment.Top) {
                SectionStat(
                    stringResource(R.string.section_allowed),
                    if (progress.unlimited) stringResource(R.string.section_free) else allowed?.let { nl("%.0f", it) } ?: "–",
                    if (progress.unlimited) "" else "km/u",
                    allowedColor.copy(alpha = dim),
                    Modifier.weight(1.15f),
                    valueSize = 60,
                )
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SectionStat(
                        stringResource(R.string.section_average),
                        average?.let { nl("%.0f", it) } ?: "–",
                        "km/u",
                        averageColor.copy(alpha = dim),
                    )
                    SectionStat(
                        stringResource(R.string.section_min_time),
                        progress.minRemainingSecondsAt(now)?.let(::formatDuration) ?: "–",
                        "",
                        MaterialTheme.colorScheme.onSurface.copy(alpha = dim),
                    )
                }
            }
            Column(modifier = Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                BarRow(
                    stringResource(R.string.section_distance),
                    distanceFraction,
                    MaterialTheme.colorScheme.primary,
                    "${formatDistance(progress.measuredKm)} / ${formatDistance(progress.measuredTotalKm)}",
                )
                if (timeFraction != null) {
                    BarRow(
                        stringResource(R.string.section_time),
                        timeFraction,
                        if (timeFraction + 0.005 >= distanceFraction) traffic.free else traffic.jam,
                        "${formatDuration(progress.elapsedSecondsAt(now))} / ${formatDuration(progress.minTotalSeconds ?: 0.0)}",
                    )
                }
            }
            if (expanded) {
                val notes = buildList {
                    matrix?.let { add(stringResource(R.string.section_matrix, it)) }
                    if (progress.isTooFast && limit != null) add(stringResource(R.string.section_too_fast, limit))
                    if (limit != null) {
                        val threshold = fineThresholdKmh(limit)
                        add(
                            if (average != null) {
                                stringResource(R.string.section_fine, threshold, nl("%.0f", average))
                            } else {
                                stringResource(R.string.section_fine_unknown, threshold)
                            },
                        )
                    }
                    if (limit != null && timeFraction != null) add(stringResource(R.string.section_bars_hint, limit))
                    add(stringResource(R.string.section_traject_remaining, formatDistance(progress.trajectRemainingKm)))
                    if (!progress.fromStart) add(stringResource(R.string.section_measured_since, clockText(progress.startedAtWallMs)))
                    progress.limitNote?.let { add("Maximum: $it") }
                    if (progress.limitDependsOnSigns) add(stringResource(R.string.section_signs))
                    if (progress.positionLost) add(stringResource(R.string.section_lost_detail))
                }
                notes.forEach {
                    Text(it, modifier = Modifier.padding(top = 10.dp), style = MaterialTheme.typography.bodyMedium, color = muted)
                }
            } else {
                Text(
                    stringResource(R.string.section_details_hint),
                    modifier = Modifier.padding(top = 12.dp),
                    style = MaterialTheme.typography.labelMedium,
                    color = muted,
                )
            }
            // Bronvermelding: geen rij-informatie, dus bewust klein.
            Text(
                stringResource(R.string.osm_attribution),
                modifier = Modifier.padding(top = 8.dp),
                fontSize = 12.sp,
                color = muted.copy(alpha = 0.7f),
            )
        }
    }
}

/** Label, balk en waarde op één regel: "Afstand ███░░ 2,9 / 4,3 km". */
@Composable
private fun BarRow(label: String, fraction: Double, color: Color, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            label.uppercase(),
            modifier = Modifier.width(88.dp),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            letterSpacing = 1.sp,
        )
        SectionBar(fraction, color, Modifier.weight(1f))
        Text(
            value,
            modifier = Modifier.width(128.dp).padding(start = 8.dp),
            style = MaterialTheme.typography.labelMedium,
            textAlign = TextAlign.End,
            maxLines = 1,
        )
    }
}

/** Een gevulde balk, 0..1. */
@Composable
private fun SectionBar(fraction: Double, color: Color, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(16.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Box(
            Modifier
                .fillMaxWidth(fraction.toFloat().coerceIn(0.02f, 1f))
                .fillMaxHeight()
                .clip(RoundedCornerShape(8.dp))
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
    valueSize: Int = 36,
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

private fun clockText(wallMs: Long): String =
    java.time.format.DateTimeFormatter.ofPattern("HH:mm")
        .withZone(java.time.ZoneId.systemDefault())
        .format(java.time.Instant.ofEpochMilli(wallMs))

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
        Distance(distanceKm, Modifier.width(68.dp).padding(top = 12.dp))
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
        Text(number, style = NumberStyle.copy(fontSize = 22.sp), textAlign = TextAlign.End)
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
        }
    }
}

@Composable
private fun StretchRow(stretch: SlowStretch, first: Boolean, last: Boolean) {
    val color = if (stretch.level == SpeedLevel.JAM) VrijbaanTheme.traffic.jam else VrijbaanTheme.traffic.slow
    TimelineRow(stretch.distanceKm, color, first, last) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    stringResource(if (stretch.level == SpeedLevel.JAM) R.string.stretch_jam_title else R.string.stretch_slow_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = color,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    nl("%.0f km/u", stretch.averageSpeedKmh),
                    style = NumberStyle.copy(fontSize = 18.sp),
                    color = color,
                )
            }
            Text(
                stringResource(R.string.stretch_detail, formatDistance(stretch.lengthKm), nl("%.0f", stretch.minSpeedKmh)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            LaneSpeeds(stretch.lanes, Modifier.padding(top = 4.dp))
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
    val size = minOf(42.dp, fit)
    Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
        lanes.forEach { LaneBoard(it, size) }
    }
}

/** Schermrand (2 x 16) + afstand (68) + tussenruimte (6) + rail (20) + tussenruimte (12). */
private val TIMELINE_FIXED_WIDTH = 138.dp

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

@Composable
fun directionLabel(carriageway: Carriageway): String = when (carriageway) {
    Carriageway.RIGHT -> stringResource(R.string.direction_right)
    Carriageway.LEFT -> stringResource(R.string.direction_left)
    Carriageway.UNKNOWN -> stringResource(R.string.direction_pending)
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

// --- Plaatsnamen ------------------------------------------------------------

/** "tussen afrit 5 Breukelen en afrit 6 Maarssen", of de helft als er maar één bekend is. */
fun placesLabel(previous: Place?, next: Place?): String? = when {
    previous != null && next != null -> "tussen ${previous.label} en ${next.label}"
    previous != null -> "na ${previous.label}"
    next != null -> "vóór ${next.label}"
    else -> null
}
