package app.signotes.platform

import androidx.compose.ui.geometry.Offset

/**
 * Where the pen is about to be, a few milliseconds ahead, in window pixels. Drawing a short tail
 * to it makes ink feel attached to the nib. Android: androidx.input motion prediction (it uses the
 * system's predictor where there is one). Elsewhere: none yet.
 */
expect object PenPredictor {
    fun predicted(): Offset?

    /** Whether this platform predicts pen positions (Settings shows the toggle only then). */
    val supported: Boolean

    /** Settings → Pen prediction. */
    fun setEnabled(on: Boolean)
}
