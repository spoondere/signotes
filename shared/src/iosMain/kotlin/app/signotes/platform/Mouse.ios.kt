package app.signotes.platform

import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.input.pointer.PointerButton
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.isTertiaryPressed

@OptIn(ExperimentalComposeUiApi::class)
actual fun isSecondaryPress(event: PointerEvent): Boolean =
    event.buttons.isSecondaryPressed || event.button == PointerButton.Secondary

@OptIn(ExperimentalComposeUiApi::class)
actual fun isMiddlePress(event: PointerEvent): Boolean =
    event.buttons.isTertiaryPressed || event.button == PointerButton.Tertiary
