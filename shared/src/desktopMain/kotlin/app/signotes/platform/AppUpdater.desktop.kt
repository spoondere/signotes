package app.signotes.platform

import java.awt.Desktop
import java.net.URI

/** Desktop: the new installer opens in the browser; running it upgrades the installed app. */
actual object AppUpdater {
    actual val mode: UpdateMode = UpdateMode.Download
    actual fun canInstall(): Boolean = true
    actual fun requestInstallPermission() {}
    actual fun install(apk: ByteArray, fileName: String): String? = "Not used on desktop."
    actual fun openUrl(url: String) {
        try { Desktop.getDesktop().browse(URI(url)) } catch (_: Exception) { }
    }
}
