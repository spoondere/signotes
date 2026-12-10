package app.signotes.platform

import app.signotes.state.AppGraph
import app.signotes.ui.Keys

/** Hardware keyboard shortcuts on Android (tablet keyboard covers, Bluetooth keyboards). See Keys.kt. */
object HardwareKeys {
    fun handle(event: android.view.KeyEvent): Boolean =
        Keys.handle(AppGraph.state, androidx.compose.ui.input.key.KeyEvent(event))
}
