package app.signotes.platform

import androidx.compose.runtime.Composable

/** Whether this platform can pick images yet (iOS picker arrives with the iPad build). */
expect val imagePickerAvailable: Boolean

/**
 * Returns a function that opens the platform's image picker. [onPicked] receives the file's
 * bytes and its extension (png, jpg, …).
 */
@Composable
expect fun rememberImagePicker(onPicked: (bytes: ByteArray, ext: String) -> Unit): () -> Unit
