package app.signotes.platform

actual object FrontInk {
    actual val supported: Boolean = false
    actual val available: Boolean = false
    actual fun begin(clipLeft: Float, clipTop: Float, clipRight: Float, clipBottom: Float, argb: Int) {}
    actual fun segment(x0: Float, y0: Float, x1: Float, y1: Float, width: Float) {}
    actual fun end() {}
    actual fun cancel() {}
}
