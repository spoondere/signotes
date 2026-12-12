package app.signotes.update

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.signotes.data.Prefs
import app.signotes.data.Sha256
import app.signotes.platform.AppUpdater
import app.signotes.platform.Platform
import app.signotes.platform.UpdateMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where an update stands, for the landing footer, the update dialog and Settings. */
sealed class UpdateStatus {
    data object Idle : UpdateStatus()
    data object Checking : UpdateStatus()
    data object UpToDate : UpdateStatus()
    class Available(val release: Updates.Release) : UpdateStatus()
    class Downloading(val release: Updates.Release, val done: Long, val total: Long) : UpdateStatus()
    /** Android: waiting for the user to allow "Install unknown apps" for Signotes. */
    class NeedsPermission(val release: Updates.Release) : UpdateStatus()
    class Installing(val release: Updates.Release) : UpdateStatus()
    class Failed(val message: String, val release: Updates.Release? = null) : UpdateStatus()
}

/**
 * Checks for a newer release (by hand, or about a day apart when automatic checks are on), and
 * installs it: Android downloads the APK, checks it against its published SHA-256 and opens the
 * system installer; desktop opens the MSI download in the browser. Nothing installs without the
 * user confirming in the system's own prompt.
 */
class UpdateManager(
    private val scope: CoroutineScope,
    private val prefs: () -> Prefs,
    private val updatePrefs: ((Prefs) -> Prefs) -> Unit,
) {
    var status by mutableStateOf<UpdateStatus>(UpdateStatus.Idle)
        private set

    /** The newer release found by the last check, if any (kept while downloading or failing). */
    var latest by mutableStateOf<Updates.Release?>(null)
        private set

    /** The update dialog is open. */
    var showDialog by mutableStateOf(false)

    val supported: Boolean get() = AppUpdater.mode != UpdateMode.None

    private var job: Job? = null

    fun start() {
        if (!supported) return
        scope.launch {
            delay(10_000)
            while (true) {
                val p = prefs()
                if (p.updateCheck && Platform.nowMillis() - p.lastUpdateCheck > DAY) check(manual = false)
                delay(HOUR)
            }
        }
    }

    /** Looks for a newer release. A manual check also opens the dialog when one is found. */
    fun check(manual: Boolean = true) {
        if (!supported || job?.isActive == true) return
        job = scope.launch {
            if (manual) status = UpdateStatus.Checking
            try {
                val r = Updates.latest()
                updatePrefs { it.copy(lastUpdateCheck = Platform.nowMillis()) }
                if (Updates.isNewer(r.version) && (manual || r.version != prefs().skippedVersion)) {
                    latest = r
                    status = UpdateStatus.Available(r)
                    if (manual) showDialog = true
                } else {
                    latest = null
                    status = if (manual) UpdateStatus.UpToDate else UpdateStatus.Idle
                }
            } catch (e: Exception) {
                // Automatic checks fail quietly (offline is normal); manual ones say why.
                if (manual) status = UpdateStatus.Failed(e.message ?: "Couldn't reach GitHub.")
            }
        }
    }

    fun skip(r: Updates.Release) {
        updatePrefs { it.copy(skippedVersion = r.version) }
        latest = null
        status = UpdateStatus.Idle
        showDialog = false
    }

    fun later() { showDialog = false }

    /** Installs [r]: download and install on Android, open the download on desktop. */
    fun install(r: Updates.Release) {
        when (AppUpdater.mode) {
            UpdateMode.None -> Unit
            UpdateMode.Download -> {
                AppUpdater.openUrl(r.msi?.url ?: r.pageUrl)
                showDialog = false
            }
            UpdateMode.Install -> installApk(r)
        }
    }

    private fun installApk(r: Updates.Release) {
        val apk = r.apk ?: run { AppUpdater.openUrl(r.pageUrl); return }
        if (!AppUpdater.canInstall()) {
            status = UpdateStatus.NeedsPermission(r)
            AppUpdater.requestInstallPermission()
            return
        }
        if (job?.isActive == true) return
        job = scope.launch {
            try {
                status = UpdateStatus.Downloading(r, 0, apk.size)
                val expected = Updates.checksum(r.apkSha)
                var shown = 0L
                val bytes = Updates.download(apk) { done, total ->
                    if (done - shown > 256 * 1024 || done == total) {
                        shown = done
                        status = UpdateStatus.Downloading(r, done, total)
                    }
                }
                val actual = withContext(Dispatchers.Default) { Sha256.hex(bytes).lowercase() }
                if (expected != null && actual != expected) {
                    status = UpdateStatus.Failed("The download didn't match its checksum. Try again.", r)
                    return@launch
                }
                status = UpdateStatus.Installing(r)
                val err = AppUpdater.install(bytes, apk.name)
                status = if (err == null) UpdateStatus.Available(r) else UpdateStatus.Failed(err, r)
            } catch (e: Exception) {
                status = UpdateStatus.Failed(e.message ?: "Download failed.", r)
            }
        }
    }

    /** Back from the "Install unknown apps" setting: carry on if it was allowed. */
    fun onForeground() {
        val s = status
        if (s is UpdateStatus.NeedsPermission && AppUpdater.canInstall()) installApk(s.release)
    }

    /** One line for Settings. */
    fun statusLine(): String = when (val s = status) {
        UpdateStatus.Idle -> latest?.let { "Version ${it.version} is available." } ?: lastChecked()
        UpdateStatus.Checking -> "Checking…"
        UpdateStatus.UpToDate -> "You have the latest version."
        is UpdateStatus.Available -> "Version ${s.release.version} is available."
        is UpdateStatus.Downloading -> "Downloading ${s.release.version}… ${percent(s.done, s.total)}"
        is UpdateStatus.NeedsPermission -> "Allow Signotes to install apps, then come back."
        is UpdateStatus.Installing -> "Opening the installer…"
        is UpdateStatus.Failed -> s.message
    }

    private fun lastChecked(): String {
        val t = prefs().lastUpdateCheck
        if (t == 0L) return "Not checked yet."
        val mins = (Platform.nowMillis() - t) / 60_000
        return when {
            mins < 1 -> "Checked just now."
            mins < 60 -> "Checked $mins min ago."
            mins < 48 * 60 -> "Checked ${mins / 60} h ago."
            else -> "Checked ${mins / (24 * 60)} days ago."
        }
    }

    companion object {
        private const val HOUR = 60 * 60_000L
        private const val DAY = 24 * HOUR
        fun percent(done: Long, total: Long): String =
            if (total > 0) "${(done * 100 / total).coerceIn(0, 100)}%" else "${done / 1024} KB"
    }
}
