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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import nl.vrijbaan.ClosuresUiState
import nl.vrijbaan.R
import nl.vrijbaan.api.Closure
import nl.vrijbaan.api.Jam
import nl.vrijbaan.api.LaneSign
import nl.vrijbaan.api.PlannedClosure

/** Landelijk overzicht van files en afsluitingen, te filteren op weg. */
@Composable
fun OverviewScreen(
    state: ClosuresUiState,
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
            is ClosuresUiState.Success -> ResultList(state)
        }
    }
}

/** Afsluitingen op hetzelfde portaal horen bij elkaar: één kaart per portaal. */
private data class GantryClosures(val first: Closure, val lanes: List<Closure>)

@Composable
private fun ResultList(state: ClosuresUiState.Success) {
    val gantries = state.closures
        .groupBy { Triple(it.road, it.carriageway, it.km?.let { km -> (km * 20).roundToInt() }) }
        .values
        .map { GantryClosures(it.first(), it.sortedBy { lane -> lane.lane ?: Int.MAX_VALUE }) }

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
        items(state.jams, key = { "jam-${it.road}-${it.carriageway}-${it.kmFrom}" }) { JamCard(it) }

        item { SectionHeader(stringResource(R.string.closures_header)) }
        if (gantries.isEmpty()) {
            item { QuietText(stringResource(R.string.no_closures)) }
        }
        items(gantries, key = { it.first.signId }) { ClosureCard(it) }

        item { SectionHeader(stringResource(R.string.planned_header)) }
        if (state.planned.isEmpty()) {
            item { QuietText(stringResource(R.string.no_planned)) }
        }
        items(state.planned, key = { "planned-${it.road}-${it.carriageway}-${it.kmFrom}-${it.start}" }) { PlannedCard(it) }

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
private fun JamCard(jam: Jam) {
    val color = speedColor(jam.averageSpeedKmh)
    AccentCard(color) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RoadTitle(jam.road, jam.towards, Modifier.weight(1f))
                Text(nl("%.0f", jam.averageSpeedKmh), style = NumberStyle.copy(fontSize = 26.sp), color = color)
                Text(" km/u", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            jam.label?.let { PlaceLine(it) }
            Text(
                stringResource(R.string.jam_detail, formatDistance(jam.lengthKm), nl("%.1f", jam.kmFrom), nl("%.1f", jam.kmTo), nl("%.0f", jam.minSpeedKmh)),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (jam.closures.isNotEmpty()) {
                val lanes = jam.closures.mapNotNull { it.lane }.distinct().sorted()
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                    Icon(Icons.Filled.Warning, null, tint = VrijbaanTheme.traffic.jam, modifier = Modifier.padding(end = 6.dp).width(16.dp))
                    Text(
                        stringResource(R.string.closure_in_jam, laneList(lanes)),
                        style = MaterialTheme.typography.labelLarge,
                        color = VrijbaanTheme.traffic.jam,
                    )
                }
            }
        }
    }
}

@Composable
private fun ClosureCard(group: GantryClosures) {
    val closure = group.first
    val hard = group.lanes.any { it.hard }
    AccentCard(if (hard) VrijbaanTheme.traffic.jam else VrijbaanTheme.traffic.slow) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                RoadTitle(closure.road ?: "?", closure.towards)
                closure.near?.let { PlaceLine("bij ${it.label}") }
                Text(
                    buildString {
                        closure.km?.let { append(nl("km %.1f", it)) }
                        val lanes = group.lanes.mapNotNull { it.lane }
                        if (lanes.isNotEmpty()) append(" · strook ${lanes.joinToString(", ")}")
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.width(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                group.lanes.take(4).forEach {
                    LaneBoard(LaneSign(it.lane, it.aspect, null), 34.dp)
                }
            }
        }
    }
}

@Composable
private fun PlannedCard(closure: PlannedClosure) {
    val color = if (closure.active) VrijbaanTheme.traffic.jam else VrijbaanTheme.traffic.slow
    AccentCard(color) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            RoadTitle(closure.road, closure.towards)
            closure.between?.let { PlaceLine(it) }
            Text(
                plannedText(closure.label, closure.active, closure.start, closure.end),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                color = color,
            )
            Text(
                nl("km %.1f – %.1f", closure.kmFrom, closure.kmTo),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "Strook 2", "Stroken 1 en 2", "Stroken 1, 2 en 3". */
fun laneList(lanes: List<Int>): String = when (lanes.size) {
    0 -> "Strook ?"
    1 -> "Strook ${lanes.single()}"
    else -> "Stroken ${lanes.dropLast(1).joinToString(", ")} en ${lanes.last()}"
}
