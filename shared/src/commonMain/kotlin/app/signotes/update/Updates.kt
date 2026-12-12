package app.signotes.update

import app.signotes.AppInfo
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * In-app updates from GitHub Releases. Reads the latest release of [REPO] through GitHub's public
 * API (no account, no token), compares its tag with [AppInfo.VERSION], and fetches the APK or MSI
 * with its `.sha256` file. Only runs when the user checks, or once a day if automatic checks are on.
 */
object Updates {
    const val REPO = "spoondere/signotes"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases"

    @Serializable
    class Asset(
        val name: String,
        @SerialName("browser_download_url") val url: String,
        val size: Long = 0,
    )

    @Serializable
    private class GhRelease(
        @SerialName("tag_name") val tag: String,
        val name: String? = null,
        val body: String? = null,
        @SerialName("html_url") val htmlUrl: String = RELEASES_PAGE,
        val draft: Boolean = false,
        val prerelease: Boolean = false,
        @SerialName("published_at") val publishedAt: String? = null,
        val assets: List<Asset> = emptyList(),
    )

    /** A published version and its downloads. */
    class Release(
        val version: String,
        val notes: String,
        val pageUrl: String,
        val published: String,
        val apk: Asset?,
        val apkSha: Asset?,
        val msi: Asset?,
        val msiSha: Asset?,
    )

    private val http = HttpClient { expectSuccess = false }
    private val json = Json { ignoreUnknownKeys = true }

    /** The latest published release. Throws with a readable message if GitHub can't be reached. */
    suspend fun latest(): Release = withContext(Dispatchers.Default) {
        val text = http.prepareGet("https://api.github.com/repos/$REPO/releases/latest") {
            header("Accept", "application/vnd.github+json")
            header("User-Agent", "Signotes/${AppInfo.VERSION}")
        }.execute { r ->
            when {
                r.status.value == 404 -> throw IllegalStateException("No releases published yet.")
                r.status.value == 403 || r.status.value == 429 -> throw IllegalStateException("GitHub is limiting requests; try again in an hour.")
                !r.status.isSuccess() -> throw IllegalStateException("GitHub answered ${r.status.value}.")
                else -> r.bodyAsText()
            }
        }
        val g = json.decodeFromString(GhRelease.serializer(), text)
        fun pick(ext: String) = g.assets.firstOrNull { it.name.endsWith(ext, ignoreCase = true) && it.name.startsWith("Signotes", ignoreCase = true) }
            ?: g.assets.firstOrNull { it.name.endsWith(ext, ignoreCase = true) }
        val apk = pick(".apk")
        val msi = pick(".msi")
        Release(
            version = g.tag.removePrefix("v").removePrefix("V"),
            notes = plainNotes(g.body.orEmpty()),
            pageUrl = g.htmlUrl,
            published = g.publishedAt?.take(10).orEmpty(),
            apk = apk,
            apkSha = apk?.let { a -> g.assets.firstOrNull { it.name == a.name + ".sha256" } },
            msi = msi,
            msiSha = msi?.let { a -> g.assets.firstOrNull { it.name == a.name + ".sha256" } },
        )
    }

    /** True if [candidate] (e.g. "1.0.1") is a later version than [current]. */
    fun isNewer(candidate: String, current: String = AppInfo.VERSION): Boolean {
        fun parts(v: String) = v.split('.', '-', '+').take(3).map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
            .let { it + List(3 - it.size) { 0 } }
        val a = parts(candidate)
        val b = parts(current)
        for (i in 0 until 3) if (a[i] != b[i]) return a[i] > b[i]
        return false
    }

    /** Downloads an asset into memory, reporting (bytes so far, total or -1). */
    suspend fun download(asset: Asset, progress: (Long, Long) -> Unit): ByteArray = withContext(Dispatchers.Default) {
        http.prepareGet(asset.url) { header("User-Agent", "Signotes/${AppInfo.VERSION}") }.execute { r ->
            if (!r.status.isSuccess()) throw IllegalStateException("Download failed (${r.status.value}).")
            val total = r.contentLength() ?: asset.size.takeIf { it > 0 } ?: -1L
            val ch = r.bodyAsChannel()
            val out = ArrayList<ByteArray>()
            val buf = ByteArray(64 * 1024)
            var got = 0L
            while (!ch.isClosedForRead) {
                val n = ch.readAvailable(buf, 0, buf.size)
                if (n <= 0) continue
                out += buf.copyOf(n)
                got += n
                progress(got, total)
            }
            val all = ByteArray(got.toInt())
            var at = 0
            for (b in out) { b.copyInto(all, at); at += b.size }
            all
        }
    }

    /** The hex SHA-256 published next to an asset (`<hash>  <name>`), or null. */
    suspend fun checksum(asset: Asset?): String? = asset?.let { a ->
        try {
            download(a) { _, _ -> }.decodeToString().trim().split(Regex("\\s+")).firstOrNull()?.lowercase()?.takeIf { it.length == 64 }
        } catch (_: Exception) { null }
    }

    /** Release notes as plain lines (GitHub's Markdown without the markup). */
    private fun plainNotes(md: String): String = md.lines().joinToString("\n") { l ->
        l.replace("**", "").replace("__", "").replace(Regex("^#+\\s*"), "").replace(Regex("^[-*]\\s+"), "·  ")
    }.trim()
}
