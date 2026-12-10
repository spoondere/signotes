package app.signotes.platform

import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.browser.customtabs.CustomTabsClient
import androidx.browser.customtabs.CustomTabsIntent
import kotlinx.coroutines.CompletableDeferred

/**
 * Microsoft sign-in on Android. Opens a Custom Tab, in Chrome when it's installed, otherwise in the
 * default browser's Custom Tab, otherwise a plain browser window. Some browsers with strict privacy
 * modes drop the sign-in request on the hop from login.microsoftonline.com to login.live.com
 * ("must include a 'client_id'"), so Chrome is preferred.
 */
actual object AuthBrowser {
    private const val REDIRECT = "signotes://auth"
    private val PREFERRED = listOf("com.android.chrome", "com.chrome.beta", "com.microsoft.emmx")
    private var pending: CompletableDeferred<String?>? = null

    actual val available: Boolean = true

    actual suspend fun authorize(url: (redirectUri: String) -> String): String? {
        val activity = AndroidPlatform.activity ?: return null
        pending?.complete(null)
        val d = CompletableDeferred<String?>()
        pending = d
        val uri = Uri.parse(url(REDIRECT))
        val pm = activity.packageManager
        val installed = PREFERRED.firstOrNull { pkg ->
            try { pm.getPackageInfo(pkg, 0); true } catch (_: PackageManager.NameNotFoundException) { false }
        }
        val pkg = installed ?: CustomTabsClient.getPackageName(activity, null)
        try {
            if (pkg != null) {
                val tab = CustomTabsIntent.Builder().setShowTitle(true).build()
                tab.intent.setPackage(pkg)
                tab.launchUrl(activity, uri)
            } else {
                activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        } catch (_: Exception) {
            activity.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return d.await()
    }

    /** Called by MainActivity when signotes://auth?… opens the app. */
    fun onRedirect(uri: String) {
        if (!uri.startsWith(REDIRECT)) return
        pending?.complete(uri)
        pending = null
    }

    /**
     * Called when the app comes back to the front. If no redirect has arrived shortly after,
     * the browser was closed without signing in. The short wait covers devices that deliver
     * the redirect intent just after the activity restarts.
     */
    fun onReturn() {
        val waiting = pending ?: return
        Handler(Looper.getMainLooper()).postDelayed({
            if (pending === waiting) {
                waiting.complete(null)
                pending = null
            }
        }, 1500)
    }
}
