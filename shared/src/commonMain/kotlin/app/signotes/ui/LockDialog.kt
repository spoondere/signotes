package app.signotes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import app.signotes.platform.Biometrics
import app.signotes.platform.Crypto
import app.signotes.state.AppState
import app.signotes.state.LockDialogRequest
import app.signotes.state.LockMode
import kotlinx.coroutines.launch

private const val MIN_PASSWORD = 6

/** Set, change or enter the master password. Shown for [AppState.lockDialog]. */
@Composable
fun LockDialog(state: AppState, req: LockDialogRequest) {
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf("") }
    var pw by remember { mutableStateOf("") }
    var pw2 by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val bio = req.mode == LockMode.Unlock && state.prefs.lock?.bioBlob != null && Biometrics.available()
    val pwKeys = KeyboardOptions(keyboardType = KeyboardType.Password)

    fun done() {
        state.lockDialog = null
        req.then?.invoke()
    }

    fun dismiss() { if (!busy) state.lockDialog = null }

    fun tryBiometrics() {
        busy = true
        scope.launch {
            val ok = state.unlockWithBiometrics()
            busy = false
            if (ok) done()
        }
    }

    // Offer fingerprint / face straight away when it's set up.
    LaunchedEffect(req) { if (bio) tryBiometrics() }

    fun submit() {
        if (busy) return
        error = when (req.mode) {
            LockMode.Unlock -> if (pw.isEmpty()) "Enter your master password." else null
            LockMode.Set, LockMode.Change -> when {
                req.mode == LockMode.Change && current.isEmpty() -> "Enter your current password."
                pw.length < MIN_PASSWORD -> "Use at least $MIN_PASSWORD characters."
                pw != pw2 -> "The two passwords don't match."
                else -> null
            }
        }
        if (error != null) return
        busy = true
        scope.launch {
            val ok = when (req.mode) {
                LockMode.Set -> { state.setMasterPassword(pw); true }
                LockMode.Change -> state.changePassword(current, pw)
                LockMode.Unlock -> state.unlockWithPassword(pw)
            }
            busy = false
            if (ok) done() else error = if (req.mode == LockMode.Change) "The current password is wrong." else "Wrong password."
        }
    }

    val title = when (req.mode) {
        LockMode.Set -> "Set master password"
        LockMode.Change -> "Change master password"
        LockMode.Unlock -> "Unlock private pages"
    }
    SgDialog(title, ::dismiss, width = 440.dp) {
        when (req.mode) {
            LockMode.Set -> {
                Txt("One password opens every private page and notebook.", size = 13.sp, color = Sg.mute)
                Txt(
                    "There is no recovery. If you forget it, private pages can't be opened, by you or anyone else.",
                    size = 13.sp, weight = FontWeight.Bold, color = Sg.err,
                )
                if (!Crypto.available) Txt("On this device private pages are hidden, not yet encrypted.", size = 12.sp, color = Sg.mute)
            }
            LockMode.Change -> Txt("Private pages stay as they are; only the password that opens them changes.", size = 13.sp, color = Sg.mute)
            LockMode.Unlock -> Txt("Enter your master password.", size = 13.sp, color = Sg.mute)
        }
        if (req.mode == LockMode.Change) {
            Field(current, { current = it; error = null }, Modifier.fillMaxWidth(), placeholder = "Current password", keyboardOptions = pwKeys, password = true)
        }
        Field(pw, { pw = it; error = null }, Modifier.fillMaxWidth(), placeholder = if (req.mode == LockMode.Unlock) "Master password" else "New password", keyboardOptions = pwKeys, password = true)
        if (req.mode != LockMode.Unlock) {
            Field(pw2, { pw2 = it; error = null }, Modifier.fillMaxWidth(), placeholder = "Repeat new password", keyboardOptions = pwKeys, password = true)
        }
        error?.let { Txt(it, color = Sg.err, size = 13.sp) }
        if (busy) Txt("Working…", size = 12.sp, color = Sg.mute)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (bio) SqButton("Use fingerprint / PIN", { if (!busy) tryBiometrics() })
            Spacer(Modifier.weight(1f))
            SqButton("Cancel", ::dismiss)
            SqButton(
                when (req.mode) { LockMode.Set -> "Set password"; LockMode.Change -> "Change"; LockMode.Unlock -> "Unlock" },
                ::submit, accent = true, enabled = !busy,
            )
        }
    }
}

/** The "Private pages" part of Settings. */
@Composable
fun PrivateSettings(state: AppState) {
    val s = state.prefs.lock
    val scope = rememberCoroutineScope()
    Txt("Private pages", weight = FontWeight.Bold, size = 13.sp, color = Sg.mute)
    if (s == null) {
        Txt("Set a master password to make pages or notebooks private.", size = 12.sp, color = Sg.mute)
        SqButton("Set master password…", { state.lockDialog = LockDialogRequest(LockMode.Set) })
        return
    }
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SqButton("Change password…", { state.lockDialog = LockDialogRequest(LockMode.Change) }, size = 12.sp)
        LockButton(state, 40.dp, 12.sp)
    }
    if (Biometrics.available()) {
        var note by remember { mutableStateOf<String?>(null) }
        ToggleRow(
            "Unlock with fingerprint, face or device PIN",
            note ?: "Your master password still works, and is needed if this device's lock changes.",
            s.bioBlob != null,
            { on ->
                state.withUnlock {
                    scope.launch { if (!state.setBiometrics(on)) note = "Not turned on: authentication was cancelled." else note = null }
                }
            },
            Modifier.fillMaxWidth(),
        )
    }
    ToggleRow(
        "Lock when leaving the app",
        "Locks after Signotes has been in the background for 30 seconds.",
        s.lockOnLeave, { state.setLockOptions(s.autoLockMinutes, it) }, Modifier.fillMaxWidth(),
    )
    Txt("Lock after idle", size = 12.sp, color = Sg.mute)
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0 to "Never", 1 to "1 min", 5 to "5 min", 15 to "15 min", 30 to "30 min").forEach { (m, label) ->
            SqButton(label, { state.setLockOptions(m, s.lockOnLeave) }, selected = s.autoLockMinutes == m, size = 12.sp)
        }
    }
}
