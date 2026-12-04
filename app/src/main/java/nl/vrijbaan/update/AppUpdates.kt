package nl.vrijbaan.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.UserManager
import android.provider.Settings
import androidx.core.content.IntentCompat
import androidx.core.content.pm.PackageInfoCompat
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Wat de CI naast de APK in de pre-release app-laatste zet. */
@Serializable
data class RemoteVersion(val versionCode: Long, val sha: String = "")

private val json = Json { ignoreUnknownKeys = true }

fun parseRemoteVersion(text: String): RemoteVersion = json.decodeFromString(text)

enum class UpdateStep { CHECKING, DOWNLOADING, INSTALLING }

data class UpdateState(
    /** Buildnummer van de geïnstalleerde app (het CI-runnummer). */
    val installed: Long = 0,
    /** Buildnummer van een nieuwere APK op GitHub; null als er geen nieuwere is of het nog onbekend is. */
    val available: Long? = null,
    val step: UpdateStep? = null,
    /** Hoe ver de download is, 0..1; null als de grootte onbekend is. */
    val progress: Float? = null,
    val error: String? = null,
    /** Android wil eerst toestemming om apps uit deze bron te installeren; het instellingenscherm staat open. */
    val needsPermission: Boolean = false,
    /**
     * Installeren uit onbekende bronnen is door de beheerder van het toestel uitgezet (zoals op een
     * werktelefoon); bijwerken kan dan alleen via USB.
     */
    val blocked: Boolean = false,
    val checkedAt: Long? = null,
)

/**
 * Zelf bijwerken vanuit de pre-release app-laatste op GitHub. De CI zet daar bij elke push naar main de APK
 * en versie.json neer; de APK is getekend met de vaste sleutel, dus Android accepteert hem als update.
 * De eerste keer vraagt Android om toestemming voor installeren uit deze bron en om een bevestiging; is
 * de app eenmaal zelf de installateur, dan gaan volgende updates zonder bevestiging (Android 12+).
 */
object AppUpdates {
    private const val BASE = "https://github.com/gerritjandebruin/vrijbaan/releases/download/app-laatste"
    private const val VERSION_URL = "$BASE/versie.json"
    private const val APK_URL = "$BASE/vrijbaan.apk"
    private const val CHECK_INTERVAL_MS = 6 * 3_600_000L

    private val mutableState = MutableStateFlow(UpdateState())
    val state: StateFlow<UpdateState> = mutableState.asStateFlow()

    /** Controleert hooguit eens per zes uur, zonder foutmelding: voor het openen van de app. */
    suspend fun checkIfDue(context: Context) {
        val checkedAt = state.value.checkedAt
        if (checkedAt == null || System.currentTimeMillis() - checkedAt >= CHECK_INTERVAL_MS) {
            check(context, quiet = true)
        }
    }

    suspend fun check(context: Context, quiet: Boolean = false) {
        if (state.value.step != null) return
        val installed = installedVersion(context)
        mutableState.update {
            it.copy(installed = installed, blocked = installBlocked(context), step = UpdateStep.CHECKING, error = null)
        }
        try {
            val remote = withContext(Dispatchers.IO) { parseRemoteVersion(download(VERSION_URL).toString(Charsets.UTF_8)) }
            mutableState.update {
                it.copy(
                    available = remote.versionCode.takeIf { code -> code > installed },
                    step = null,
                    checkedAt = System.currentTimeMillis(),
                )
            }
        } catch (e: Exception) {
            mutableState.update { it.copy(step = null, error = if (quiet) null else e.message ?: e.javaClass.simpleName) }
        }
    }

    /**
     * Downloadt de APK rechtstreeks in een installatiesessie en geeft hem aan Android. Zonder toestemming om
     * apps te installeren opent eerst het instellingenscherm daarvoor; daarna tik je opnieuw op Bijwerken.
     */
    suspend fun install(context: Context) {
        if (state.value.step != null) return
        if (installBlocked(context)) {
            mutableState.update { it.copy(blocked = true) }
            return
        }
        val packageManager = context.packageManager
        if (!packageManager.canRequestPackageInstalls()) {
            val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
            context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            mutableState.update { it.copy(needsPermission = true, error = null) }
            return
        }
        mutableState.update { it.copy(step = UpdateStep.DOWNLOADING, progress = 0f, error = null, needsPermission = false) }
        val installer = packageManager.packageInstaller
        var sessionId = -1
        try {
            withContext(Dispatchers.IO) {
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                    setAppPackageName(context.packageName)
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                    }
                }
                sessionId = installer.createSession(params)
                installer.openSession(sessionId).use { session ->
                    val connection = open(APK_URL)
                    try {
                        val total = connection.contentLengthLong
                        session.openWrite("vrijbaan.apk", 0, total).use { out ->
                            connection.inputStream.use { input ->
                                val buffer = ByteArray(64 * 1024)
                                var done = 0L
                                while (true) {
                                    val read = input.read(buffer)
                                    if (read < 0) break
                                    out.write(buffer, 0, read)
                                    done += read
                                    if (total > 0) mutableState.update { it.copy(progress = done.toFloat() / total) }
                                }
                            }
                            session.fsync(out)
                        }
                    } finally {
                        connection.disconnect()
                    }
                    mutableState.update { it.copy(step = UpdateStep.INSTALLING, progress = null) }
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                    val callback = PendingIntent.getBroadcast(
                        context,
                        sessionId,
                        Intent(context, InstallResultReceiver::class.java),
                        flags,
                    )
                    session.commit(callback.intentSender)
                }
            }
        } catch (e: Exception) {
            if (sessionId >= 0) runCatching { installer.abandonSession(sessionId) }
            mutableState.update { it.copy(step = null, progress = null, error = e.message ?: e.javaClass.simpleName) }
        }
    }

    /** Uitkomst van de installatie; bij succes start Android de nieuwe versie en komt dit niet meer in beeld. */
    internal fun finished(error: String?) {
        mutableState.update { it.copy(step = null, progress = null, error = error) }
    }

    private fun installBlocked(context: Context): Boolean {
        val users = context.getSystemService(UserManager::class.java) ?: return false
        return users.hasUserRestriction(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                users.hasUserRestriction(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY))
    }

    private fun installedVersion(context: Context): Long =
        PackageInfoCompat.getLongVersionCode(context.packageManager.getPackageInfo(context.packageName, 0))

    private fun open(url: String): HttpURLConnection {
        // GitHub stuurt release-downloads door naar zijn CDN; HttpURLConnection volgt https → https zelf.
        val connection = URL(url).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 30_000
        connection.useCaches = false
        val code = connection.responseCode
        if (code != HttpURLConnection.HTTP_OK) {
            connection.disconnect()
            throw IOException("GitHub gaf HTTP $code")
        }
        return connection
    }

    private fun download(url: String): ByteArray {
        val connection = open(url)
        try {
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }
}

/** Ontvangt de status van de installatiesessie en toont zo nodig de bevestiging van Android. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                if (confirm != null) {
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } else {
                    AppUpdates.finished("Android vroeg om bevestiging, maar gaf geen scherm")
                }
            }
            PackageInstaller.STATUS_SUCCESS -> AppUpdates.finished(null)
            PackageInstaller.STATUS_FAILURE_ABORTED -> AppUpdates.finished(null)
            else -> AppUpdates.finished(
                intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "Installeren mislukt (status $status)",
            )
        }
    }
}
