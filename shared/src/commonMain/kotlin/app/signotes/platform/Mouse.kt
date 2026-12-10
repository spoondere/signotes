package app.signotes.platform

import androidx.compose.ui.input.pointer.PointerEvent

/**
 * True when [event] is a right-button (secondary) mouse press. Desktop reads the AWT event as well as
 * Compose's button state, because the button state alone is not reliable there on every platform.
 */
expect fun isSecondaryPress(event: PointerEvent): Boolean

/** True when [event] is a middle-button mouse press (pans the map, the page and lists). */
expect fun isMiddlePress(event: PointerEvent): Boolean
