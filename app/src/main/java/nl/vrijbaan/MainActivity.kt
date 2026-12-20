package nl.vrijbaan

import android.Manifest
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ExitToApp
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.LocationOn
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import nl.vrijbaan.driving.DrivingService
import nl.vrijbaan.driving.DrivingSession
import nl.vrijbaan.driving.RideRecorder
import nl.vrijbaan.driving.RideSimulator
import nl.vrijbaan.ui.DrivingScreen
import nl.vrijbaan.ui.FeedbackDialog
import nl.vrijbaan.ui.OverviewScreen
import nl.vrijbaan.ui.Recordings
import nl.vrijbaan.ui.SettingsScreen
import nl.vrijbaan.ui.StatusDot
import nl.vrijbaan.ui.VrijbaanTheme
import nl.vrijbaan.update.AppUpdates

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Na de rit, of met Afsluiten in de melding of de kopbalk: weg uit beeld én uit de recente apps.
        lifecycleScope.launch {
            DrivingSession.closeRequested.collect { finishAndRemoveTask() }
        }
        setContent {
            VrijbaanTheme {
                VrijbaanApp()
            }
        }
    }
}

/** De drie schermen onderin. */
enum class Destination(val label: Int, val icon: ImageVector) {
    DRIVING(R.string.tab_driving, Icons.Filled.LocationOn),
    OVERVIEW(R.string.tab_overview, Icons.Filled.List),
    SETTINGS(R.string.tab_settings, Icons.Filled.Settings),
}

@Composable
fun VrijbaanApp(viewModel: ClosuresViewModel = viewModel()) {
    val context = LocalContext.current
    val locationProvider = remember(context) { DeviceLocationProvider(context) }
    var tab by rememberSaveable { mutableIntStateOf(Destination.DRIVING.ordinal) }
    val destination = Destination.entries[tab]
    val driving by DrivingSession.state.collectAsStateWithLifecycle()
    val update by AppUpdates.state.collectAsStateWithLifecycle()
    val simulation by RideSimulator.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { granted ->
        val location = granted[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            granted[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        viewModel.setTracking(location)
    }
    val requestPermissions = {
        // Meldingen zijn nodig voor de waarschuwingen en de vaste melding van de achtergronddienst.
        val wanted = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(wanted.toTypedArray())
    }
    val setTracking = { wanted: Boolean ->
        if (wanted && !locationProvider.hasPermission()) requestPermissions() else viewModel.setTracking(wanted)
    }

    // Openen en wegrijden: locatie staat standaard aan, dus vraag bij de eerste start meteen om
    // toestemming in plaats van te wachten op een knop.
    LaunchedEffect(Unit) {
        if (viewModel.trackingRequested && !locationProvider.hasPermission()) requestPermissions()
    }

    // Bij elk openen: het volgen kan in Instellingen zijn uitgezet, en een dienst die zichzelf stopte
    // (lang geen snelweg, rit voorbij, Afsluiten) start weer. Een locatiedienst mag alleen starten terwijl de
    // app in beeld is, dus hier en niet vanuit de achtergrond.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(viewModel.trackingRequested) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            viewModel.syncTracking()
            if (viewModel.trackingRequested && locationProvider.hasPermission()) {
                DrivingService.start(context)
            } else if (!viewModel.trackingRequested) {
                DrivingService.stop(context)
            }
        }
    }

    // Tijdens het rijden moet het scherm aan blijven, zoals bij een navigatie-app.
    val view = LocalView.current
    val keepOn = viewModel.trackingRequested && destination == Destination.DRIVING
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

    // Het overzicht ververst elke minuut zolang de app in beeld is; een aanvraag is een paar kB.
    LaunchedEffect(Unit) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                val updatedAt = viewModel.lastUpdatedAt
                val age = updatedAt?.let { System.currentTimeMillis() - it }
                if (age == null || age >= 60_000L) viewModel.refresh(silent = updatedAt != null)
                delay(60_000L)
            }
        }
    }

    // Bij het openen kijken of er een nieuwere app op GitHub staat; hooguit eens per zes uur.
    LaunchedEffect(Unit) {
        lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            AppUpdates.checkIfDue(context)
        }
    }

    var feedbackOpen by rememberSaveable { mutableStateOf(false) }
    if (feedbackOpen) {
        FeedbackDialog(onDismiss = { feedbackOpen = false }, onSend = viewModel::sendFeedback)
    }

    val onDrivingTab = destination == Destination.DRIVING
    AppScaffold(
        destination = destination,
        onDestinationChange = { tab = it.ordinal },
        updatedAt = if (onDrivingTab) driving.updatedAt ?: viewModel.lastUpdatedAt else viewModel.lastUpdatedAt,
        now = now,
        refreshing = viewModel.isRefreshing,
        refreshError = if (onDrivingTab) driving.error else viewModel.lastRefreshError,
        onRefresh = { viewModel.refresh(silent = viewModel.lastUpdatedAt != null) },
        updateAvailable = update.available != null,
        onFeedback = { feedbackOpen = true },
        onClose = {
            DrivingService.stop(context)
            DrivingSession.requestClose()
        },
    ) { modifier ->
        when (destination) {
            Destination.DRIVING -> DrivingScreen(
                trackingRequested = viewModel.trackingRequested,
                status = driving.status,
                lookaheadKm = viewModel.lookaheadKm,
                onLookaheadChange = { viewModel.lookaheadKm = it },
                onEnableLocation = { setTracking(true) },
                modifier = modifier,
                sectionProgress = driving.section,
                simulation = simulation,
                onSimulationToggle = RideSimulator::togglePlaying,
                onSimulationSeek = RideSimulator::seek,
            )
            Destination.OVERVIEW -> OverviewScreen(
                state = viewModel.uiState,
                roadFilter = viewModel.roadFilter,
                onRoadFilterChange = {
                    viewModel.roadFilter = it
                    viewModel.applyFilter()
                },
                modifier = modifier,
            )
            Destination.SETTINGS -> SettingsScreen(
                trackingRequested = viewModel.trackingRequested,
                onTrackingChange = setTracking,
                alerts = viewModel.alerts,
                onAlertsChange = { viewModel.alerts = it },
                speech = viewModel.speech,
                onSpeechChange = { viewModel.speech = it },
                serverUrl = viewModel.serverUrl,
                onServerUrlChange = { viewModel.serverUrl = it },
                bytesThisSession = driving.bytes + viewModel.bytesThisSession,
                update = update,
                onCheckUpdate = { scope.launch { AppUpdates.check(context) } },
                onInstallUpdate = { scope.launch { AppUpdates.install(context) } },
                modifier = modifier,
                diagnostics = viewModel.diagnostics,
                onDiagnosticsChange = { viewModel.diagnostics = it },
                // Opnieuw bij elk openen van het tabblad en na elke wijziging van de modus.
                recordings = remember(viewModel.diagnostics, driving.bytes / 50_000) {
                    RideRecorder.recordings(context).let { files ->
                        Recordings(files.size, files.firstOrNull()?.name?.removeSuffix(".jsonl"), files.firstOrNull()?.length() ?: 0)
                    }
                },
                simulationRoute = viewModel.simulationRoute,
                onSimulationRouteChange = { viewModel.simulationRoute = it },
                onShareLatest = { RideRecorder.recordings(context).firstOrNull()?.let { RideRecorder.share(context, it) } },
                autoClose = viewModel.autoClose,
                onAutoCloseChange = { viewModel.autoClose = it },
            )
        }
    }
}

/**
 * Schil rond de schermen: kopbalk met hoe vers de gegevens zijn en een
 * verversknop, eventueel een foutbalk, en de navigatie onderin.
 * Los van de ViewModel, zodat hij in schermafbeeldingstests te renderen is.
 */
@Composable
fun AppScaffold(
    destination: Destination,
    onDestinationChange: (Destination) -> Unit,
    updatedAt: Long?,
    now: Long,
    refreshing: Boolean,
    refreshError: String?,
    onRefresh: () -> Unit,
    updateAvailable: Boolean = false,
    onFeedback: (() -> Unit)? = null,
    onClose: (() -> Unit)? = null,
    content: @Composable (Modifier) -> Unit,
) {
    Scaffold(
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            Column(modifier = Modifier.statusBarsPadding()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Black,
                        modifier = Modifier.weight(1f),
                    )
                    FreshnessPill(updatedAt, now)
                    if (onFeedback != null) {
                        IconButton(onClick = onFeedback) {
                            Icon(Icons.Filled.Edit, contentDescription = stringResource(R.string.feedback))
                        }
                    }
                    IconButton(onClick = onRefresh, enabled = !refreshing) {
                        if (refreshing) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Filled.Refresh, contentDescription = stringResource(R.string.refresh))
                        }
                    }
                    if (onClose != null) {
                        IconButton(onClick = onClose) {
                            Icon(Icons.AutoMirrored.Filled.ExitToApp, contentDescription = stringResource(R.string.close_app))
                        }
                    }
                }
                refreshError?.let { ErrorBanner(it) }
            }
        },
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) {
                Destination.entries.forEach { item ->
                    NavigationBarItem(
                        selected = item == destination,
                        onClick = { onDestinationChange(item) },
                        icon = {
                            // Een stip op Instellingen als daar een nieuwere app klaarstaat.
                            if (updateAvailable && item == Destination.SETTINGS) {
                                BadgedBox(badge = { Badge() }) { Icon(item.icon, contentDescription = null) }
                            } else {
                                Icon(item.icon, contentDescription = null)
                            }
                        },
                        label = { Text(stringResource(item.label)) },
                        colors = NavigationBarItemDefaults.colors(
                            indicatorColor = MaterialTheme.colorScheme.primaryContainer,
                            selectedIconColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                    )
                }
            }
        },
    ) { padding ->
        content(Modifier.fillMaxSize().padding(padding))
    }
}

/** "● 14:32 · 1 min": groen als vers, oranje als het oud wordt, grijs als er nog niets is. */
@Composable
private fun FreshnessPill(updatedAt: Long?, now: Long) {
    val traffic = VrijbaanTheme.traffic
    val ageSeconds = updatedAt?.let { ((now - it) / 1000).coerceAtLeast(0) }
    val color = when {
        ageSeconds == null -> traffic.noData
        ageSeconds < 180 -> traffic.free
        ageSeconds < 600 -> traffic.slow
        else -> traffic.jam
    }
    val text = if (updatedAt == null || ageSeconds == null) {
        stringResource(R.string.never_updated)
    } else {
        val clock = clockFormatter.format(Instant.ofEpochMilli(updatedAt))
        val age = when {
            ageSeconds < 60 -> stringResource(R.string.just_now)
            ageSeconds < 3600 -> "${ageSeconds / 60} min"
            else -> "${ageSeconds / 3600} uur"
        }
        "$clock · $age"
    }
    Surface(shape = RoundedCornerShape(50), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            StatusDot(color)
            Spacer(Modifier.width(8.dp))
            Text(text, style = MaterialTheme.typography.labelLarge)
        }
    }
}

@Composable
private fun ErrorBanner(message: String) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.onErrorContainer, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Text(
                stringResource(R.string.refresh_failed, message),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                maxLines = 2,
            )
        }
    }
}

private val clockFormatter: DateTimeFormatter =
    DateTimeFormatter.ofPattern("HH:mm").withZone(ZoneId.systemDefault())
