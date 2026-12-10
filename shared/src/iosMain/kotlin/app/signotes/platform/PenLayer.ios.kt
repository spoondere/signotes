package app.signotes.platform

/** No hardware pen layer on this platform. */
actual object PenLayer {
    actual val supported: Boolean = false
    actual val active: Boolean = false
    actual fun configure(spec: PenLayerSpec?) {}
    actual var onStroke: ((List<PenSample>) -> Unit)? = null
    actual val lastDeliveryAt: Long = 0L
    actual fun missed() {}
    actual val status: String = ""
}
