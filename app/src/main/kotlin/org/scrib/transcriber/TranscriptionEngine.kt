package org.scrib.transcriber

import android.content.Context
import android.os.ParcelFileDescriptor
import org.opentranscribe.api.ITranscriptionCallback
import org.opentranscribe.api.StreamRequest
import org.opentranscribe.api.TranscriberCapabilities
import org.opentranscribe.api.TranscriptionError
import org.opentranscribe.api.TranscriptionRequest

data class TranscriptionMetrics(
    val audioDurationMs: Long = 0L,
    val decodeMs: Long = 0L,
    val inferenceMs: Long = 0L,
    val modelLoadMs: Long = 0L,
    val modelPssMb: Int = 0,
    val modelMemoryDeltaMb: Int = 0,
    val totalMs: Long = 0L,
    val pssMb: Int = 0,
    val peakPssMb: Int = 0,
    val freeRamMb: Int = 0,
    // Null: engine has no separate phase signal. True/false: native recognition is active/paused or finished.
    val recognitionInProgress: Boolean? = null
) {
    val hasData: Boolean get() = totalMs > 0L || audioDurationMs > 0L || inferenceMs > 0L || modelLoadMs > 0L
    val rtf: Double?
        get() = if (audioDurationMs > 0L) inferenceMs.toDouble() / audioDurationMs else null
}

interface TranscriptionEngine {

    fun transcribe(
        audio: ParcelFileDescriptor,
        request: TranscriptionRequest?,
        callback: ITranscriptionCallback,
        cancellation: CancellationToken
    )

    // With a range, an engine that honors it decodes only [startMs, endMs) and returns segment
    // timestamps in ORIGINAL file time; an engine that ignores the range returns whole-file audio
    // and the run layer filters its output — which stays correct, only slower.
    fun transcribeToSegments(
        audio: ParcelFileDescriptor,
        languageHint: String?,
        cancellation: CancellationToken,
        onProgress: (Int) -> Unit = {},
        onPartial: (String) -> Unit,
        onMetrics: (TranscriptionMetrics) -> Unit = {},
        range: AudioRange? = null,
        denoise: Boolean = false
    ): List<TranscriptSegment>

    // A model-specific language restriction may override a caller's hint. The keyboard uses
    // the same effective hint for its language-dependent number formatting.
    fun effectiveLanguageHint(hint: String?): String? = hint

    // The caller starts the returned stream and feeds it PCM as it is captured.
    // The in-app numeric keyboard uses the raw result; external callers keep their usual behavior.
    fun openStream(
        request: StreamRequest?,
        callback: ITranscriptionCallback,
        applyWordReplacements: Boolean = true,
    ): AudioStream

    fun openRecordingStream(
        request: StreamRequest?,
        callback: ITranscriptionCallback,
        applyWordReplacements: Boolean = true,
    ): AudioStream = openStream(request, callback, applyWordReplacements)

    // Hands the model's native memory back until the next request needs it. Blocks while a
    // transcription is running, so it does not belong on the main thread.
    fun releaseModel()

    fun capabilities(): TranscriberCapabilities

    companion object {
        const val CONTRACT_VERSION = 5

        fun releaseAll(context: Context) {
            val app = context.applicationContext
            runCatching { LocalModelsPlugins.plugin?.releaseModels() }
            runCatching { SherpaPlugins.plugin?.engine(app)?.releaseModel() }
            runCatching { EndpointPlugins.plugin?.engine(app)?.releaseModel() }
        }

        internal fun forAutomaticKeyboard(context: Context): TranscriptionEngine? {
            val app = context.applicationContext
            return KeyboardAutoListenPolicy.localEngine(
                localModels = BuildConfig.LOCAL_MODELS,
                endpointActive = { EndpointPlugins.plugin?.isActive(app) == true },
                selectedLocal = {
                    val sherpa = SherpaPlugins.plugin
                    if (sherpa != null && sherpa.selectedId(app) != null) {
                        sherpa.takeIf { it.hasActiveModel(app) }?.engine(app)
                    } else {
                        LocalModelsPlugins.plugin?.takeIf { ModelManager.openActiveModel(app) != null }?.engine(app)
                    }
                }
            )
        }

        fun get(context: Context): TranscriptionEngine {
            val app = context.applicationContext
            val local = LocalModelsPlugins.plugin
            // Remote has no local engine, so an endpoint that is saved but not switched on still
            // counts: it reports itself as unset rather than leaving nothing to hand back.
            EndpointPlugins.plugin?.takeIf { it.isActive(app) || local == null }?.let { return it.engine(app) }
            val sherpa = SherpaPlugins.plugin
            if (sherpa != null && sherpa.selectedId(app) != null) {
                return sherpa.engine(app)
            }
            local?.let { return it.engine(app) }
            throw ModelNotAvailableException("No engine is set up")
        }
    }
}

class CancelledException : RuntimeException()

class ModelNotAvailableException(message: String? = null) : RuntimeException(message)

class DecodeException(message: String) : RuntimeException(message)

// Decoding ended before the source did: codec failure, converter failure, a stall. Carries how
// much audio made it through and what the container promised, so the run can say where it
// stopped instead of presenting a silent cutoff as a complete transcription.
class DecodeStoppedException(val decodedMs: Long, val totalMs: Long, cause: Throwable?) : RuntimeException(decodeStoppedMessage(decodedMs, totalMs), cause)

private fun decodeStoppedMessage(decodedMs: Long, totalMs: Long): String {
    val decoded = elapsedOf(decodedMs)
    return if (totalMs > 0L) {
        "Audio decoding stopped at $decoded of ${elapsedOf(totalMs)}"
    } else {
        "Audio decoding stopped at $decoded"
    }
}

fun elapsedOf(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return String.format(java.util.Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

fun transcriptionError(type: Byte, message: String? = null): TranscriptionError {
    val error = TranscriptionError()
    error.type = type
    error.message = message
    return error
}

// The API's optional time range (contract v5) mapped onto the internal AudioRange. endMs at or
// below zero means the whole file — also what a version ≤4 client sends implicitly, because the
// generated reader leaves appended fields at 0. startMs below zero clamps to the beginning. A
// range with nothing in it is a caller bug and fails the request loudly rather than decoding
// something the caller did not ask for.
fun TranscriptionRequest?.rangeOrNull(): AudioRange? {
    val endMs = this?.endMs ?: 0L
    if (endMs <= 0L) {
        return null
    }
    val startMs = (this?.startMs ?: 0L).coerceAtLeast(0L)
    if (endMs <= startMs) {
        throw IllegalArgumentException("endMs ($endMs) must be after startMs ($startMs)")
    }
    return AudioRange(startMs, endMs)
}

// The contract promise for a range: only the segments overlapping it are returned, timestamps
// still in original file time. Straddling segments stay. Engines that honor the range in the
// decoder re-filter nothing but straddlers; engines that ignore it are corrected here.
fun List<TranscriptSegment>.filterOverlapping(range: AudioRange?): List<TranscriptSegment> =
    if (range == null) this else filter { it.overlapsRange(range) }

// One timed callback per decoded segment, so clients can show subtitles. Sent right before the
// terminal result; a client built against an older contract simply never receives them.
fun ITranscriptionCallback.emitSegments(segments: List<TranscriptSegment>) {
    for (segment in segments) {
        val text = segment.text.trim()
        if (text.isEmpty()) {
            continue
        }
        try {
            onTranscriptionSegment(segment.startMs, segment.endMs, text)
        } catch (ignore: Exception) {
        }
    }
}
