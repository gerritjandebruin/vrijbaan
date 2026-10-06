package nl.vrijbaan.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import nl.vrijbaan.ClosuresUiState
import nl.vrijbaan.R
import nl.vrijbaan.core.model.Carriageway
import nl.vrijbaan.core.model.ClosedLane
import nl.vrijbaan.core.model.JamWithClosures
import nl.vrijbaan.core.model.LaneSign
import nl.vrijbaan.core.model.PlaceIndex

/** Landelijk overzicht van files en afsluitingen, te filteren op weg. */
@Composable
fun OverviewScreen(
    state: ClosuresUiState,
    places: PlaceIndex,
    roadFilter: String,
    onRoadFilterChange: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxSize()) {
        OutlinedTextField(
            value = roadFilter,
            onValueChange = onRoadFilterChange,
            placeholder = { Text(stringResource(R.string.road_filter_label)) },
            leadingIcon = { Icon(Icons.Filled.Search, contentDescription = null) },
            singleLine = true,
            shape = RoundedCornerShape(16.dp),
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                unfocusedBorderColor = Color.Transparent,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 8.dp),
        )
        when (state) {
            ClosuresUiState.Idle, ClosuresUiState.Loading -> EmptyState(stringResource(R.string.loading), busy = true)
            is ClosuresUiState.Error -> EmptyState(
                icon = Icons.Filled.Warning,
                title = stringResource(R.string.load_failed),
                body = state.message,
            )
            is ClosuresUiState.Success -> ResultList(state, places)
        }
    }
}

/** Afsluitingen op hetzelfde portaal horen bij elkaar: één kaart per portaal. */
private data class GantryClosures(val first: ClosedLane, val lanes: List<ClosedLane>)

@Composable
private fun ResultList(state: ClosuresUiState.Success, places: PlaceIndex) {
    val gantries = state.closures
        .groupBy { Triple(it.location.road, it.location.carriageway, it.location.kilometer?.let { km -> (km * 20).roundToInt() }) }
        .values
        .map { GantryClosures(it.first(), it.sortedBy { lane -> lane.location.lane ?: Int.MAX_VALUE }) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                CountTile(state.jams.size, stringResource(R.string.jams_header), VrijbaanTheme.traffic.jam, Modifier.weight(1f))
                CountTile(gantries.size, stringResource(R.string.closures_header), VrijbaanTheme.traffic.slow, Modifier.weight(1f))
            }
        }
        item { SectionHeader(stringResource(R.string.jams_header)) }
        if (state.jams.isEmpty()) {
            item { QuietText(stringResource(R.string.no_jams)) }
        }
        items(state.jams, key = { "jam-${it.jam.road}-${it.jam.carriageway}-${it.jam.kmFrom}" }) { JamCard(it, places) }

        item { SectionHeader(stringResource(R.string.closures_header)) }
        if (gantries.isEmpty()) {
            item { QuietText(stringResource(R.string.no_closures)) }
        }
        items(gantries, key = { it.first.signal.unitId }) { ClosureCard(it, places) }

        item {
            Text(
                stringResource(
                    R.string.overview_footer,
                    nl("%,d", state.totalMeasurements),
                    nl("%,d", state.totalSignals),
                ),
                modifier = Modifier.padding(top = 12.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun CountTile(count: Int, label: String, color: Color, modifier: Modifier = Modifier) {
    Surface(shape = RoundedCornerShape(20.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh, modifier = modifier) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("$count", style = NumberStyle.copy(fontSize = 34.sp), color = color)
            Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        title,
        modifier = Modifier.padding(top = 14.dp, bottom = 2.dp, start = 4.dp),
        style = MaterialTheme.typography.titleLarge,
    )
}

@Composable
private fun QuietText(text: String) {
    Text(
        text,
        modifier = Modifier.padding(start = 4.dp),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

/** Kaart met een gekleurde rand links in de kleur van de doorstroming. */
@Composable
private fun AccentCard(accent: Color, content: @Composable () -> Unit) {
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(modifier = Modifier.height(IntrinsicSize.Min)) {
            Box(Modifier.width(5.dp).fillMaxHeight().background(accent))
            Box(Modifier.weight(1f).padding(16.dp)) { content() }
        }
    }
}

@Composable
private fun RoadTitle(road: String, towards: String?, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        RoadShield(road)
        Spacer(Modifier.width(10.dp))
        PlaceText(
            towards?.let { "→ $it" } ?: "",
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun JamCard(jamWithClosures: JamWithClosures, places: PlaceIndex) {
    val jam = jamWithClosures.jam
    val color = speedColor(jam.averageSpeedKmh)
    AccentCard(color) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                val towards = places.describe(jam.road, (jam.kmFrom + jam.kmTo) / 2, jam.carriageway).towards
                RoadTitle(jam.road, towards, Modifier.weight(1f))
                Text(nl("%.0f", jam.averageSpeedKmh), style = NumberStyle.copy(fontSize = 26.sp), color = color)
                Text(" km/u", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val (from, to) = places.between(jam.road, jam.kmFrom, jam.kmTo, jam.carriageway)
            placesLabel(from, to)?.let { PlaceLine(it) }
            Text(
                stringResource(R.string.jam_detail, formatDistance(jam.lengthKm), nl("%.1f", jam.kmFrom), nl("%.1f", jam.kmTo), nl("%.0f", jam.minSpeedKmh)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (jamWithClosures.closuresAhead.isNotEmpty()) {
                val lanes = jamWithClosures.closuresAhead.mapNotNull { it.location.lane }.distinct().sorted()
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                    Icon(Icons.Filled.Warning, null, tint = VrijbaanTheme.traffic.jam, modifier = Modifier.padding(end = 6.dp).width(16.dp))
                    Text(
                        stringResource(R.string.closure_in_jam, lanes.joinToString(" en ").ifEmpty { "?" }),
                        style = MaterialTheme.typography.labelLarge,
                        color = VrijbaanTheme.traffic.jam,
                    )
                }
            }
        }
    }
}

@Composable
private fun ClosureCard(group: GantryClosures, places: PlaceIndex) {
    val location = group.first.location
    val road = location.road
    val km = location.kilometer
    val hard = group.lanes.any { it.isHardClosure }
    AccentCard(if (hard) VrijbaanTheme.traffic.jam else VrijbaanTheme.traffic.slow) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val towards = if (road != null && km != null && location.carriageway != Carriageway.UNKNOWN) {
                    places.describe(road, km, location.carriageway).towards
                } else {
                    null
                }
                RoadTitle(road ?: "?", towards)
                val near = if (road != null && km != null) places.nearest(road, km, maxKm = 1.5) else null
                near?.let { PlaceLine("bij ${it.label}") }
                Text(
                    buildString {
                        km?.let { append(nl("km %.1f", it)) }
                        val lanes = group.lanes.mapNotNull { it.location.lane }
                        if (lanes.isNotEmpty()) append(" · strook ${lanes.joinToString(", ")}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                group.lanes.take(4).forEach {
                    LaneBoard(LaneSign(it.location.lane, it.signal.aspect, it.signal.speedLimitKmh), 34.dp)
                }
            }
        }
    }
}
