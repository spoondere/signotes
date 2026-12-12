package app.signotes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.signotes.AppInfo
import app.signotes.platform.AppUpdater
import app.signotes.platform.UpdateMode
import app.signotes.state.AppState
import app.signotes.update.UpdateManager
import app.signotes.update.UpdateStatus
import app.signotes.update.Updates

/** The newer release, its notes, and Update / Later / Skip. Shown from the landing footer or Settings. */
@Composable
fun UpdateDialog(state: AppState) {
    val u = state.updates
    val s = u.status
    val r = u.latest ?: (s as? UpdateStatus.Failed)?.release ?: run { LaunchedEffect(Unit) { u.showDialog = false }; return }
    SgDialog("Update available", { u.later() }, width = 520.dp) {
        Txt("${AppInfo.NAME} ${r.version}" + (if (r.published.isNotEmpty()) " · ${r.published}" else ""), size = 16.sp, weight = FontWeight.Bold)
        Txt("This device: ${AppInfo.VERSION}", size = 12.sp, color = Sg.mute)
        if (r.notes.isNotBlank()) {
            Column(Modifier.fillMaxWidth().heightIn(max = 320.dp).background(Sg.soft).verticalScroll(rememberScrollState()).padding(10.dp)) {
                Txt(r.notes, size = 12.sp, color = Sg.sub)
            }
        }
        when (s) {
            is UpdateStatus.Downloading -> {
                val f = if (s.total > 0) (s.done.toFloat() / s.total).coerceIn(0f, 1f) else 0f
                Box(Modifier.fillMaxWidth().height(6.dp).background(Sg.soft)) {
                    Box(Modifier.fillMaxWidth(f).height(6.dp).background(Sg.acc))
                }
                Txt("Downloading… ${UpdateManager.percent(s.done, s.total)}", size = 12.sp, color = Sg.mute)
            }
            is UpdateStatus.NeedsPermission ->
                Txt("Android needs your permission for Signotes to install its updates. Turn on \"Allow from this source\", then come back; the update carries on.", size = 12.sp, color = Sg.acc)
            is UpdateStatus.Installing -> Txt("Opening the installer…", size = 12.sp, color = Sg.mute)
            is UpdateStatus.Failed -> Txt(s.message, size = 12.sp, color = Sg.acc)
            else -> Txt(
                when (AppUpdater.mode) {
                    UpdateMode.Install -> "Downloads from GitHub, checks it, and opens Android's installer. Your notes stay where they are."
                    else -> "Opens the installer download in your browser. Run it to update; your notes stay where they are."
                },
                size = 12.sp, color = Sg.mute,
            )
        }
        val busy = s is UpdateStatus.Downloading || s is UpdateStatus.Installing
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SqButton("Skip this version", { u.skip(r) }, enabled = !busy, size = 12.sp)
            Box(Modifier.weight(1f))
            SqButton("Release page", { AppUpdater.openUrl(r.pageUrl) }, size = 12.sp)
            SqButton("Later", { u.later() }, size = 12.sp)
            SqButton(
                when {
                    s is UpdateStatus.NeedsPermission -> "Allow…"
                    s is UpdateStatus.Failed -> "Try again"
                    AppUpdater.mode == UpdateMode.Install -> "Update"
                    else -> "Download"
                },
                { u.install(r) }, accent = true, enabled = !busy, size = 12.sp,
            )
        }
    }
}

/** Settings → Updates: automatic checks, Check now, and where things stand. */
@Composable
fun UpdateSettings(state: AppState) {
    val u = state.updates
    if (!u.supported) return
    val p = state.prefs
    ToggleRow(
        "Check for updates",
        "Once a day, ask GitHub (${Updates.REPO}) whether a newer version has been released. Nothing downloads until you choose Update.",
        p.updateCheck, { v -> state.updatePrefs { it.copy(updateCheck = v) } }, Modifier.fillMaxWidth(),
    )
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        SqButton("Check now", { u.check(manual = true) }, enabled = u.status !is UpdateStatus.Checking && u.status !is UpdateStatus.Downloading, size = 12.sp)
        if (u.latest != null) SqButton("Update to ${u.latest!!.version}…", { u.showDialog = true }, accent = true, size = 12.sp)
        if (p.skippedVersion.isNotEmpty() && u.latest == null) SqButton("Unskip ${p.skippedVersion}", {
            state.updatePrefs { it.copy(skippedVersion = "") }
            u.check(manual = true)
        }, size = 12.sp)
    }
    Txt(u.statusLine(), size = 12.sp, color = if (u.status is UpdateStatus.Failed) Sg.acc else Sg.mute)
}
