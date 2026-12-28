package nl.vrijbaan.driving

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.SystemClock
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonPrimitive
import nl.vrijbaan.DeviceLocationProvider
import nl.vrijbaan.MainActivity
import nl.vrijbaan.R
import nl.vrijbaan.Settings
import nl.vrijbaan.api.GantryAhead
import nl.vrijbaan.api.RoadAhead
import nl.vrijbaan.api.SectionControl
import nl.vrijbaan.api.SlowStretch
import nl.vrijbaan.api.delayText
import nl.vrijbaan.api.SpeedLevel
import nl.vrijbaan.api.Tracker
import nl.vrijbaan.api.VrijbaanApi

/**
 * Rijdt mee op de achtergrond: volgt de GPS, vraagt de server wat er vóór je ligt en waarschuwt bij
 * een file of afsluiting, ook als een navigatie-app in beeld is of het scherm uit staat. Android
 * staat dat alleen toe in een foreground service met een vaste melding; daarin staat ook een knop om
 * te stoppen.
 *
 * Een aanvraag kost ~1 kB. Hooguit één per [MIN_INTERVAL_MS] bij een nieuwe positie, en elke
 * [IDLE_INTERVAL_MS] als je stilstaat (in de file komen er geen nieuwe posities, maar wel nieuwe
 * gegevens). Na [OFF_ROAD_STOP_MS] zonder snelweg stopt de dienst zichzelf; bij het openen van de app
 * start hij weer.
 *
 * Is de autorit voorbij (zie [RideEndDetector]), dan stopt de dienst en sluit de app zich, net als met de
 * knop Afsluiten in de melding. Het volgen blijft aan staan, dus bij de volgende keer openen rijdt hij weer mee.
 */
class DrivingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var settings: Settings
    private lateinit var api: VrijbaanApi
    private lateinit var announcer: Announcer
    private val alerts = AheadAlerts()
    private val sectionTracker = SectionTracker()
    private val sectionWarning = SectionSpeedWarning()
    private val rideEnd = RideEndDetector()

    private var started = false
    private var fix: Fix? = null
    private var lastBearing: Double? = null
    private var tracker: Tracker? = null
    private var lastRequestAt = 0L
    private var offRoadSince: Long? = null
    private var request: Job? = null
    private var lastStatus: LocationStatus? = null
    private var simulating = false
    private var ending = false

    private var lastGpsAt: Long? = null
    private var recorder: RideRecorder? = null

    /** De opname van deze rit als de diagnosemodus aan staat; aan- of uitzetten werkt meteen. */
    private fun recorder(): RideRecorder? {
        if (!settings.diagnostics) {
            recorder?.close()
            recorder = null
            api.trace = null
            return null
        }
        recorder?.let { return it }
        val created = RideRecorder.start(
            this,
            mapOf(
                "server" to JsonPrimitive(settings.serverUrl),
                "lookahead_km" to JsonPrimitive(settings.lookaheadKm),
                "alerts" to JsonPrimitive(settings.alerts),
                "speech" to JsonPrimitive(settings.speech),
            ),
        )
        api.trace = { pathAndQuery, durationMs, body, error ->
            if (pathAndQuery.startsWith("/api/ahead")) {
                if (body != null) created.ahead(pathAndQuery, durationMs, body) else created.error(pathAndQuery, error ?: "?")
            }
        }
        recorder = created
        return created
    }

    private fun announce(alert: Alert) {
        announcer.announce(alert, speak = settings.speech)
        recorder()?.alert(alert.spoken, spoken = settings.speech)
    }

    /** @param atMs Moment van de meting, op de klok van [SystemClock.elapsedRealtime]. */
    private data class Fix(val latitude: Double, val longitude: Double, val bearing: Double?, val atMs: Long)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        api = VrijbaanApi(settings.serverUrl)
        announcer = Announcer(this, openAppIntent())
        Notifications.createChannels(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Afsluiten: dienst en app dicht. Het volgen blijft aan, zodat de app bij het volgende openen
            // weer meerijdt; helemaal uitzetten kan in Instellingen.
            DrivingSession.requestClose()
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_MARK) {
            if (!started) {
                stopSelf()
                return START_NOT_STICKY
            }
            // "Hier ging iets mis": in de opname (diagnosemodus) én als melding naar de server, met de
            // positie en wat de app toonde, zodat het na de rit na te lopen is.
            recorder()?.mark()
            scope.launch {
                val sent = runCatching { api.feedback(FeedbackContext.request(this@DrivingService, "", "mark")) }
                val message = if (sent.isSuccess) R.string.feedback_marked else R.string.feedback_mark_failed
                Toast.makeText(this@DrivingService, message, Toast.LENGTH_SHORT).show()
            }
            return START_STICKY
        }
        if (started) return START_STICKY
        val locations = DeviceLocationProvider(this)
        if (!locations.hasPermission()) {
            stopSelf()
            return START_NOT_STICKY
        }
        val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        val ok = runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, drivingNotification(getString(R.string.location_searching), null), type)
        }.isSuccess
        if (!ok) {
            // Bijvoorbeeld gestart terwijl de app niet in beeld was; dan mag een locatiedienst niet.
            stopSelf()
            return START_NOT_STICKY
        }
        started = true
        announcer.start()
        DrivingSession.update { it.copy(status = LocationStatus.Searching, error = null) }

        RideSimulator.select(SimulationRoute.byId(settings.simulationRoute))
        scope.launch {
            // Demo-modus aan of uit, of een andere route: de oude bron stopt en de rit begint opnieuw.
            RideSimulator.state.map { it.route }.distinctUntilChanged().collectLatest { route ->
                request?.cancel()
                fix = null
                lastBearing = null
                tracker = null
                lastGpsAt = null
                lastStatus = null
                sectionTracker.reset()
                rideEnd.reset()
                simulating = route != null
                DrivingSession.update { it.copy(status = LocationStatus.Searching, section = null, error = null) }
                val source = if (route == null) locations.locationUpdates() else simulatedLocations(route)
                source.collect { location -> onLocation(location) }
            }
        }
        scope.launch {
            while (isActive) {
                delay(5_000)
                if (fix != null && SystemClock.elapsedRealtime() - lastRequestAt >= IDLE_INTERVAL_MS) requestAhead()
                checkRideEnded()
            }
        }
        return START_STICKY
    }

    private fun onLocation(location: Location) {
        val atMs = location.elapsedRealtimeNanos / 1_000_000
        // Een netwerkpositie zit soms honderden meters naast de weg; dan plaatst de server je
        // buiten de trajectcontrole. Alleen gebruiken als er even geen GPS is.
        if (location.hasAccuracy() && location.accuracy > MAX_ACCURACY_M) {
            recorder()?.fix(location, used = false, skip = "accuracy")
            return
        }
        if (location.provider == LocationManager.GPS_PROVIDER) {
            lastGpsAt = atMs
        } else if (lastGpsAt?.let { atMs - it < GPS_PREFERRED_MS } == true) {
            recorder()?.fix(location, used = false, skip = "gps_preferred")
            return
        }
        recorder()?.fix(location, used = true)
        rideEnd.onSpeed((location.speed * 3.6).takeIf { location.hasSpeed() }, atMs)
        FeedbackContext.lastFix = FeedbackContext.Fix(
            location.latitude,
            location.longitude,
            location.accuracy.toDouble().takeIf { location.hasAccuracy() },
            location.bearing.toDouble().takeIf { location.hasBearing() },
            (location.speed * 3.6).takeIf { location.hasSpeed() },
        )
        // Een kompasrichting bij (bijna) stilstand is ruis; houd dan de laatste bruikbare vast.
        val bearing = if (location.hasBearing() && location.speed > 1f) location.bearing.toDouble() else null
        if (bearing != null) lastBearing = bearing
        fix = Fix(location.latitude, location.longitude, bearing ?: lastBearing, atMs)
        if (SystemClock.elapsedRealtime() - lastRequestAt >= MIN_INTERVAL_MS) requestAhead()
    }

    /**
     * Demo-modus: laadt de route bij de server (opnieuw na [ROUTE_RETRY_MS] zolang dat niet lukt; vlak na
     * een herstart laadt de server de meetpunten nog) en geeft dan elke seconde een positie langs de route,
     * alsof de GPS die meet. Bij pauze of terugspoelen alleen als de positie verandert.
     */
    private fun simulatedLocations(route: SimulationRoute): Flow<Location> = flow {
        while (true) {
            val points = runCatching { api.route(route.road, route.carriageway, route.fromKm, route.toKm).points }
            val loaded = points.getOrNull()
            if (loaded != null && loaded.size >= 2) {
                RideSimulator.loaded(route, loaded)
                break
            }
            RideSimulator.failed(
                route,
                points.exceptionOrNull()?.let { it.message ?: "Server niet bereikbaar" } ?: getString(R.string.simulation_loading),
            )
            delay(ROUTE_RETRY_MS)
        }
        var lastKm: Double? = null
        while (true) {
            val state = RideSimulator.state.value
            val here = state.fix
            if (here != null && here.km != lastKm) {
                lastKm = here.km
                emit(
                    Location(SIMULATION_PROVIDER).apply {
                        latitude = here.latitude
                        longitude = here.longitude
                        bearing = here.bearing.toFloat()
                        speed = if (state.playing) state.speedKmh / 3.6f else 0f
                        accuracy = 5f
                        time = System.currentTimeMillis()
                        elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                    },
                )
            }
            delay(1_000)
            RideSimulator.tick(1.0)
        }
    }

    private fun requestAhead() {
        val current = fix ?: return
        if (request?.isActive == true) return
        lastRequestAt = SystemClock.elapsedRealtime()
        request = scope.launch {
            val response = runCatching {
                api.ahead(current.latitude, current.longitude, current.bearing, settings.lookaheadKm, tracker)
            }
            response.onFailure { e ->
                DrivingSession.update { it.copy(error = e.message ?: "Server niet bereikbaar", bytes = api.bytesDownloaded) }
                return@launch
            }
            val result = response.getOrThrow()
            FeedbackContext.lastAheadJson = api.lastAheadBody
            tracker = result.tracker
            val ahead = result.roadAhead()
            val status = when {
                ahead != null -> LocationStatus.OnRoad(ahead)
                result.status == "awaiting_data" -> LocationStatus.AwaitingData
                else -> LocationStatus.OffRoad(result.sectionControls)
            }
            val sections = when (status) {
                is LocationStatus.OnRoad -> status.ahead.sectionControls
                is LocationStatus.OffRoad -> status.sections
                else -> emptyList()
            }
            // Met een oude positie loopt de tijd door maar de afstand niet: het gemiddelde zou zakken en
            // "mag nog" stijgen. Houd dan de laatste waarden vast.
            val fresh = SystemClock.elapsedRealtime() - current.atMs <= STALE_FIX_MS
            val progress = if (fresh) sectionTracker.update(sections) else sectionTracker.hold()
            if (settings.alerts) sectionWarning.check(progress)?.let { announce(it) }
            DrivingSession.update {
                it.copy(
                    status = status,
                    updatedAt = result.updatedAt?.let { s -> (s * 1000).toLong() },
                    error = null,
                    bytes = api.bytesDownloaded,
                    section = progress,
                )
            }
            onStatus(status)
        }
    }

    /**
     * Sluit de app als de autorit voorbij is. Niet in de demo-modus: daar staat de rit vaak op pauze, en je
     * zit niet echt in de auto.
     */
    private fun checkRideEnded() {
        if (ending || simulating || !settings.autoClose) return
        val ahead = (lastStatus as? LocationStatus.OnRoad)?.ahead
        val inJam = ahead?.items?.any { it is SlowStretch && (it.isHere || it.distanceKm < JAM_NEARBY_KM) } == true
        if (!rideEnd.isOver(SystemClock.elapsedRealtime(), onHighway = ahead != null, inJam = inJam)) return
        ending = true
        recorder()?.alert(getString(R.string.ride_ended), spoken = false)
        Toast.makeText(this, R.string.ride_ended, Toast.LENGTH_LONG).show()
        DrivingSession.requestClose()
        stopSelf()
    }

    private fun onStatus(status: LocationStatus) {
        lastStatus = status
        val now = SystemClock.elapsedRealtime()
        if (status is LocationStatus.OffRoad) {
            val since = offRoadSince ?: now.also { offRoadSince = it }
            if (settings.alerts) alerts.checkSections(status.sections)?.let { announce(it) }
            // Op een N-weg met trajectcontrole rij je wel, ook al is het geen snelweg.
            if (status.sections.isNotEmpty()) offRoadSince = now
            if (now - since >= OFF_ROAD_STOP_MS) {
                stopSelf()
                return
            }
        } else {
            offRoadSince = null
        }

        val ahead = (status as? LocationStatus.OnRoad)?.ahead
        if (ahead != null && settings.alerts) {
            alerts.check(ahead)?.let { announce(it) }
        }
        val (title, text) = summary(status, ahead)
        runCatching { NotificationManagerCompat.from(this).notify(NOTIFICATION_ID, drivingNotification(title, text)) }
    }

    /** Kop en regel voor de vaste melding: "A2 → 's-Hertogenbosch" en "File over 4,1 km · 31 km/u". */
    private fun summary(status: LocationStatus, ahead: RoadAhead?): Pair<String, String?> {
        if (ahead == null) {
            return when (status) {
                LocationStatus.AwaitingData -> getString(R.string.location_awaiting_data) to null
                is LocationStatus.OffRoad -> status.sections.firstOrNull()
                    ?.let { it.name to sectionText(it) }
                    ?: (getString(R.string.location_off_road_title) to null)
                else -> getString(R.string.location_searching) to null
            }
        }
        val road = ahead.position.road
        val title = ahead.place.towards?.let { "$road → $it" } ?: road
        if (!ahead.directionKnown) return title to getString(R.string.direction_pending)
        ahead.sectionControls.firstOrNull { it.isHere }?.let { return title to sectionText(it) }
        val first = ahead.items.firstOrNull { it is SlowStretch || (it is GantryAhead && it.hasClosure) }
        val text = when (first) {
            is SlowStretch -> {
                val what = if (first.level == SpeedLevel.JAM) "File" else "Langzaam"
                val where = if (first.isHere || first.distanceKm < 0.05) "hier, nog ${km(first.untilDistanceKm)}" else "over ${km(first.distanceKm)}"
                "$what $where · ${first.averageSpeedKmh.roundToInt()} km/u" +
                    (delayText(first.delayMinutes)?.let { " · $it" } ?: "") + (first.causeLabel?.let { " · $it" } ?: "")
            }
            is GantryAhead -> "Afsluiting over ${km(first.distanceKm)}" + (first.causeLabel?.let { " · $it" } ?: "")
            else -> getString(R.string.nothing_ahead, ahead.lookaheadKm.roundToInt().toString())
        }
        return title to text
    }

    private fun sectionText(section: SectionControl): String {
        val limit = section.maxSpeedKmh?.let { " · max $it" } ?: ""
        if (section.matrixSpeedsKmh.isNotEmpty()) {
            return "Trajectcontrole waarschijnlijk uit: borden ${section.matrixSpeedsKmh.joinToString("/")}"
        }
        val progress = DrivingSession.state.value.section
        if (progress != null && progress.positionLost) {
            val average = progress.averageKmh?.let { " · laatst gem. ${it.roundToInt()}" } ?: ""
            return "Trajectcontrole: GPS kwijt$average$limit"
        }
        return if (section.isHere && progress != null) {
            val average = progress.averageKmh?.let { "gem. ${it.roundToInt()}" } ?: "gem. –"
            val allowed = progress.allowedKmh?.let { " · mag ${it.roundToInt()}" } ?: ""
            "Trajectcontrole: $average$allowed$limit"
        } else if (section.isHere) {
            "Trajectcontrole, nog ${km(section.untilDistanceKm)}$limit"
        } else {
            "Trajectcontrole over ${km(section.distanceKm)}$limit"
        }
    }

    private fun km(value: Double) = String.format(java.util.Locale.forLanguageTag("nl-NL"), "%.1f km", value)

    private fun drivingNotification(title: String, text: String?): Notification {
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, DrivingService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val builder = NotificationCompat.Builder(this, Notifications.CHANNEL_DRIVING)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setContentIntent(openAppIntent())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .addAction(0, getString(R.string.stop_driving), stop)
        // "Hier ging iets mis": een melding naar de server, en in diagnosemodus een markering in de opname.
        val mark = PendingIntent.getService(
            this,
            2,
            Intent(this, DrivingService::class.java).setAction(ACTION_MARK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        builder.addAction(0, getString(R.string.diagnostics_mark), mark)
        return builder.build()
    }

    private fun openAppIntent(): PendingIntent = PendingIntent.getActivity(
        this,
        0,
        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    override fun onDestroy() {
        scope.cancel()
        announcer.stop()
        recorder?.close()
        recorder = null
        DrivingSession.stopped()
        super.onDestroy()
    }

    companion object {
        private const val ACTION_STOP = "nl.vrijbaan.STOP"
        private const val ACTION_MARK = "nl.vrijbaan.MARK"
        private const val NOTIFICATION_ID = 1
        private const val MIN_INTERVAL_MS = 3_000L
        private const val IDLE_INTERVAL_MS = 15_000L
        private const val OFF_ROAD_STOP_MS = 20 * 60_000L
        /** Onnauwkeuriger dan dit (meter, 68 %) kan de rijbaan of zelfs de weg niet bepalen. */
        private const val MAX_ACCURACY_M = 50f
        /** Zo lang na een GPS-positie tellen netwerkposities niet mee. */
        private const val GPS_PREFERRED_MS = 15_000L
        /** Een positie ouder dan dit telt niet meer voor de trajectcontrole. */
        private const val STALE_FIX_MS = 10_000L
        private const val ROUTE_RETRY_MS = 5_000L
        /** Een file die zo dichtbij begint, telt als "in de file": stilstaan is dan geen einde van de rit. */
        private const val JAM_NEARBY_KM = 0.5
        /** Provider van de posities in de demo-modus; zo staan ze ook herkenbaar in een ritopname. */
        private const val SIMULATION_PROVIDER = "simulatie"

        /** Start meerijden. Alleen aanroepen terwijl de app in beeld is en er locatietoestemming is. */
        fun start(context: Context) {
            ContextCompat.startForegroundService(context, Intent(context, DrivingService::class.java))
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, DrivingService::class.java))
        }

        /** "Hier ging iets mis" markeren, zoals de knop in de melding; doet niets als de dienst niet meerijdt. */
        fun mark(context: Context) {
            context.startService(Intent(context, DrivingService::class.java).setAction(ACTION_MARK))
        }
    }
}
