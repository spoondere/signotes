package app.signotes

/**
 * The one place the app's version and author are set. Every build reads it:
 * Android (versionName / versionCode), the desktop installers (packageVersion, vendor),
 * the iOS project (via iosApp/Configuration/Config.xcconfig, kept in step by hand) and Settings → About.
 *
 * Version: MAJOR.MINOR.PATCH. Raise it for every release you hand out.
 */
object AppInfo {
    const val NAME = "Signotes"
    const val VERSION = "1.0.0"
    const val AUTHOR = "saun_dere"
    const val COPYRIGHT = "© 2026 saun_dere"

    /** Licence of the app's own code (LICENSE and NOTICE at the repository root). */
    const val LICENSE = "Apache License 2.0"
}
