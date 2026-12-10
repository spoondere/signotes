package app.signotes.platform

import androidx.compose.runtime.Composable

// The iPad photo picker (PHPickerViewController) is wired up with the iOS build; until then
// Insert › Image is hidden on iOS.
actual val imagePickerAvailable: Boolean = false

@Composable
actual fun rememberImagePicker(onPicked: (bytes: ByteArray, ext: String) -> Unit): () -> Unit = {}
