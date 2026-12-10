package app.signotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.signotes.model.dotDateTime
import app.signotes.platform.AuthBrowser
import app.signotes.state.AppState
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.draw.drawBehind
import app.signotes.state.SaveState
import app.signotes.state.SyncStatus
import app.signotes.sync.SyncConfig
import kotlinx.coroutines.launch

private fun statusText(s: SyncStatus): String = when (s) {
    SyncStatus.Off -> "Not syncing"
    is SyncStatus.Idle -> if (s.at == 0L) "Not synced yet" else "Synced ${dotDateTime(s.at).substringAfter(' ')}" +
        if (s.waiting > 0) " · ${s.waiting} private waiting" else ""
    is SyncStatus.Running -> s.text
    is SyncStatus.Error -> "Sync paused"
    is SyncStatus.Offline -> "Offline"
}

/** The sync square: drawn like the save square (filled when done, outlined while working). */
@Composable
private fun SyncSquare(s: SyncStatus) {
    val m = Modifier.size(11.dp)
    when (s) {
        is SyncStatus.Running -> Box(m.background(Sg.bg).border(1.5.dp, Sg.ink))
        is SyncStatus.Error -> Box(m.background(Sg.err))
        is SyncStatus.Offline, SyncStatus.Off -> Box(m.background(Sg.mute))
        else -> Box(m.background(Sg.ok))
    }
}

/** Short sync word for the combined field. */
private fun syncWord(s: SyncStatus): String = when (s) {
    SyncStatus.Off -> "Not syncing"
    is SyncStatus.Idle -> if (s.at == 0L) "Not synced" else "Synced"
    is SyncStatus.Running -> "Syncing…"
    is SyncStatus.Error -> "Sync paused"
    is SyncStatus.Offline -> "Offline"
}

/** Small status in the top bar. Tap to sync now (or open Settings if something needs doing). */
@Composable
fun SyncBadge(state: AppState, compact: Boolean = false, dotOnly: Boolean = false) {
    if (!SyncConfig.configured || state.syncAccount == null) return
    val s = state.syncStatus
    Row(
        Modifier.clickable { if (s is SyncStatus.Error) state.settingsOpen = true else state.syncNow(all = true) }
            .padding(horizontal = if (compact) 0.dp else 6.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SyncSquare(s)
        if (!dotOnly) Txt(statusText(s), Modifier.padding(start = 6.dp), size = if (compact) 11.sp else 12.sp, color = if (s is SyncStatus.Error) Sg.err else Sg.mute, maxLines = 1)
    }
}

/**
 * Page view: save and sync as one square. Colour = sync: green synced, white (outlined) syncing or
 * saving, red sync error, grey offline. A cross inside = the last save failed (it retries); no cross =
 * saved. Without OneDrive the colour follows the save alone. Tap to sync now (or open Settings on error).
 */
@Composable
fun StatusField(state: AppState, compact: Boolean = false) {
    val save = state.saveState
    val syncing = SyncConfig.configured && state.syncAccount != null
    val s = state.syncStatus
    val side = if (compact) 16.dp else 18.dp
    val fill: Color? = when {
        syncing && s is SyncStatus.Error -> Sg.err
        // Saving after each stroke doesn't count as syncing: the square only turns white while a sync runs.
        syncing && s is SyncStatus.Running -> null
        syncing && (s is SyncStatus.Offline || s == SyncStatus.Off) -> Sg.mute
        syncing && s is SyncStatus.Idle && s.at == 0L -> null
        !syncing && save == SaveState.Saving -> null
        else -> Sg.ok
    }
    val crossInk = if (fill == null) Sg.err else Color.White
    Box(
        Modifier.clickable { if (syncing) { if (s is SyncStatus.Error) state.settingsOpen = true else state.syncNow(all = true) } }
            .padding(6.dp),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.size(side)
                .then(if (fill != null) Modifier.background(fill) else Modifier.background(Sg.bg).border(1.5.dp, Sg.ink))
                .drawBehind {
                    if (save == SaveState.Error) {
                        val p = size.minDimension * 0.24f
                        val w = 2.dp.toPx()
                        drawLine(crossInk, Offset(p, p), Offset(size.width - p, size.height - p), w)
                        drawLine(crossInk, Offset(size.width - p, p), Offset(p, size.height - p), w)
                    }
                },
        )
    }
}

/** Settings → OneDrive sync. */
@Composable
fun SyncSettings(state: AppState) {
    val scope = rememberCoroutineScope()
    Txt("OneDrive sync", weight = FontWeight.Bold, size = 13.sp, color = Sg.mute)
    if (!SyncConfig.configured) {
        Txt("Not set up in this build: the app's Microsoft registration (client ID) goes in sync/OneDrive.kt → SyncConfig.CLIENT_ID.", size = 12.sp, color = Sg.mute)
        return
    }
    val acc = state.syncAccount
    if (acc == null) {
        Txt("Keeps your notes in a Signotes folder in your OneDrive and in step across your devices. Private pages stay encrypted.", size = 12.sp, color = Sg.mute)
        if (AuthBrowser.available) SqButton("Sign in to OneDrive…", { state.signInOneDrive() }, accent = true, size = 12.sp)
        else Txt("Sign-in on this device arrives with the iPad build.", size = 12.sp, color = Sg.err)
        (state.syncStatus as? SyncStatus.Error)?.let { Txt(it.message, size = 12.sp, color = Sg.err) }
        (state.syncStatus as? SyncStatus.Running)?.let { Txt(it.text, size = 12.sp, color = Sg.mute) }
        return
    }
    Txt("Signed in as ${acc.name.ifBlank { acc.email }}${if (acc.name.isNotBlank() && acc.email.isNotBlank()) " (${acc.email})" else ""}", size = 12.sp)
    val s = state.syncStatus
    Txt(
        when (s) {
            is SyncStatus.Error -> s.message
            is SyncStatus.Offline -> "Couldn't reach OneDrive. Signotes keeps working and syncs when it's back. (${s.detail})"
            else -> statusText(s)
        },
        size = 12.sp, color = if (s is SyncStatus.Error) Sg.err else Sg.mute,
    )
    state.keyConflict?.let { KeyJoin(state) }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SqButton("Sync now", { state.syncNow(all = true) }, size = 12.sp, enabled = s !is SyncStatus.Running && state.keyConflict == null)
        SqButton("Sign out", { state.signOutOneDrive() }, size = 12.sp)
    }
    Txt("Signing out keeps everything on this device and in OneDrive.", size = 11.sp, color = Sg.mute)
}

/** OneDrive already has a different master password: enter it to join this device to it. */
@Composable
private fun KeyJoin(state: AppState) {
    val scope = rememberCoroutineScope()
    var pw by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().border(2.dp, Sg.err).padding(12.dp)) {
        androidx.compose.foundation.layout.Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Txt("Your other device uses a different master password.", weight = FontWeight.Bold, size = 13.sp)
            Txt(
                "Enter the other device's master password. This device then uses it too: its private pages are re-encrypted, and fingerprint unlock needs turning on again.",
                size = 12.sp, color = Sg.mute,
            )
            Field(pw, { pw = it; error = null }, Modifier.fillMaxWidth(), placeholder = "Other device's master password", keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), password = true)
            error?.let { Txt(it, size = 12.sp, color = Sg.err) }
            SqButton(if (busy) "Working…" else "Use this password", {
                if (busy || pw.isEmpty()) return@SqButton
                state.withUnlock {
                    busy = true
                    scope.launch {
                        val ok = state.joinRemotePassword(pw)
                        busy = false
                        if (!ok) error = "That isn't the other device's master password."
                    }
                }
            }, accent = true, size = 12.sp)
        }
    }
}
