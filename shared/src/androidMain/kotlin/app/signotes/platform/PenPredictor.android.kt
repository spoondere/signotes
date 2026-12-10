package app.signotes.platform

import android.view.MotionEvent
import android.view.View
import androidx.compose.ui.geometry.Offset
import androidx.input.motionprediction.MotionEventPredictor

actual object PenPredictor {
    private var predictor: MotionEventPredictor? = null

    @Volatile
    private var point: Offset? = null

    actual fun predicted(): Offset? = if (enabled) point else null

    actual val supported: Boolean = true

    @Volatile
    private var enabled = true

    actual fun setEnabled(on: Boolean) { enabled = on; if (!on) point = null }

    /** MainActivity attaches its window once. */
    fun attach(view: View) {
        predictor = MotionEventPredictor.newInstance(view)
    }

    /** MainActivity feeds every touch event here before the UI sees it. */
    fun record(e: MotionEvent) {
        val p = predictor
        if (!enabled || p == null || e.getToolType(0) != MotionEvent.TOOL_TYPE_STYLUS) { point = null; return }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                p.record(e)
                val next = p.predict()
                point = next?.let { Offset(it.x, it.y) }
                next?.recycle()
            }
            else -> point = null
        }
    }
}
