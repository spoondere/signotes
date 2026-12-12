package app.signotes.platform

/** iOS: updates come from the App Store. */
actual object AppUpdater {
    actual val mode: UpdateMode = UpdateMode.None
    actual fun canInstall(): Boolean = false
    actual fun requestInstallPermission() {}
    actual fun install(apk: ByteArray, fileName: String): String? = "Not available on iOS."
    actual fun openUrl(url: String) {}
}
