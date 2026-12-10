package app.signotes.platform

/**
 * Low-latency ink: while the pen moves, the newest bit of the stroke is drawn straight into a
 * front-buffered overlay, so it appears on the next display refresh instead of waiting for the
 * app's next frame. The ordinary canvas still draws the stroke; when the stroke is saved and the
 * canvas has drawn it, the overlay is hidden again.
 *
 * Android 10+: androidx.graphics CanvasFrontBufferedRenderer over a transparent SurfaceView.
 * Elsewhere: not available (the canvas alone draws ink).
 *
 * Coordinates are window pixels.
 */
expect object FrontInk {
    /** The device supports it (shown as a setting). */
    val supported: Boolean

    /** Supported and the overlay is attached and ready. */
    val available: Boolean

    /** Starts a stroke: clears what the overlay last showed, and clips drawing to the canvas area. */
    fun begin(clipLeft: Float, clipTop: Float, clipRight: Float, clipBottom: Float, argb: Int)

    /** Draws one piece of the stroke, [width] pixels wide with round ends. */
    fun segment(x0: Float, y0: Float, x1: Float, y1: Float, width: Float)

    /** The stroke is saved: hide the overlay once the canvas has had time to draw it. */
    fun end()

    /** The stroke was dropped (a pinch, a palm): hide the overlay now. */
    fun cancel()
}
