package app.signotes.sync

import app.signotes.data.Sha256
import app.signotes.platform.AuthBrowser
import app.signotes.platform.Crypto
import app.signotes.platform.Platform
import io.ktor.client.HttpClient
import io.ktor.client.request.forms.submitForm
import io.ktor.client.request.header
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsBytes
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.parameters
import kotlinx.coroutines.delay
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** The app's registration with Microsoft (Microsoft Entra ID → App registrations). */
object SyncConfig {
    /**
     * Application (client) ID of the Signotes app registration.
     * Paste it here; sync stays off while this is empty.
     */
    const val CLIENT_ID = "75529b79-22f2-41ba-9ef2-66e57a9d1747"

    /** "common" lets both personal and work or school Microsoft accounts sign in. */
    const val AUTHORITY = "https://login.microsoftonline.com/common/oauth2/v2.0"
    const val SCOPES = "offline_access Files.ReadWrite User.Read"
    const val GRAPH = "https://graph.microsoft.com/v1.0"

    /** Folder at the top of the user's OneDrive. */
    const val ROOT_FOLDER = "Signotes"

    val configured: Boolean get() = CLIENT_ID.isNotBlank()
}

class SignInRequired(msg: String = "Sign in to OneDrive again.") : Exception(msg)
class GraphError(val status: Int, msg: String) : Exception(msg)

/** One item from Graph (file or folder). */
class DriveItem(val id: String, val name: String, val parentId: String?, val folder: Boolean, val deleted: Boolean, val tag: String?, val size: Long)

class DeltaPage(val items: List<DriveItem>, val next: String?, val deltaLink: String?)

private val json = Json { ignoreUnknownKeys = true }

private fun b64url(b: ByteArray): String {
    val a = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
    val sb = StringBuilder()
    var i = 0
    while (i < b.size) {
        val n = ((b[i].toInt() and 255) shl 16) or ((if (i + 1 < b.size) b[i + 1].toInt() and 255 else 0) shl 8) or (if (i + 2 < b.size) b[i + 2].toInt() and 255 else 0)
        sb.append(a[(n ushr 18) and 63]); sb.append(a[(n ushr 12) and 63])
        if (i + 1 < b.size) sb.append(a[(n ushr 6) and 63])
        if (i + 2 < b.size) sb.append(a[n and 63])
        i += 3
    }
    return sb.toString()
}

private fun enc(s: String): String = buildString {
    for (b in s.encodeToByteArray()) {
        val c = b.toInt() and 255
        if (c in 'a'.code..'z'.code || c in 'A'.code..'Z'.code || c in '0'.code..'9'.code || c == '-'.code || c == '_'.code || c == '.'.code || c == '~'.code) append(c.toChar())
        else { append('%'); append("0123456789ABCDEF"[c shr 4]); append("0123456789ABCDEF"[c and 15]) }
    }
}

/** Query parameter of a URL, decoded. */
private fun queryParam(url: String, name: String): String? {
    val q = url.substringAfter('?', "").substringBefore('#')
    for (part in q.split('&')) {
        val k = part.substringBefore('=')
        if (k == name) return decodeUrl(part.substringAfter('=', ""))
    }
    return null
}

private fun decodeUrl(s: String): String {
    val out = ArrayList<Byte>()
    var i = 0
    while (i < s.length) {
        val c = s[i]
        when {
            c == '%' && i + 2 < s.length -> { out += s.substring(i + 1, i + 3).toInt(16).toByte(); i += 3 }
            c == '+' -> { out += ' '.code.toByte(); i++ }
            else -> { c.toString().encodeToByteArray().forEach { out += it }; i++ }
        }
    }
    return out.toByteArray().decodeToString()
}

/**
 * Microsoft sign-in (OAuth 2.0 authorization code with PKCE, no client secret) and the OneDrive
 * calls sync needs, through Microsoft Graph.
 */
class OneDrive(private val store: SyncStore) {
    private val http = HttpClient { expectSuccess = false }
    private var accessToken: String? = null
    private var expiresAt = 0L

    // ------------------------------------------------------------------ sign-in

    /** Opens the browser for sign-in, then stores the account. */
    suspend fun signIn(): SyncAccount {
        val verifier = b64url(Crypto.random(32))
        val challenge = b64url(Sha256.digest(verifier.encodeToByteArray()))
        val state = b64url(Crypto.random(12))
        var redirectUsed = ""
        val back = AuthBrowser.authorize { redirect ->
            redirectUsed = redirect
            "${SyncConfig.AUTHORITY}/authorize?client_id=${enc(SyncConfig.CLIENT_ID)}&response_type=code" +
                "&redirect_uri=${enc(redirect)}&response_mode=query&scope=${enc(SyncConfig.SCOPES)}" +
                "&code_challenge=$challenge&code_challenge_method=S256&state=$state&prompt=select_account"
        } ?: throw SignInRequired("Sign-in was cancelled.")
        queryParam(back, "error")?.let { e ->
            throw SignInRequired(queryParam(back, "error_description") ?: e)
        }
        if (queryParam(back, "state") != state) throw SignInRequired("Sign-in reply didn't match. Try again.")
        val code = queryParam(back, "code") ?: throw SignInRequired("Sign-in didn't return a code.")
        val tok = tokenRequest(
            "authorization_code",
            "code" to code, "redirect_uri" to redirectUsed, "code_verifier" to verifier,
        )
        val me = getJson("${SyncConfig.GRAPH}/me")
        val account = SyncAccount(
            refreshToken = tok,
            name = me["displayName"]?.jsonPrimitive?.contentOrNull ?: "",
            email = (me["mail"]?.jsonPrimitive?.contentOrNull ?: me["userPrincipalName"]?.jsonPrimitive?.contentOrNull) ?: "",
        )
        store.saveAccount(account)
        return account
    }

    fun signOut() {
        accessToken = null
        expiresAt = 0
        store.clear()
    }

    /** Exchanges a code or refresh token. Returns the new refresh token and keeps the access token. */
    private suspend fun tokenRequest(grant: String, vararg extra: Pair<String, String>): String {
        val resp = http.submitForm(
            url = "${SyncConfig.AUTHORITY}/token",
            formParameters = parameters {
                append("client_id", SyncConfig.CLIENT_ID)
                append("grant_type", grant)
                append("scope", SyncConfig.SCOPES)
                extra.forEach { (k, v) -> append(k, v) }
            },
        )
        val body = json.parseToJsonElement(resp.bodyAsText()).jsonObject
        if (resp.status.value != 200) {
            val desc = body["error_description"]?.jsonPrimitive?.contentOrNull?.lineSequence()?.firstOrNull()
            if (grant == "refresh_token") throw SignInRequired()
            throw SignInRequired(desc ?: "Sign-in failed (${resp.status.value}).")
        }
        accessToken = body["access_token"]?.jsonPrimitive?.contentOrNull
        val secs = body["expires_in"]?.jsonPrimitive?.longOrNull ?: 3600
        expiresAt = Platform.nowMillis() + (secs - 120) * 1000
        return body["refresh_token"]?.jsonPrimitive?.contentOrNull ?: store.account()?.refreshToken ?: ""
    }

    private suspend fun token(): String {
        val t = accessToken
        if (t != null && Platform.nowMillis() < expiresAt) return t
        val acc = store.account() ?: throw SignInRequired()
        val newRefresh = tokenRequest("refresh_token", "refresh_token" to acc.refreshToken)
        if (newRefresh != acc.refreshToken) store.saveAccount(acc.copy(refreshToken = newRefresh))
        return accessToken ?: throw SignInRequired()
    }

    // ------------------------------------------------------------------ requests

    /** A Graph request with sign-in, one retry on an expired token, and waits on throttling. */
    private suspend fun call(
        method: HttpMethod, url: String, body: ByteArray? = null, type: ContentType? = null, auth: Boolean = true,
        headers: Map<String, String> = emptyMap(),
    ): HttpResponse {
        var attempt = 0
        while (true) {
            val resp = http.request(url) {
                this.method = method
                if (auth) header(HttpHeaders.Authorization, "Bearer ${token()}")
                headers.forEach { (k, v) -> header(k, v) }
                if (body != null) {
                    if (type != null) contentType(type)
                    setBody(body)
                }
            }
            val s = resp.status.value
            if (s == 401 && auth && attempt == 0) { accessToken = null; attempt++; continue }
            if ((s == 429 || s == 503 || s == 504) && attempt < 4) {
                val wait = resp.headers["Retry-After"]?.toLongOrNull()?.coerceIn(1, 120) ?: (2L shl attempt)
                delay(wait * 1000)
                attempt++
                continue
            }
            return resp
        }
    }

    private suspend fun fail(resp: HttpResponse): Nothing {
        val text = try { resp.bodyAsText() } catch (_: Exception) { "" }
        val msg = try {
            json.parseToJsonElement(text).jsonObject["error"]?.jsonObject?.get("message")?.jsonPrimitive?.contentOrNull
        } catch (_: Exception) { null }
        throw GraphError(resp.status.value, msg ?: "OneDrive error ${resp.status.value}")
    }

    private suspend fun getJson(url: String): JsonObject {
        val r = call(HttpMethod.Get, url)
        if (r.status.value !in 200..299) fail(r)
        return json.parseToJsonElement(r.bodyAsText()).jsonObject
    }

    private fun item(o: JsonObject): DriveItem = DriveItem(
        id = o["id"]!!.jsonPrimitive.content,
        name = o["name"]?.jsonPrimitive?.contentOrNull ?: "",
        parentId = o["parentReference"]?.jsonObject?.get("id")?.jsonPrimitive?.contentOrNull,
        folder = o.containsKey("folder") || o.containsKey("root"),
        deleted = o.containsKey("deleted"),
        tag = o["cTag"]?.jsonPrimitive?.contentOrNull ?: o["eTag"]?.jsonPrimitive?.contentOrNull,
        size = o["size"]?.jsonPrimitive?.longOrNull ?: 0,
    )

    // ------------------------------------------------------------------ OneDrive operations

    /** The /Signotes folder, created if needed. */
    suspend fun ensureRoot(): DriveItem {
        val r = call(HttpMethod.Get, "${SyncConfig.GRAPH}/me/drive/root:/${SyncConfig.ROOT_FOLDER}")
        if (r.status.value == 200) return item(json.parseToJsonElement(r.bodyAsText()).jsonObject)
        if (r.status.value != 404) fail(r)
        val body = buildJsonObject {
            put("name", SyncConfig.ROOT_FOLDER)
            putJsonObject("folder") {}
            put("@microsoft.graph.conflictBehavior", "fail")
        }.toString().encodeToByteArray()
        val c = call(HttpMethod.Post, "${SyncConfig.GRAPH}/me/drive/root/children", body, ContentType.Application.Json)
        if (c.status.value == 409) return ensureRoot()
        if (c.status.value !in 200..299) fail(c)
        return item(json.parseToJsonElement(c.bodyAsText()).jsonObject)
    }

    /**
     * A folder under /Signotes ([path] = its names, e.g. ["constellations", "<id>"]), created as needed.
     * Empty = the Signotes folder itself.
     */
    suspend fun ensureFolder(path: List<String>): DriveItem {
        var cur = ensureRoot()
        for (name in path) {
            val r = call(HttpMethod.Get, "${SyncConfig.GRAPH}/me/drive/items/${cur.id}:/${enc(name)}")
            cur = if (r.status.value == 200) item(json.parseToJsonElement(r.bodyAsText()).jsonObject)
            else {
                if (r.status.value != 404) fail(r)
                val body = buildJsonObject {
                    put("name", name)
                    putJsonObject("folder") {}
                    put("@microsoft.graph.conflictBehavior", "fail")
                }.toString().encodeToByteArray()
                val c = call(HttpMethod.Post, "${SyncConfig.GRAPH}/me/drive/items/${cur.id}/children", body, ContentType.Application.Json)
                if (c.status.value == 409) {
                    val again = call(HttpMethod.Get, "${SyncConfig.GRAPH}/me/drive/items/${cur.id}:/${enc(name)}")
                    if (again.status.value != 200) fail(again)
                    item(json.parseToJsonElement(again.bodyAsText()).jsonObject)
                } else {
                    if (c.status.value !in 200..299) fail(c)
                    item(json.parseToJsonElement(c.bodyAsText()).jsonObject)
                }
            }
        }
        return cur
    }

    /** A file under the folder [parentId] by its path, or null if it isn't there. */
    suspend fun downloadPath(parentId: String, path: String): ByteArray? {
        val p = path.split('/').joinToString("/") { enc(it) }
        val r = call(HttpMethod.Get, "${SyncConfig.GRAPH}/me/drive/items/$parentId:/$p:/content")
        if (r.status.value == 404) return null
        if (r.status.value !in 200..299) fail(r)
        return r.bodyAsBytes()
    }

    /**
     * One page of changes. [link] is a nextLink or deltaLink from before; null starts a full listing
     * of the Signotes folder. Throws GraphError(410) when the link has expired (start over).
     */
    suspend fun delta(link: String?, rootId: String, wholeDrive: Boolean): DeltaPage {
        val url = link ?: if (wholeDrive) "${SyncConfig.GRAPH}/me/drive/root/delta?\$select=id,name,parentReference,file,folder,deleted,cTag,eTag,size,root"
        else "${SyncConfig.GRAPH}/me/drive/items/$rootId/delta?\$select=id,name,parentReference,file,folder,deleted,cTag,eTag,size,root"
        val o = getJson(url)
        val items = o["value"]?.jsonArray?.map { item(it.jsonObject) } ?: emptyList()
        return DeltaPage(items, o["@odata.nextLink"]?.jsonPrimitive?.contentOrNull, o["@odata.deltaLink"]?.jsonPrimitive?.contentOrNull)
    }

    suspend fun download(itemId: String): ByteArray {
        val r = call(HttpMethod.Get, "${SyncConfig.GRAPH}/me/drive/items/$itemId/content")
        if (r.status.value !in 200..299) fail(r)
        return r.bodyAsBytes()
    }

    /** Writes a file at [path] under the Signotes folder (folders are created as needed). */
    suspend fun upload(rootId: String, path: String, bytes: ByteArray): DriveItem {
        val p = path.split('/').joinToString("/") { enc(it) }
        if (bytes.size <= 4 * 1024 * 1024) {
            val r = call(HttpMethod.Put, "${SyncConfig.GRAPH}/me/drive/items/$rootId:/$p:/content", bytes, ContentType.Application.OctetStream)
            if (r.status.value !in 200..299) fail(r)
            return item(json.parseToJsonElement(r.bodyAsText()).jsonObject)
        }
        // Large files (big images): an upload session, in 5 MiB pieces (a multiple of 320 KiB).
        val req = buildJsonObject { putJsonObject("item") { put("@microsoft.graph.conflictBehavior", "replace") } }.toString().encodeToByteArray()
        val s = call(HttpMethod.Post, "${SyncConfig.GRAPH}/me/drive/items/$rootId:/$p:/createUploadSession", req, ContentType.Application.Json)
        if (s.status.value !in 200..299) fail(s)
        val uploadUrl = json.parseToJsonElement(s.bodyAsText()).jsonObject["uploadUrl"]!!.jsonPrimitive.content
        val piece = 16 * 320 * 1024
        var off = 0
        while (true) {
            val end = minOf(off + piece, bytes.size)
            val r = call(
                HttpMethod.Put, uploadUrl, bytes.copyOfRange(off, end), ContentType.Application.OctetStream, auth = false,
                headers = mapOf(HttpHeaders.ContentRange to "bytes $off-${end - 1}/${bytes.size}"),
            )
            if (r.status.value == 200 || r.status.value == 201) return item(json.parseToJsonElement(r.bodyAsText()).jsonObject)
            if (r.status.value != 202) fail(r)
            off = end
        }
    }

    suspend fun delete(itemId: String) {
        val r = call(HttpMethod.Delete, "${SyncConfig.GRAPH}/me/drive/items/$itemId")
        if (r.status.value !in 200..299 && r.status.value != 404) fail(r)
    }
}
