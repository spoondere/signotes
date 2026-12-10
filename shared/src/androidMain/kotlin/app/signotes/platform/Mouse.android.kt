package app.signotes.platform

import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed

actual fun isSecondaryPress(event: PointerEvent): Boolean = event.buttons.isSecondaryPressed

actual fun isMiddlePress(event: PointerEvent): Boolean = event.buttons.isTertiaryPressed
