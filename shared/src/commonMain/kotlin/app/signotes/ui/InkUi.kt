package app.signotes.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.signotes.platform.Handwriting
import app.signotes.state.AppState

/** Languages offered for handwriting (ML Kit supports many more; these cover the common ones). */
private val INK_LANGS = listOf(
    "en-US" to "English (US)", "en-GB" to "English (UK)", "de-DE" to "Deutsch", "fr-FR" to "Français",
    "es-ES" to "Español", "it-IT" to "Italiano", "nl-NL" to "Nederlands", "pt-BR" to "Português",
    "sv-SE" to "Svenska", "ja-JP" to "日本語", "ko-KR" to "한국어", "zh-Hani-CN" to "中文",
)

/** Settings → Handwriting. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HandwritingSettings(state: AppState) {
    Txt("Handwriting", weight = FontWeight.Bold, size = 13.sp, color = Sg.mute)
    if (!Handwriting.available) {
        Txt(
            "Recognition runs on Android (and on iPad later). Text recognised on your other devices syncs here, so search still finds handwritten words.",
            size = 12.sp, color = Sg.mute,
        )
        return
    }
    val p = state.prefs
    ToggleRow(
        "Recognise handwriting",
        "Turns ink into searchable text in the background, on this device. Also used in PDF and Markdown exports.",
        p.inkRecognition, { state.setInkRecognition(it) }, Modifier.fillMaxWidth(),
    )
    Txt("Language", size = 12.sp, color = Sg.mute)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        INK_LANGS.forEach { (tag, label) -> SqButton(label, { state.setInkLang(tag) }, selected = p.inkLang == tag, minHeight = 34.dp, size = 11.sp) }
    }
    when {
        state.inkDownloading -> Txt("Downloading the model…", size = 12.sp, color = Sg.mute)
        !state.inkModelReady -> {
            Txt("The model for this language isn't on this device yet (about 20 MB, downloaded once).", size = 12.sp, color = Sg.mute)
            SqButton("Download model", { state.downloadInkModel() }, accent = true, size = 12.sp)
        }
        else -> {
            val n = state.inkText.size
            val waiting = state.inkIndex.pending
            Txt("Ready. $n page${if (n == 1) "" else "s"} with recognised text" + if (waiting > 0) ", $waiting to go." else ".", size = 12.sp, color = Sg.mute)
        }
    }
    state.inkMessage?.let { Txt(it, size = 12.sp, color = Sg.err) }
}
