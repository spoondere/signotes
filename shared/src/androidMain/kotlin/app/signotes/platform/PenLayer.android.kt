package app.signotes.platform

import android.app.Activity
import android.os.Build
import android.util.Log
import android.view.MotionEvent

/**
 * Android: the Boox hardware pen layer when this is an Onyx device and the SDK starts; otherwise
 * nothing (ink works as before). Every Onyx class is touched only inside [BooxPen], which is
 * created only on a Boox, so other devices never load the SDK.
 */
actual object PenLayer {
    actual val supported: Boolean =
        Build.MANUFACTURER.equals("ONYX", ignoreCase = true) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P

    private var pen: BooxPen? = null
    private var failed = false

    /** The last spec asked for, re-applied after the app comes back to the screen. */
    private var wanted: PenLayerSpec? = null
    private var paused = false

    actual val active: Boolean get() = pen?.armed == true

    actual var onStroke: ((List<PenSample>) -> Unit)? = null

    private var activity: java.lang.ref.WeakReference<Activity>? = null

    /**
     * Which view the SDK attaches to. Some Boox firmware only reads the pen for a SurfaceView, so
     * if the window itself gets no pen events, the layer tries again on a transparent overlay
     * surface before giving up.
     */
    private enum class Host { Window, Surface }
    private var host = Host.Window
    private var overlay: android.view.SurfaceView? = null

    /** MainActivity, once its window exists. Any failure leaves the layer off for this run. */
    fun attach(activity: Activity) {
        this.activity = java.lang.ref.WeakReference(activity)
        start()
    }

    private fun start() {
        val act = activity?.get() ?: return
        if (!supported || failed || pen != null) return
        val decor = act.window.decorView
        pen = try {
            val view: android.view.View = when (host) {
                Host.Window -> decor
                Host.Surface -> overlay ?: android.view.SurfaceView(act).also { sv ->
                    sv.setZOrderOnTop(true)
                    sv.holder.setFormat(android.graphics.PixelFormat.TRANSPARENT)
                    sv.isClickable = false
                    sv.isFocusable = false
                    act.addContentView(sv, android.view.ViewGroup.LayoutParams(android.view.ViewGroup.LayoutParams.MATCH_PARENT, android.view.ViewGroup.LayoutParams.MATCH_PARENT))
                    overlay = sv
                }
            }
            BooxPen(view, decor).also { note("SDK started (host: ${host.name.lowercase()})") }
        } catch (t: Throwable) {
            failed = true
            Log.w(TAG, "Boox pen SDK didn't start; using the ordinary ink path", t)
            note("SDK didn't start: ${t.javaClass.simpleName}: ${t.message}")
            null
        }
        // The canvas may have asked before the SDK was ready.
        if (!paused && pen != null) {
            val w = wanted
            // A new surface needs a layout pass before it can be armed.
            if (host == Host.Surface) decor.postDelayed({ if (!paused) apply(wanted) }, 300) else apply(w)
        }
    }

    fun detach() {
        try { pen?.close() } catch (_: Throwable) { }
        pen = null
        overlay?.let { sv -> (sv.parent as? android.view.ViewGroup)?.removeView(sv) }
        overlay = null
    }

    actual fun configure(spec: PenLayerSpec?) {
        wanted = spec
        if (paused) return
        apply(spec)
    }

    private fun apply(spec: PenLayerSpec?) {
        val p = pen ?: return
        try {
            p.configure(spec)
        } catch (t: Throwable) {
            Log.w(TAG, "Boox pen configure failed; switching it off", t)
            note("switched off after an error: ${t.javaClass.simpleName}: ${t.message}")
            failed = true
            detach()
        }
    }

    /** The app left the screen: release the pen. */
    fun pause() { paused = true; apply(null) }

    /** Back on screen: arm again with the last spec. */
    fun resume() { paused = false; apply(wanted) }

    /** Every touch (MainActivity): a finger after a stroke releases the e-ink fast mode, so gestures work. */
    fun onTouch(ev: MotionEvent) {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && ev.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) {
            try { pen?.onFinger() } catch (_: Throwable) { }
        }
    }

    /** Called by [BooxPen] on its reader thread's behalf, already on the main thread. */
    internal fun deliver(points: List<PenSample>) {
        if (points.isEmpty()) return
        deliveredAt = android.os.SystemClock.uptimeMillis()
        delivered++
        misses = 0
        onStroke?.invoke(points)
    }

    private var deliveredAt = 0L
    actual val lastDeliveryAt: Long get() = deliveredAt
    private var delivered = 0
    private var misses = 0

    actual fun missed() {
        misses++
        note("a pen stroke arrived only as ordinary input ($misses in a row)")
        if (misses >= 2 && pen != null) {
            if (host == Host.Window) {
                note("no pen events on the window: trying an overlay surface")
                detach()
                misses = 0
                host = Host.Surface
                start()
            } else {
                note("switched off for this session: the Boox SDK isn't delivering strokes")
                failed = true
                detach()
            }
        }
    }

    private val log = ArrayDeque<String>()
    actual val status: String get() = synchronized(log) {
        val head = when {
            !supported -> "Not a Boox device."
            pen == null && failed -> "Off for this session."
            pen == null -> "Starting…"
            active -> "Armed (host: ${host.name.lowercase()}). Strokes received: $delivered."
            else -> "Ready (arms in Draw mode with pen, pencil or marker). Strokes received: $delivered."
        }
        (listOf(head) + log.toList().takeLast(6)).joinToString("\n")
    }

    /** A line for Settings → Boox pen → status, and logcat (tag SignotesBooxPen). */
    internal fun note(line: String) {
        Log.i(TAG, line)
        synchronized(log) { log.addLast(line); while (log.size > 12) log.removeFirst() }
    }

    internal const val TAG = "SignotesBooxPen"
}
