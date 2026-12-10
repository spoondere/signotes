package app.signotes.platform

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.awt.Desktop
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.URI

actual object AuthBrowser {
    actual val available: Boolean = Desktop.isDesktopSupported()

    actual suspend fun authorize(url: (redirectUri: String) -> String): String? = withContext(Dispatchers.IO) {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        val redirect = "http://localhost:${server.address.port}"
        val result = CompletableDeferred<String?>()
        server.createContext("/") { ex ->
            val query = ex.requestURI.rawQuery ?: ""
            val ok = query.contains("code=")
            val html = """<!doctype html><meta charset="utf-8"><title>Signotes</title>
                <body style="font-family:monospace;padding:48px">
                <h2>${if (ok) "Signed in." else "Sign-in didn't finish."}</h2>
                <p>You can close this tab and go back to Signotes.</p></body>""".trimIndent().encodeToByteArray()
            ex.responseHeaders.add("Content-Type", "text/html; charset=utf-8")
            ex.sendResponseHeaders(200, html.size.toLong())
            ex.responseBody.use { it.write(html) }
            result.complete("$redirect/?$query")
        }
        server.start()
        try {
            Desktop.getDesktop().browse(URI(url(redirect)))
            withTimeoutOrNull(5 * 60_000L) { result.await() }
        } finally {
            server.stop(0)
        }
    }
}
