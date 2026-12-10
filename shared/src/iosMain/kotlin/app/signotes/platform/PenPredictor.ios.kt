package app.signotes.platform

import androidx.compose.ui.geometry.Offset

actual object PenPredictor {
    actual fun predicted(): Offset? = null
    actual val supported: Boolean = false
    actual fun setEnabled(on: Boolean) {}
}
