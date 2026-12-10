package app.signotes.platform

import android.graphics.Rect
import android.graphics.RectF
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import com.onyx.android.sdk.data.note.TouchPoint
import com.onyx.android.sdk.pen.RawInputCallback
import com.onyx.android.sdk.pen.TouchHelper
import com.onyx.android.sdk.pen.data.TouchPointList

/**
 * The Onyx pen SDK behind [PenLayer]. Written from the public SDK (onyxsdk-pen 1.4.12) and the
 * unofficial Onyx inking docs; no code from other apps.
 *
 * Order matters to the SDK: limit rect → openRawDrawing → render on → raw drawing on. The area
 * is in screen pixels; the host is the window's decor view, so window and view coordinates match
 * and only the window's own offset on screen is added.
 */
internal class BooxPen(
    /** The view the SDK attaches to: the window itself, or a transparent overlay surface. */
    private val host: View,
    /** The window's root view: page coordinates are window pixels, so screen offsets come from it. */
    private val window: View,
) {
    private val main = Handler(Looper.getMainLooper())
    private var spec: PenLayerSpec? = null
    private var opened = false

    /** A stroke was drawn since the last finger touch: the panel may be held in its fast (A2) mode. */
    @Volatile private var fastMode = false

    var armed = false
        private set

    /** Boox pens report 4,096 pressure levels; raw pressure becomes 0–1. */
    private val maxPressure = 4096f

    // Points of the stroke in progress, from the move stream. Some firmware sends only the list at
    // the end, some only begin / move / end: the stroke is delivered from whichever arrives, once.
    private val moving = ArrayList<TouchPoint>()
    @Volatile private var strokeNo = 0
    @Volatile private var deliveredNo = -1

    private val callback = object : RawInputCallback() {
        override fun onBeginRawDrawing(b: Boolean, p: TouchPoint?) {
            synchronized(moving) { moving.clear(); p?.let { moving += it } }
            strokeNo++
            PenLayer.note("pen down")
        }
        override fun onRawDrawingTouchPointMoveReceived(p: TouchPoint?) {
            p ?: return
            synchronized(moving) { moving += p }
        }
        override fun onEndRawDrawing(b: Boolean, p: TouchPoint?) {
            val no = strokeNo
            val pts = synchronized(moving) { p?.let { moving += it }; ArrayList(moving) }
            // Give the full list a moment to arrive (it carries pressure and tilt); else use these.
            main.postDelayed({ if (deliveredNo != no) deliver(no, pts, "move stream") }, 120)
        }
        override fun onRawDrawingTouchPointListReceived(list: TouchPointList?) {
            val pts = list?.points ?: return
            deliver(strokeNo, ArrayList(pts), "point list")
        }
        // The eraser end stays with the app's own eraser (it still gets the pointer events).
        override fun onBeginRawErasing(b: Boolean, p: TouchPoint?) {}
        override fun onEndRawErasing(b: Boolean, p: TouchPoint?) {}
        override fun onRawErasingTouchPointMoveReceived(p: TouchPoint?) {}
        override fun onRawErasingTouchPointListReceived(list: TouchPointList?) {}
        override fun onPenUpRefresh(rect: RectF?) {
            // The SDK has cleared its preview: redraw, so the saved stroke shows in its place.
            main.post { window.invalidate() }
        }
    }

    private val helper: TouchHelper = TouchHelper.create(host, callback)

    private fun deliver(no: Int, pts: List<TouchPoint>, from: String) {
        if (deliveredNo == no || pts.isEmpty()) return
        deliveredNo = no
        fastMode = true
        val samples = convert(pts)
        val first = samples.first()
        PenLayer.note("stroke from $from: ${samples.size} points, first at ${first.x.toInt()},${first.y.toInt()}")
        main.post { PenLayer.deliver(samples) }
    }

    private fun convert(pts: List<TouchPoint>): List<PenSample> {
        val loc = IntArray(2)
        window.getLocationOnScreen(loc)
        val t0 = pts.firstOrNull()?.timestamp ?: 0L
        return pts.map { p ->
            PenSample(p.x - loc[0], p.y - loc[1], (p.pressure / maxPressure).coerceIn(0.05f, 1f), (p.timestamp - t0).toInt())
        }
    }

    fun configure(s: PenLayerSpec?) {
        if (s == spec && (s == null) != armed) return
        if (s == null) {
            off()
            spec = null
            return
        }
        val loc = IntArray(2)
        window.getLocationOnScreen(loc)
        fun screen(r: WinRect) = Rect(r.left + loc[0], r.top + loc[1], r.right + loc[0], r.bottom + loc[1])
        val old = spec
        val areaChanged = old == null || old.area != s.area || old.exclude != s.exclude
        if (opened && areaChanged) {
            helper.setRawDrawingEnabled(false)
            helper.closeRawDrawing()
            opened = false
        }
        helper.setStrokeWidth(s.widthPx)
        helper.setStrokeColor(s.argb)
        if (!opened) {
            helper.setLimitRect(mutableListOf(screen(s.area)), s.exclude.map(::screen).toMutableList())
            helper.openRawDrawing()
            opened = true
        }
        helper.setStrokeStyle(styleOf(s.style))
        helper.setStrokeWidth(s.widthPx)
        helper.setStrokeColor(s.argb)
        helper.setRawDrawingRenderEnabled(true)
        helper.setPenUpRefreshEnabled(true)
        helper.setRawDrawingEnabled(true)
        armed = true
        spec = s
        PenLayer.note("armed: area ${screen(s.area).toShortString()}, ${s.exclude.size} excluded, width ${s.widthPx.toInt()} px, ${s.style}")
    }

    private fun off() {
        if (!opened) { armed = false; return }
        helper.setRawDrawingEnabled(false)
        helper.closeRawDrawing()
        opened = false
        armed = false
        PenLayer.note("off")
    }

    /** After a stroke, the first finger touch cycles the renderer so the panel leaves fast mode. */
    fun onFinger() {
        if (!armed || !fastMode) return
        fastMode = false
        helper.setRawDrawingRenderEnabled(false)
        helper.setRawDrawingRenderEnabled(true)
    }

    fun close() {
        try { off() } catch (t: Throwable) { Log.w(PenLayer.TAG, "close", t) }
    }

    private fun styleOf(s: PenStyle): Int = when (s) {
        PenStyle.PenPressure -> TouchHelper.STROKE_STYLE_FOUNTAIN
        PenStyle.Pen -> TouchHelper.STROKE_STYLE_PENCIL
        PenStyle.Pencil -> TouchHelper.STROKE_STYLE_CHARCOAL
        PenStyle.Marker -> TouchHelper.STROKE_STYLE_MARKER
    }
}
