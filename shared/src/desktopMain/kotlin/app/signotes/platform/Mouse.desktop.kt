package app.signotes.platform

import androidx.compose.ui.awt.awtEventOrNull
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed
import javax.swing.SwingUtilities

@OptIn(ExperimentalComposeUiApi::class)
actual fun isSecondaryPress(event: PointerEvent): Boolean {
    if (event.buttons.isSecondaryPressed || event.button == PointerButton.Secondary) return true
    val awt = event.awtEventOrNull ?: return false
    return SwingUtilities.isRightMouseButton(awt) || awt.isPopupTrigger
}

@OptIn(ExperimentalComposeUiApi::class)
actual fun isMiddlePress(event: PointerEvent): Boolean {
    if (event.buttons.isTertiaryPressed || event.button == PointerButton.Tertiary) return true
    val awt = event.awtEventOrNull ?: return false
    return SwingUtilities.isMiddleMouseButton(awt)
}
