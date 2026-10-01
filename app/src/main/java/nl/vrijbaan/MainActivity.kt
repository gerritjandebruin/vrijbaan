package nl.vrijbaan

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import nl.vrijbaan.core.model.Carriageway
import nl.vrijbaan.core.model.ClosedLane
import nl.vrijbaan.core.model.GantryAhead
import nl.vrijbaan.core.model.JamWithClosures
import nl.vrijbaan.core.model.LaneSign
import nl.vrijbaan.core.model.PlaceIndex
import nl.vrijbaan.core.model.RoadAhead
import nl.vrijbaan.core.model.RoadPlace
import nl.vrijbaan.core.model.SignalAspect
import nl.vrijbaan.core.model.SlowStretch
import nl.vrijbaan.core.model.SpeedLevel

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme {
                VrijbaanApp()
            }
        }
    }
}

private val JamRed = Color(0xFFD32F2F)
private val SlowOrange = Color(0xFFF57C00)
private val FreeGreen = Color(0xFF388E3C)
private val NoDataGrey = Color(0xFF9E9E9E)
private val BoardBlack = Color(0xFF1E1E1E)

private fun speedColor(speed: Double?): Color = when {
    speed == null -> NoDataGrey
    speed < 50 -> JamRed
    speed < 80 -> SlowOrange
    else -> FreeGreen
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VrijbaanApp(viewModel: ClosuresViewModel = viewModel()) {
    val context = LocalContext.current
    val locationProvider = remember(context) { DeviceLocationProvider(context) }
    var tab by rememberSaveable { mutableIntStateOf(0) }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        viewModel.trackingRequested = granted.values.any { it }
    }
    val requestLocation = {
        permissionLauncher.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }

    // Openen en wegrijden: locatie staat standaard aan, dus vraag bij de
    // eerste start meteen om toestemming in plaats van te wachten op een knop.
    LaunchedEffect(Unit) {
        if (viewModel.trackingRequested && !locationProvider.hasPermission()) requestLocation()
    }

    LaunchedEffect(viewModel.trackingRequested) {
        if (viewModel.trackingRequested && locationProvider.hasPermission()) {
            viewModel.onLocationTrackingStarted()
            locationProvider.locationUpdates().collect { location ->
                viewModel.onLocation(
                    latitude = location.latitude,
                    longitude = location.longitude,
                    // Een kompasrichting bij (bijna) stilstand is ruis; de
                    // ViewModel houdt dan de laatste bruikbare richting vast.
                    bearingDegrees = if (location.hasBearing() && location.speed > 1f) {
                        location.bearing.toDouble()
                    } else {
                        null
                    },
                )
            }
        } else if (!viewModel.trackingRequested) {
            viewModel.onLocationTrackingStopped()
        }
    }

    // Tijdens het rijden moet het scherm aan blijven, zoals bij een navigatie-app.
    val view = LocalView.current
    val keepOn = viewModel.trackingRequested && tab == 0
    DisposableEffect(view, keepOn) {
        view.keepScreenOn = keepOn
        onDispose { view.keepScreenOn = false }
    }

    // Laat "… geleden" meelopen zonder dat er iets ververst hoeft te worden.
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(10_000)
            now = System.currentTimeMillis()
        }
    }

    // Automatisch verversen loopt alleen zolang het scherm zichtbaar is;
    // in je zak hoeft de app geen data te verbruiken.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(viewModel.refreshIntervalSeconds) {
        val seconds = viewModel.refreshIntervalSeconds
        if (seconds <= 0) {
            if (viewModel.lastUpdatedAt == null) viewModel.refresh()
            return@LaunchedEffect
        }
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                // Meteen verversen bij openen en bij terugkeren uit de
                // achtergrond, maar alleen als wat er staat al verlopen is.
                val updatedAt = viewModel.lastUpdatedAt
                val age = updatedAt?.let { System.currentTimeMillis() - it }
                if (age == null || age >= seconds * 1_000L) {
                    viewModel.refresh(silent = updatedAt != null)
                }
                delay(seconds * 1_000L)
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    TextButton(onClick = { viewModel.refresh(silent = viewModel.lastUpdatedAt != null) }) {
                        Text(stringResource(R.string.refresh))
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            TabRow(selectedTabIndex = tab) {
                Tab(selected = tab == 0, onClick = { tab = 0 }, text = { Text(stringResource(R.string.tab_driving)) })
                Tab(selected = tab == 1, onClick = { tab = 1 }, text = { Text(stringResource(R.string.tab_overview)) })
            }
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    freshnessLabel(viewModel.lastUpdatedAt, now, viewModel.bytesThisSession),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                viewModel.lastRefreshError?.let { error ->
                    Text(
                        stringResource(R.string.refresh_failed, error),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                if (tab == 0) {
                    DrivingTab(viewModel, onEnableLocation = {
                        if (locationProvider.hasPermission()) viewModel.trackingRequested = true else requestLocation()
                    })
                } else {
                    OverviewTab(viewModel, onToggleLocation = { wanted ->
                        if (wanted && !locationProvider.hasPermission()) {
                            requestLocation()
                        } else {
                            viewModel.trackingRequested = wanted
                        }
                    })
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Onderweg: wat komt er aan op jouw weg, in jouw richting.
// ---------------------------------------------------------------------------

@Composable
private fun ColumnScope.DrivingTab(viewModel: ClosuresViewModel, onEnableLocation: () -> Unit) {
    if (!viewModel.trackingRequested) {
        Text(stringResource(R.string.location_off), style = MaterialTheme.typography.bodyLarge)
        Button(onClick = onEnableLocation) { Text(stringResource(R.string.enable_location)) }
        return
    }
    when (val status = viewModel.locationStatus) {
        LocationStatus.Disabled, LocationStatus.Searching -> Waiting(stringResource(R.string.location_searching))
        LocationStatus.AwaitingData -> Waiting(stringResource(R.string.location_awaiting_data))
        LocationStatus.OffRoad -> Text(stringResource(R.string.location_off_road), style = MaterialTheme.typography.bodyLarge)
        is LocationStatus.OnRoad -> RoadAheadView(status.ahead, viewModel)
    }
}

@Composable
private fun Waiting(message: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator()
        Text(message, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun ColumnScope.RoadAheadView(ahead: RoadAhead, viewModel: ClosuresViewModel) {
    val places = viewModel.places
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        val position = ahead.position
        val here = places.describe(position.road, position.kilometer, position.carriageway)
        Column(modifier = Modifier.weight(1f)) {
            Text(
                here.towards?.let { "${position.road} → $it" } ?: position.road,
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            placesLabel(here.previous, here.next)?.let {
                Text(it, style = MaterialTheme.typography.bodyLarge)
            }
            Text(
                "km ${"%.1f".format(position.kilometer)} · ${directionLabel(position.carriageway)}",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        ahead.signHereKmh?.let { SpeedSign(it, size = 56) }
        MeasuredSpeed(ahead.speedHereKmh)
    }

    if (!ahead.directionKnown) {
        Text(stringResource(R.string.direction_unknown), style = MaterialTheme.typography.bodyLarge)
        return
    }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.lookahead), style = MaterialTheme.typography.bodyMedium)
        listOf(10, 20, 30).forEach { km ->
            FilterChip(
                selected = viewModel.lookaheadKm == km,
                onClick = { viewModel.lookaheadKm = km },
                label = { Text("$km km") },
            )
        }
    }

    SpeedProfile(ahead)

    LazyColumn(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (ahead.items.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.nothing_ahead, "%.0f".format(ahead.lookaheadKm)),
                    style = MaterialTheme.typography.bodyLarge,
                )
            }
        }
        items(ahead.items) { item ->
            when (item) {
                is GantryAhead -> GantryRow(item, gantryPlace(ahead, item, places))
                is SlowStretch -> StretchRow(item, stretchPlace(ahead, item, places))
            }
        }
    }
}

/** Gemeten snelheid hier, in de kleur van de doorstroming. */
@Composable
private fun MeasuredSpeed(speed: Double?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            speed?.let { "%.0f".format(it) } ?: "–",
            fontSize = 34.sp,
            fontWeight = FontWeight.Bold,
            color = speedColor(speed),
        )
        Text(stringResource(R.string.measured_kmh), style = MaterialTheme.typography.labelSmall)
    }
}

/** Gemiddelde gemeten snelheid per stuk weg vóór je, als gekleurde balk. */
@Composable
private fun SpeedProfile(ahead: RoadAhead) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(modifier = Modifier.fillMaxWidth().height(36.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            ahead.profile.forEach { bucket ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(speedColor(bucket.averageSpeedKmh), RoundedCornerShape(4.dp)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        bucket.averageSpeedKmh?.let { "%.0f".format(it) } ?: "",
                        color = Color.White,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                    )
                }
            }
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.here), style = MaterialTheme.typography.labelSmall)
            Text("%.0f km".format(ahead.lookaheadKm), style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
private fun DistanceColumn(distanceKm: Double) {
    Text(
        if (distanceKm <= 0.0) stringResource(R.string.here) else formatDistance(distanceKm),
        modifier = Modifier.width(76.dp),
        style = MaterialTheme.typography.titleLarge,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun GantryRow(gantry: GantryAhead, place: String?) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DistanceColumn(gantry.distanceKm)
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    gantry.lanes.forEach { LaneBoard(it) }
                }
                Text(
                    gantryLabel(gantry),
                    style = MaterialTheme.typography.bodyMedium,
                    color = if (gantry.hasClosure) JamRed else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                place?.let { PlaceLine(it) }
            }
        }
    }
}

/** Eén matrixbord, zoals je het boven de strook ziet hangen. */
@Composable
private fun LaneBoard(sign: LaneSign) {
    Box(
        modifier = Modifier
            .size(44.dp)
            .background(BoardBlack, RoundedCornerShape(4.dp)),
        contentAlignment = Alignment.Center,
    ) {
        when (sign.aspect) {
            SignalAspect.SPEED_LIMIT -> sign.speedLimitKmh?.let { SpeedSign(it, size = 38) }
            SignalAspect.RED_CROSS -> BoardText("✕", JamRed)
            SignalAspect.MERGE_LEFT -> BoardText("↙", Color.White)
            SignalAspect.MERGE_RIGHT -> BoardText("↘", Color.White)
            SignalAspect.CLOSED_AHEAD -> BoardText("!", SlowOrange)
            SignalAspect.LANE_OPEN -> BoardText("↓", FreeGreen)
            SignalAspect.END_OF_RESTRICTIONS -> BoardText("⊘", Color.White)
            SignalAspect.BLANK -> Unit
            SignalAspect.UNKNOWN -> BoardText("?", Color.White)
        }
    }
}

@Composable
private fun BoardText(text: String, color: Color) {
    Text(text, color = color, fontSize = 24.sp, fontWeight = FontWeight.Bold)
}

/** Rood omrand snelheidsbord. */
@Composable
private fun SpeedSign(speed: Int, size: Int) {
    Box(
        modifier = Modifier
            .size(size.dp)
            .background(Color.White, CircleShape)
            .border((size / 9).dp, JamRed, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        Text("$speed", color = Color.Black, fontWeight = FontWeight.Bold, fontSize = (size * 0.38).sp)
    }
}

@Composable
private fun gantryLabel(gantry: GantryAhead): String {
    val closed = gantry.lanes.filter { it.aspect == SignalAspect.RED_CROSS }.mapNotNull { it.lane }
    val parts = buildList {
        if (closed.isNotEmpty()) add(stringResource(R.string.lanes_closed, closed.joinToString(", ")))
        if (gantry.lanes.any { it.aspect == SignalAspect.MERGE_LEFT || it.aspect == SignalAspect.MERGE_RIGHT }) {
            add(stringResource(R.string.merge))
        }
        gantry.speedLimitKmh?.let { add("$it km/u") }
        if (gantry.gantryCount > 1) {
            add(stringResource(R.string.gantry_run, formatDistance(gantry.untilDistanceKm), gantry.gantryCount))
        }
    }
    return parts.joinToString(" · ").ifEmpty { stringResource(R.string.gantry_other) }
}

@Composable
private fun StretchRow(stretch: SlowStretch, place: String?) {
    val color = if (stretch.level == SpeedLevel.JAM) JamRed else SlowOrange
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
            DistanceColumn(stretch.distanceKm)
            Box(modifier = Modifier.width(6.dp).height(40.dp).background(color, RoundedCornerShape(3.dp)))
            Column(modifier = Modifier.padding(start = 10.dp)) {
                Text(
                    stringResource(
                        if (stretch.level == SpeedLevel.JAM) R.string.stretch_jam else R.string.stretch_slow,
                        "%.0f".format(stretch.averageSpeedKmh),
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    color = color,
                )
                Text(
                    stringResource(
                        R.string.stretch_detail,
                        formatDistance(stretch.lengthKm),
                        "%.0f".format(stretch.minSpeedKmh),
                    ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                place?.let { PlaceLine(it) }
            }
        }
    }
}

@Composable
private fun PlaceLine(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
}

/** "tussen afrit 5 Breukelen en afrit 6 Maarssen", of de helft als er maar één bekend is. */
private fun placesLabel(previous: RoadPlace?, next: RoadPlace?): String? = when {
    previous != null && next != null -> "tussen ${previous.label} en ${next.label}"
    previous != null -> "na ${previous.label}"
    next != null -> "vóór ${next.label}"
    else -> null
}

/** Bij welk punt een portaal (of het begin van een reeks portalen) hangt. */
private fun gantryPlace(ahead: RoadAhead, gantry: GantryAhead, places: PlaceIndex): String? {
    if (gantry.gantryCount > 1) {
        val (from, to) = places.between(
            ahead.position.road,
            ahead.kilometerAt(gantry.distanceKm),
            ahead.kilometerAt(gantry.untilDistanceKm),
            ahead.position.carriageway,
        )
        return placesLabel(from, to)
    }
    return places.nearest(ahead.position.road, ahead.kilometerAt(gantry.distanceKm), maxKm = 1.5)
        ?.let { "bij ${it.label}" }
}

/** Tussen welke punten een file of langzaam wegvak ligt. */
private fun stretchPlace(ahead: RoadAhead, stretch: SlowStretch, places: PlaceIndex): String? {
    val (from, to) = places.between(
        ahead.position.road,
        ahead.kilometerAt(stretch.distanceKm),
        ahead.kilometerAt(stretch.untilDistanceKm),
        ahead.position.carriageway,
    )
    return placesLabel(from, to)
}

@Composable
private fun directionLabel(carriageway: Carriageway): String = when (carriageway) {
    Carriageway.RIGHT -> stringResource(R.string.direction_right)
    Carriageway.LEFT -> stringResource(R.string.direction_left)
    Carriageway.UNKNOWN -> stringResource(R.string.direction_pending)
}

private fun formatDistance(km: Double): String =
    if (km < 1.0) "%.0f m".format(km * 1000) else "%.1f km".format(km)

// ---------------------------------------------------------------------------
// Overzicht: alle files en afsluitingen, optioneel per weg, plus instellingen.
// ---------------------------------------------------------------------------

@Composable
private fun ColumnScope.OverviewTab(viewModel: ClosuresViewModel, onToggleLocation: (Boolean) -> Unit) {
    OutlinedTextField(
        value = viewModel.roadFilter,
        onValueChange = {
            viewModel.roadFilter = it
            viewModel.applyFilter()
        },
        label = { Text(stringResource(R.string.road_filter_label)) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth(),
    )

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Switch(checked = viewModel.trackingRequested, onCheckedChange = onToggleLocation)
        Text(stringResource(R.string.use_location))
    }

    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.auto_refresh), style = MaterialTheme.typography.bodyMedium)
        listOf(
            0 to R.string.interval_off,
            60 to R.string.interval_1min,
            120 to R.string.interval_2min,
            300 to R.string.interval_5min,
        ).forEach { (seconds, label) ->
            FilterChip(
                selected = viewModel.refreshIntervalSeconds == seconds,
                onClick = { viewModel.refreshIntervalSeconds = seconds },
                label = { Text(stringResource(label)) },
            )
        }
    }

    when (val state = viewModel.uiState) {
        ClosuresUiState.Idle, ClosuresUiState.Loading -> Waiting(stringResource(R.string.loading))
        is ClosuresUiState.Error -> Text(state.message, color = MaterialTheme.colorScheme.error)
        is ClosuresUiState.Success -> ResultList(state, viewModel.places)
    }
}

@Composable
private fun ColumnScope.ResultList(state: ClosuresUiState.Success, places: PlaceIndex) {
    val locationSource = if (state.locationTableSize > 0) {
        "locaties via NDW-tabel (${state.locationTableSize})"
    } else {
        "locaties via heuristiek"
    }
    Text(
        "${state.jams.size} files · ${state.closures.size} afsluitingen · " +
            "${state.totalMeasurements} meetpunten · ${state.totalSignals} borden · $locationSource",
        style = MaterialTheme.typography.labelMedium,
    )
    LazyColumn(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.weight(1f),
    ) {
        item { SectionHeader(stringResource(R.string.jams_header)) }
        if (state.jams.isEmpty()) {
            item { Text(stringResource(R.string.no_jams)) }
        } else {
            items(state.jams, key = { "jam-${it.jam.road}-${it.jam.carriageway}-${it.jam.kmFrom}" }) { jam ->
                JamCard(jam, places)
            }
        }

        item { SectionHeader(stringResource(R.string.closures_header)) }
        if (state.closures.isEmpty()) {
            item { Text(stringResource(R.string.no_closures)) }
        } else {
            items(state.closures, key = { it.signal.unitId }) { closure ->
                ClosureCard(closure, places)
            }
        }
    }
}

@Composable
private fun SectionHeader(title: String) {
    Text(
        title,
        style = MaterialTheme.typography.titleLarge,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun JamCard(jamWithClosures: JamWithClosures, places: PlaceIndex) {
    val jam = jamWithClosures.jam
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val towards = places.describe(jam.road, (jam.kmFrom + jam.kmTo) / 2, jam.carriageway).towards
            Text(
                towards?.let { "${jam.road} → $it" } ?: jam.road,
                style = MaterialTheme.typography.titleMedium,
            )
            val (from, to) = places.between(jam.road, jam.kmFrom, jam.kmTo, jam.carriageway)
            placesLabel(from, to)?.let { PlaceLine(it) }
            Text(
                "km %.1f–%.1f".format(jam.kmFrom, jam.kmTo),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                "%.0f km/u gemiddeld, minimaal %.0f km/u, over %.1f km (%d meetpunten)"
                    .format(jam.averageSpeedKmh, jam.minSpeedKmh, jam.lengthKm, jam.measurementCount),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (jamWithClosures.closuresAhead.isEmpty()) {
                Text(
                    stringResource(R.string.no_closure_in_jam),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                Text(
                    stringResource(R.string.closure_ahead),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.error,
                )
                jamWithClosures.closuresAhead.forEach { closure ->
                    val near = closure.location.kilometer
                        ?.let { places.nearest(jam.road, it, maxKm = 1.5) }
                        ?.let { " (bij ${it.label})" }
                        .orEmpty()
                    Text(
                        "• km ${closure.location.kilometer ?: "?"}$near" +
                            (closure.location.lane?.let { "  strook $it" } ?: "") +
                            ": ${aspectLabel(closure)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (closure.isHardClosure) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ClosureCard(closure: ClosedLane, places: PlaceIndex) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp)) {
            val location = closure.location
            val road = location.road
            val km = location.kilometer
            val towards = if (road != null && km != null) {
                places.describe(road, km, location.carriageway).towards
            } else {
                null
            }
            val title = buildString {
                append(road ?: "Onbekende weg")
                towards?.let { append(" → $it") }
            }
            val near = if (road != null && km != null) places.nearest(road, km, maxKm = 1.5) else null
            val detail = buildString {
                km?.let { append("km %.1f".format(it)) }
                location.lane?.let { append("  strook $it") }
            }
            Text(title, style = MaterialTheme.typography.titleMedium)
            near?.let { PlaceLine("bij ${it.label}") }
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                aspectLabel(closure),
                color = if (closure.isHardClosure) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
            )
        }
    }
}

@Composable
private fun aspectLabel(closure: ClosedLane): String = when (closure.signal.aspect) {
    SignalAspect.RED_CROSS -> stringResource(R.string.red_cross)
    SignalAspect.MERGE_LEFT -> stringResource(R.string.merge_left)
    SignalAspect.MERGE_RIGHT -> stringResource(R.string.merge_right)
    SignalAspect.CLOSED_AHEAD -> stringResource(R.string.closed_ahead)
    else -> closure.signal.rawDescriptions.joinToString()
}

private val clockFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())

@Composable
private fun freshnessLabel(updatedAt: Long?, now: Long, bytes: Long): String {
    if (updatedAt == null) return stringResource(R.string.never_updated)
    val clock = clockFormatter.format(Instant.ofEpochMilli(updatedAt))
    val age = formatAge(updatedAt, now)
    return stringResource(R.string.updated_at, clock, age) + " · " + formatBytes(bytes)
}

@Composable
private fun formatAge(updatedAt: Long, now: Long): String {
    val seconds = ((now - updatedAt) / 1000).coerceAtLeast(0)
    return when {
        seconds < 60 -> stringResource(R.string.just_now)
        seconds < 3600 -> "${seconds / 60} min geleden"
        else -> "${seconds / 3600} uur geleden"
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes >= 1_000_000 -> "%.1f MB".format(bytes / 1_000_000.0)
    bytes >= 1_000 -> "%.0f kB".format(bytes / 1_000.0)
    else -> "$bytes B"
}
