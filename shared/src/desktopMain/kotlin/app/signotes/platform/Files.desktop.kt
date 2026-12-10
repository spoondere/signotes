package app.signotes.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import java.awt.FileDialog
import java.awt.Frame
import java.io.ByteArrayOutputStream
import java.io.File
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

@Composable
actual fun rememberFileSaver(onDone: (Boolean) -> Unit): (name: String, mime: String, bytes: ByteArray) -> Unit {
    val done by rememberUpdatedState(onDone)
    return { name, _, bytes ->
        val dialog = FileDialog(null as Frame?, "Export", FileDialog.SAVE)
        dialog.file = name
        dialog.isVisible = true
        val dir = dialog.directory
        val file = dialog.file
        if (dir == null || file == null) done(false)
        else done(try { File(dir, file).writeBytes(bytes); true } catch (_: Exception) { false })
    }
}

@Composable
actual fun rememberFileOpener(onOpened: (name: String, bytes: ByteArray) -> Unit): () -> Unit {
    val cb by rememberUpdatedState(onOpened)
    return {
        val dialog = FileDialog(null as Frame?, "Import", FileDialog.LOAD)
        dialog.isVisible = true
        val dir = dialog.directory
        val file = dialog.file
        if (dir != null && file != null) {
            val f = File(dir, file)
            if (f.isFile) cb(f.name, f.readBytes())
        }
    }
}
