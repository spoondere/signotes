package app.signotes.platform

/** What this platform can do with an update. */
enum class UpdateMode {
    /** Android: download the APK here and hand it to the system installer. */
    Install,
    /** Desktop: open the installer download in the browser. */
    Download,
    /** No updates from here (iOS: the App Store). */
    None,
}

/** Installs or opens app updates (see [app.signotes.update.Updates]). */
expect object AppUpdater {
    val mode: UpdateMode

    /** Android 8+: whether "Install unknown apps" is allowed for Signotes. */
    fun canInstall(): Boolean

    /** Opens the system setting that allows Signotes to install its updates. */
    fun requestInstallPermission()

    /** Writes the APK and opens the system installer (the user confirms there). Null, or an error message. */
    fun install(apk: ByteArray, fileName: String): String?

    /** Opens a web page or download in the browser. */
    fun openUrl(url: String)
}
