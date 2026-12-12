package app.signotes.platform

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import java.io.File

/**
 * Android: the APK goes to the app's own files (`updates/`), shared with the system installer
 * through a FileProvider (`<package>.updates`, declared in androidApp's manifest). Android asks the
 * user to confirm every update; it installs over the current app because every release is signed
 * with the same key.
 */
actual object AppUpdater {
    actual val mode: UpdateMode = UpdateMode.Install

    private val ctx get() = AndroidPlatform.context

    actual fun canInstall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ctx.packageManager.canRequestPackageInstalls()

    actual fun requestInstallPermission() {
        val i = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try { ctx.startActivity(i) } catch (_: Exception) {
            ctx.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    actual fun install(apk: ByteArray, fileName: String): String? = try {
        val dir = File(ctx.filesDir, "updates").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() } // only the newest download is kept
        val file = File(dir, fileName)
        file.writeBytes(apk)
        val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.updates", file)
        val i = Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, "application/vnd.android.package-archive")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        (AndroidPlatform.activity ?: ctx).startActivity(i)
        null
    } catch (e: Exception) {
        "Couldn't open the installer: ${e.message ?: e.javaClass.simpleName}"
    }

    actual fun openUrl(url: String) {
        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
