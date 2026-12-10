package app.signotes.platform

import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.platform.LocalContext
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.Inflater

actual object Deflate {
    actual fun compress(data: ByteArray): ByteArray? {
        val d = Deflater(Deflater.DEFAULT_COMPRESSION, true)
        d.setInput(data); d.finish()
        val out = ByteArrayOutputStream(data.size / 2 + 64)
        val buf = ByteArray(64 * 1024)
        while (!d.finished()) out.write(buf, 0, d.deflate(buf))
        d.end()
        return out.toByteArray()
    }

    actual fun decompress(data: ByteArray, size: Int): ByteArray? = try {
        val inf = Inflater(true)
        inf.setInput(data)
        val out = ByteArray(size)
        var n = 0
        while (n < size && !inf.finished()) {
            val r = inf.inflate(out, n, size - n)
            if (r == 0 && (inf.needsInput() || inf.needsDictionary())) break
            n += r
        }
        inf.end()
        if (n == size) out else null
    } catch (_: Exception) { null }
}

actual val fileDialogsAvailable: Boolean = true

/** Holds the bytes between asking where to save and the answer. */
private class Pending { var bytes: ByteArray? = null }

@Composable
actual fun rememberFileSaver(onDone: (Boolean) -> Unit): (name: String, mime: String, bytes: ByteArray) -> Unit {
    val context = LocalContext.current
    val done by rememberUpdatedState(onDone)
    val pending = remember { Pending() }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("*/*")) { uri: Uri? ->
        val bytes = pending.bytes
        pending.bytes = null
        if (uri == null || bytes == null) { done(false); return@rememberLauncherForActivityResult }
        val ok = try {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } != null
        } catch (_: Exception) { false }
        done(ok)
    }
    return { name, _, bytes ->
        pending.bytes = bytes
        launcher.launch(name)
    }
}

@Composable
actual fun rememberFileOpener(onOpened: (name: String, bytes: ByteArray) -> Unit): () -> Unit {
    val context = LocalContext.current
    val cb by rememberUpdatedState(onOpened)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        val resolver = context.contentResolver
        val name = resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        } ?: "file"
        val bytes = try { resolver.openInputStream(uri)?.use { it.readBytes() } } catch (_: Exception) { null }
        if (bytes != null) cb(name, bytes)
    }
    return { launcher.launch(arrayOf("*/*")) }
}
