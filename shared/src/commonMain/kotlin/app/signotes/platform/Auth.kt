package app.signotes.platform

/**
 * Opens the Microsoft sign-in page in the system browser and waits for it to send the browser
 * back to the app. Android: the signotes://auth link. Desktop: a one-off local web server on
 * http://localhost:<port>. iOS: ASWebAuthenticationSession, with the iPad build.
 */
expect object AuthBrowser {
    val available: Boolean

    /**
     * [url] builds the sign-in URL for this platform's redirect address. Returns the full redirect
     * URL (with ?code=…), or null if the user closed the browser or it timed out.
     */
    suspend fun authorize(url: (redirectUri: String) -> String): String?
}
