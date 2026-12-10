package app.signotes.platform

// iOS sign-in (ASWebAuthenticationSession with signotes://auth) comes with the iPad build.
actual object AuthBrowser {
    actual val available: Boolean = false
    actual suspend fun authorize(url: (redirectUri: String) -> String): String? = null
}
