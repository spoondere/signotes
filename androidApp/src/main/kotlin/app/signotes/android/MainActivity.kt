package app.signotes.android

import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import androidx.fragment.app.FragmentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import androidx.core.view.WindowCompat
import app.signotes.App
import app.signotes.platform.AndroidPlatform
import app.signotes.platform.AuthBrowser
import app.signotes.platform.FrontInk
import app.signotes.platform.PenLayer
import app.signotes.platform.PenPredictor
import app.signotes.state.AppGraph

/** FragmentActivity (a ComponentActivity) so the system fingerprint prompt can attach to it. */
class MainActivity : FragmentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        AndroidPlatform.init(this)
        intent?.data?.let { AuthBrowser.onRedirect(it.toString()) }
        setContent {
            App(
                backHandler = { enabled, onBack -> BackHandler(enabled = enabled, onBack = onBack) },
            )
            // Status and navigation bar icons follow Settings → Appearance (dark icons on light, and back).
            val dark = AppGraph.state.prefs.darkMode
            SideEffect {
                val bars = WindowCompat.getInsetsController(window, window.decorView)
                bars.isAppearanceLightStatusBars = !dark
                bars.isAppearanceLightNavigationBars = !dark
            }
        }
        PenPredictor.attach(window.decorView)
        // Low-latency ink overlay (Android 10+).
        FrontInk.install(this)
        // Boox: the e-ink pen layer (does nothing on other devices).
        window.decorView.post { PenLayer.attach(this) }
        BackgroundSync.schedule(this)
    }

    /** Microsoft sign-in returns here through signotes://auth. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.data?.let { AuthBrowser.onRedirect(it.toString()) }
    }

    override fun onPause() {
        super.onPause()
        PenLayer.pause()
        // Write any unsaved ink when the app leaves the screen.
        AppGraph.state.flushAllAsync()
    }

    /** Hardware keyboards (tablet keyboard covers, Bluetooth) get the same shortcuts as desktop. */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        if (app.signotes.platform.HardwareKeys.handle(event)) return true
        return super.dispatchKeyEvent(event)
    }

    /** Every touch passes the pen predictor first (it never consumes anything). */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        PenPredictor.record(ev)
        PenLayer.onTouch(ev)
        FrontInk.onTouch(window.decorView, ev)
        return super.dispatchTouchEvent(ev)
    }

    override fun onStop() {
        super.onStop()
        AppGraph.state.onBackground()
        if (AppGraph.state.syncReady) { BackgroundSync.soon(this); BackgroundSync.allLater(this) }
    }

    override fun onStart() {
        super.onStart()
        // Private pages lock again if the app was away for a while.
        AppGraph.state.onForeground()
        BackgroundSync.cancelAll(this)
        AuthBrowser.onReturn()
    }

    override fun onResume() {
        super.onResume()
        PenLayer.resume()
    }

    override fun onDestroy() {
        PenLayer.detach()
        FrontInk.detach()
        super.onDestroy()
    }
}
