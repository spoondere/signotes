package app.signotes.platform

import app.signotes.model.Stroke
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognition
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModel
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognitionModelIdentifier
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizer
import com.google.mlkit.vision.digitalink.recognition.DigitalInkRecognizerOptions
import com.google.mlkit.vision.digitalink.recognition.Ink
import com.google.mlkit.vision.digitalink.recognition.RecognitionContext
import com.google.mlkit.vision.digitalink.recognition.WritingArea
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { c ->
    addOnSuccessListener { c.resume(it) }
    addOnFailureListener { c.resumeWithException(it) }
    addOnCanceledListener { c.cancel() }
}

actual object Handwriting {
    actual val available: Boolean = true

    private val recognizers = HashMap<String, DigitalInkRecognizer>()

    private fun model(lang: String): DigitalInkRecognitionModel? {
        val id = try { DigitalInkRecognitionModelIdentifier.fromLanguageTag(lang) } catch (_: Exception) { null } ?: return null
        return DigitalInkRecognitionModel.builder(id).build()
    }

    actual suspend fun isReady(lang: String): Boolean {
        val m = model(lang) ?: return false
        return try { RemoteModelManager.getInstance().isModelDownloaded(m).await() } catch (_: Exception) { false }
    }

    actual suspend fun download(lang: String): Boolean {
        val m = model(lang) ?: return false
        return try {
            RemoteModelManager.getInstance().download(m, DownloadConditions.Builder().build()).await()
            true
        } catch (_: Exception) { false }
    }

    actual suspend fun recognize(lang: String, strokes: List<Stroke>, width: Float, height: Float, preContext: String): String? {
        if (strokes.isEmpty()) return null
        val m = model(lang) ?: return null
        val rec = recognizers.getOrPut(lang) { DigitalInkRecognition.getClient(DigitalInkRecognizerOptions.builder(m).build()) }
        val ink = Ink.builder()
        var base = 0L
        for (s in strokes) {
            if (s.points.isEmpty()) continue
            val sb = Ink.Stroke.builder()
            for (p in s.points) sb.addPoint(Ink.Point.create(p.x, p.y, base + p.t))
            ink.addStroke(sb.build())
            base += (s.points.last().t + 80).toLong()
        }
        val ctx = RecognitionContext.builder()
            .setPreContext(preContext.takeLast(20))
            .setWritingArea(WritingArea(width.coerceAtLeast(1f), height.coerceAtLeast(1f)))
            .build()
        return try { rec.recognize(ink.build(), ctx).await().candidates.firstOrNull()?.text } catch (_: Exception) { null }
    }
}
