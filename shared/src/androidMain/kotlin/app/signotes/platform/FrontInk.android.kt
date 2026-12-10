package app.signotes.platform

import android.app.Activity
import android.graphics.Canvas
import android.graphics.PixelFormat
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.RectF
import android.os.Build
import android.view.Choreographer
import android.view.MotionEvent
import android.view.SurfaceView
import android.view.View
import android.widget.FrameLayout
import androidx.annotation.RequiresApi
import androidx.graphics.lowlatency.CanvasFrontBufferedRenderer

actual object FrontInk {
    private class Seg(
        val x0: Float, val y0: Float, val x1: Float, val y1: Float,
        val width: Float, val color: Int, val clear: Boolean, val clip: RectF,
    )

    actual val supported: Boolean = Build.VERSION.SDK_INT >= 29

    private var renderer: Any? = null // CanvasFrontBufferedRenderer<Seg>, kept untyped for API < 29
    private var view: SurfaceView? = null
    private var offX = 0f
    private var offY = 0f

    actual val available: Boolean get() = supported && renderer != null

    private var color = 0
    private var clip = RectF()
    private var fresh = false
    private var generation = 0

    /**
     * Called by MainActivity after setContent: lays a transparent SurfaceView over the whole
     * window, above the Compose content. It isn't clickable, so touches pass through to the app.
     */
    fun install(activity: Activity) {
        if (Build.VERSION.SDK_INT < 29) return
        val content = activity.findViewById<FrameLayout>(android.R.id.content) ?: return
        val surface = SurfaceView(activity).apply {
            setZOrderOnTop(true)
            holder.setFormat(PixelFormat.TRANSLUCENT)
            isClickable = false
            isFocusable = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        content.addView(surface, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        attach(surface)
    }

    /**
     * Called for every touch before the app sees it. A stylus going down asks Android to deliver
     * its moves as they happen instead of once per frame, which the overlay can then use at once.
     */
    fun onTouch(decor: View, ev: MotionEvent) {
        if (renderer == null || ev.actionMasked != MotionEvent.ACTION_DOWN) return
        val t = ev.getToolType(0)
        if (t == MotionEvent.TOOL_TYPE_STYLUS || t == MotionEvent.TOOL_TYPE_ERASER) decor.requestUnbufferedDispatch(ev)
    }

    /** Called by MainActivity with a transparent SurfaceView laid over the whole window. */
    fun attach(surface: SurfaceView) {
        if (Build.VERSION.SDK_INT < 29) return
        detach()
        view = surface
        renderer = Api29.create(surface)
        // Where the overlay sits in the window (normally 0, 0 with edge-to-edge).
        surface.post {
            val loc = IntArray(2)
            surface.getLocationInWindow(loc)
            offX = loc[0].toFloat()
            offY = loc[1].toFloat()
        }
    }

    fun detach() {
        if (Build.VERSION.SDK_INT >= 29) renderer?.let { Api29.release(it) }
        renderer = null
        view = null
    }

    actual fun begin(clipLeft: Float, clipTop: Float, clipRight: Float, clipBottom: Float, argb: Int) {
        generation++
        color = argb
        clip = RectF(clipLeft - offX, clipTop - offY, clipRight - offX, clipBottom - offY)
        fresh = true
    }

    actual fun segment(x0: Float, y0: Float, x1: Float, y1: Float, width: Float) {
        val r = renderer ?: return
        val s = Seg(x0 - offX, y0 - offY, x1 - offX, y1 - offY, width, color, fresh, clip)
        fresh = false
        if (Build.VERSION.SDK_INT >= 29) Api29.front(r, s)
    }

    actual fun end() {
        val r = renderer ?: return
        val g = generation
        // Two frames: one for the canvas to draw the saved stroke, one for it to reach the screen.
        val chor = Choreographer.getInstance()
        chor.postFrameCallback {
            chor.postFrameCallback {
                if (generation == g && renderer === r && Build.VERSION.SDK_INT >= 29) Api29.hide(r)
            }
        }
    }

    actual fun cancel() {
        generation++
        if (Build.VERSION.SDK_INT >= 29) renderer?.let { Api29.hide(it) }
    }

    @RequiresApi(29)
    private object Api29 {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }

        fun create(surface: SurfaceView): Any {
            val r = CanvasFrontBufferedRenderer(surface, object : CanvasFrontBufferedRenderer.Callback<Seg> {
                override fun onDrawFrontBufferedLayer(canvas: Canvas, bufferWidth: Int, bufferHeight: Int, param: Seg) {
                    // The front buffer keeps what was drawn before; a new stroke starts from clear.
                    if (param.clear) canvas.drawColor(0, PorterDuff.Mode.CLEAR)
                    canvas.save()
                    canvas.clipRect(param.clip)
                    paint.color = param.color
                    paint.strokeWidth = param.width
                    canvas.drawLine(param.x0, param.y0, param.x1, param.y1, paint)
                    canvas.restore()
                }

                override fun onDrawMultiBufferedLayer(canvas: Canvas, bufferWidth: Int, bufferHeight: Int, params: Collection<Seg>) {
                    // The canvas underneath draws saved ink, so this layer stays empty.
                    canvas.drawColor(0, PorterDuff.Mode.CLEAR)
                }
            })
            r.renderMultiBufferedLayer(emptyList())
            return r
        }

        @Suppress("UNCHECKED_CAST")
        fun front(r: Any, s: Seg) = (r as CanvasFrontBufferedRenderer<Seg>).renderFrontBufferedLayer(s)

        @Suppress("UNCHECKED_CAST")
        fun hide(r: Any) = (r as CanvasFrontBufferedRenderer<Seg>).cancel()

        @Suppress("UNCHECKED_CAST")
        fun release(r: Any) = (r as CanvasFrontBufferedRenderer<Seg>).release(true)
    }
}
