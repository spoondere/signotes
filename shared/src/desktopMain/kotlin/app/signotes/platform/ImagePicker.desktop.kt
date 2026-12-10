package app.signotes.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

actual val imagePickerAvailable: Boolean = true

@Composable
actual fun rememberImagePicker(onPicked: (bytes: ByteArray, ext: String) -> Unit): () -> Unit {
    val callback by rememberUpdatedState(onPicked)
    return {
        val dialog = FileDialog(null as Frame?, "Insert image", FileDialog.LOAD)
        dialog.setFilenameFilter { _, name -> name.lowercase().let { it.endsWith(".png") || it.endsWith(".jpg") || it.endsWith(".jpeg") || it.endsWith(".webp") || it.endsWith(".gif") } }
        dialog.isVisible = true
        val dir = dialog.directory
        val name = dialog.file
        if (dir != null && name != null) {
            val f = File(dir, name)
            if (f.isFile) callback(f.readBytes(), f.extension.lowercase().let { if (it == "jpeg") "jpg" else it })
        }
    }
}
