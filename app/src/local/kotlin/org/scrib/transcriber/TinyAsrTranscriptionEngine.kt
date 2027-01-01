package org.scrib.transcriber

import android.content.Context
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import org.json.JSONArray
import org.opentranscribe.api.ErrorType
import org.opentranscribe.api.ITranscriptionCallback
import org.opentranscribe.api.StreamRequest
import org.opentranscribe.api.TranscriberCapabilities
import org.opentranscribe.api.TranscriptionRequest
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.roundToLong

internal object TinyAsrNative {
    init { System.loadLibrary("scrib_tinyasr") }

    external fun load(weights: String, weightsBytes: Int, vad: String, vadBytes: Int, threads: Int): Long
    external fun free(model: Long)
    external fun open(model: Long, samples: ByteBuffer, count: Int, language: String?): Long
    external fun next(file: Long): ByteArray?
    external fun progress(file: Long): Float
    external fun language(file: Long): String?
    external fun close(file: Long)
}

internal class TinyAsrTranscriptionEngine(private val app: Context) : TranscriptionEngine {
    private val lock = Any()
    private var model = 0L

    override fun transcribe(
        audio: ParcelFileDescriptor,
        request: TranscriptionRequest?,
        callback: ITranscriptionCallback,
        cancellation: CancellationToken
    ) {
        try {
            val range = request.rangeOrNull()
            val segments = transcribeToSegments(
                audio, request?.languageHint, cancellation,
                onPartial = { runCatching { callback.onTranscriptionProgress(it) } },
                range = range
            ).filterOverlapping(range)
            callback.emitSegments(segments)
            callback.onTranscriptionResult(segments.format(TranscriptFormat.TXT))
        } catch (e: CancelledException) {
            callback.onTranscriptionError(transcriptionError(ErrorType.CANCELLED))
        } catch (e: ModelNotAvailableException) {
            callback.onTranscriptionError(transcriptionError(ErrorType.MODEL_NOT_AVAILABLE, e.message))
        } catch (e: DecodeException) {
            callback.onTranscriptionError(transcriptionError(ErrorType.DECODE_FAILED, e.message))
        } catch (e: Exception) {
            callback.onTranscriptionError(transcriptionError(ErrorType.UNEXPECTED, e.message))
        }
    }

    override fun effectiveLanguageHint(hint: String?): String? =
        ModelManager.tinyAsrLanguage(app).resolve(hint)

    override fun openStream(
        request: StreamRequest?,
        callback: ITranscriptionCallback,
        applyWordReplacements: Boolean,
    ): AudioStream {
        // Snapshot once: changing the preference mid-session must not switch the language.
        val languageRestriction = ModelManager.tinyAsrLanguage(app)
        return AudioStream(request, callback, resolveInitialLanguage = languageRestriction::resolve) { samples, count, language, _, cancellation ->
            val recognitionLanguage = languageRestriction.recognitionHint(language)
            val (segments, detected) = synchronized(lock) {
                val handle = requireModel(cancellation)
                recognize(handle, samples, count, recognitionLanguage, cancellation, 0L, {})
            }
            val text = segments.joinToString(" ") { it.text }
            TranscribedSegment(
                if (applyWordReplacements) Dictionary.applyReplacements(app, text) else text,
                detected
            )
        }
    }

    override fun transcribeToSegments(
        audio: ParcelFileDescriptor,
        languageHint: String?,
        cancellation: CancellationToken,
        onProgress: (Int) -> Unit,
        onPartial: (String) -> Unit,
        onMetrics: (TranscriptionMetrics) -> Unit,
        range: AudioRange?,
        denoise: Boolean
    ): List<TranscriptSegment> {
        try {
            val effectiveLanguage = ModelManager.tinyAsrLanguage(app).recognitionHint(languageHint)
            checkCancellation(cancellation)
            val decodeStarted = SystemClock.elapsedRealtime()
            AudioDecoder.decodeToPcm16kMono(audio, cancellation, app.cacheDir, range).use { pcm ->
                if (pcm.sampleCount == 0) throw DecodeException("No audio decoded")
                val duration = pcm.sampleCount.toLong() * 1000 / RATE
                if (denoise) denoiseDecodedAudio(app, pcm, cancellation)
                val decodeMs = SystemClock.elapsedRealtime() - decodeStarted
                val offset = range?.startMs?.coerceAtLeast(0L) ?: 0L
                val raw = mutableListOf<TranscriptSegment>()
                val partial = StringBuilder()
                var nextPercent = 0
                onMetrics(TranscriptionMetrics(audioDurationMs = duration, decodeMs = decodeMs, recognitionInProgress = false))
                synchronized(lock) {
                    checkCancellation(cancellation)
                    val cold = model == 0L
                    val beforeLoad = if (cold) processMemory(app).pssMb else 0
                    val startedLoad = SystemClock.elapsedRealtime()
                    val handle = requireModel(cancellation)
                    val loadMs = if (cold) SystemClock.elapsedRealtime() - startedLoad else 0
                    val modelPss = processMemory(app).pssMb
                    val begin = SystemClock.elapsedRealtime()
                    fun metrics(running: Boolean) = TranscriptionMetrics(
                        audioDurationMs = duration, decodeMs = decodeMs,
                        inferenceMs = SystemClock.elapsedRealtime() - begin,
                        modelLoadMs = loadMs, modelPssMb = modelPss,
                        modelMemoryDeltaMb = if (cold) (modelPss - beforeLoad).coerceAtLeast(0) else 0,
                        recognitionInProgress = running
                    )
                    onMetrics(metrics(true))
                    try {
                        var start = 0
                        while (start < pcm.sampleCount) {
                            checkCancellation(cancellation)
                            val end = endOfWindow(pcm.samples, start, pcm.sampleCount)
                            val window = pcm.samples.duplicate()
                            window.position(start * Float.SIZE_BYTES)
                            window.limit(end * Float.SIZE_BYTES)
                            val slice = window.slice()
                            val baseMs = offset + start.toLong() * 1000 / RATE
                            val windowSamples = end - start
                            val (segments, _) = recognize(handle, slice, windowSamples, effectiveLanguage, cancellation, baseMs,
                                onProgress = { progress ->
                                    val percent = ((start + windowSamples * progress).toDouble() * 100 / pcm.sampleCount)
                                        .toInt().coerceIn(0, 99)
                                    if (percent >= nextPercent) {
                                        onProgress(percent)
                                        onMetrics(metrics(true))
                                        nextPercent = percent + 1
                                    }
                                },
                                onSegment = { segment ->
                                    if (partial.isNotEmpty()) partial.append(' ')
                                    partial.append(segment.text)
                                    onPartial(partial.toString())
                                }
                            )
                            raw += segments
                            start = end
                        }
                        onProgress(100)
                    } finally {
                        onMetrics(metrics(false))
                    }
                }
                return finishSegments(raw) { Dictionary.applyReplacements(app, it) }
            }
        } finally {
            runCatching { audio.close() }
        }
    }

    // The Rust API copies the whole window and scans it for speech before returning. Keep that
    // memory and the time to reach a cancellation point bounded on 32-bit phones. In a long file,
    // choose the quietest short interval around each boundary rather than always cutting a word.
    private fun endOfWindow(pcm: ByteBuffer, start: Int, total: Int): Int {
        val cut = start + MAX_WINDOW
        if (cut >= total) return total
        val samples = pcm.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer()
        val step = RATE / 50
        var best = cut
        var bestEnergy = Double.POSITIVE_INFINITY
        for (candidate in (cut - RATE / 2)..minOf(total - step, cut + RATE / 2) step step) {
            var energy = 0.0
            for (i in candidate - step / 2 until candidate + step / 2) {
                val s = samples[i].toDouble()
                energy += s * s
            }
            if (energy < bestEnergy || (energy == bestEnergy && kotlin.math.abs(candidate - cut) < kotlin.math.abs(best - cut))) {
                best = candidate
                bestEnergy = energy
            }
        }
        return best
    }

    private fun recognize(
        handle: Long, samples: ByteBuffer, count: Int, language: String?, cancellation: CancellationToken,
        offsetMs: Long, onProgress: (Float) -> Unit, onSegment: (TranscriptSegment) -> Unit = {}
    ): Pair<List<TranscriptSegment>, String?> {
        checkCancellation(cancellation)
        val requested = language?.lowercase()?.substringBefore('-')?.takeIf { it in TinyAsrAssets.languages }
        val reader = TinyAsrNative.open(handle, samples, count, requested)
        check(reader != 0L) { "Could not start tinyasr recognition" }
        try {
            // The native API ignores unknown codes. Verify the selected language rather than
            // silently accepting a different one if the model and catalog ever disagree.
            if (requested != null) {
                check(TinyAsrNative.language(reader) == requested) { "TinyASR could not select $requested" }
            }
            val output = mutableListOf<TranscriptSegment>()
            while (true) {
                checkCancellation(cancellation)
                val next = TinyAsrNative.next(reader) ?: break
                checkCancellation(cancellation)
                val words = JSONArray(next.decodeToString())
                val maxMs = count.toLong() * 1000 / RATE
                val timed = ArrayList<TranscriptWord>(words.length())
                val text = StringBuilder()
                for (i in 0 until words.length()) {
                    val word = words.getJSONObject(i)
                    val token = word.getString("text").trim()
                    if (token.isEmpty()) continue
                    val start = (word.getDouble("start") * 1000).roundToLong().coerceIn(0L, maxMs)
                    val end = (word.getDouble("end") * 1000).roundToLong().coerceIn(start, maxMs)
                    timed += TranscriptWord(offsetMs + start, offsetMs + end, token)
                    if (text.isNotEmpty() && !word.optBoolean("join")) text.append(' ')
                    text.append(token)
                }
                if (timed.isNotEmpty()) {
                    val segment = TranscriptSegment(timed.first().startMs, timed.last().endMs, text.toString(), words = timed)
                    output += segment
                    onSegment(segment)
                }
                onProgress(TinyAsrNative.progress(reader).coerceIn(0f, 1f))
            }
            checkCancellation(cancellation)
            return output to TinyAsrNative.language(reader)
        } finally {
            TinyAsrNative.close(reader)
        }
    }

    fun verifySample(): String {
        val samples = app.assets.open("jfk.wav").use { WavDecoder.decode(it) }
        val cancellation = CancellationToken()
        return synchronized(lock) {
            val handle = requireModel(cancellation)
            val (segments, _) = recognize(handle, pcmBuffer(samples), samples.size, "en", cancellation, 0L, {})
            segments.joinToString(" ") { it.text }
        }
    }

    private fun requireModel(cancellation: CancellationToken): Long {
        checkCancellation(cancellation)
        if (model != 0L) return model
        val weights = TinyAsrAssets.weights
        val vad = TinyAsrAssets.vad
        val weightsFile = TinyAsrAssets.file(app, weights)
        val vadFile = TinyAsrAssets.file(app, vad)
        try {
            if (!TinyAsrAssets.verify(weightsFile, weights) { cancellation.isCancelled } ||
                !TinyAsrAssets.verify(vadFile, vad) { cancellation.isCancelled }
            ) {
                throw ModelNotAvailableException("Download tinyasr model again")
            }
        } catch (_: ModelManager.CancelledDownloadException) {
            throw CancelledException()
        }
        checkCancellation(cancellation)
        model = TinyAsrNative.load(
            weightsFile.absolutePath, weights.unpackedBytes, vadFile.absolutePath, vad.unpackedBytes,
            CpuConfig.preferredThreadCount.coerceIn(1, 4)
        )
        check(model != 0L) { "Could not load tinyasr model" }
        return model
    }

    override fun releaseModel() = synchronized(lock) {
        if (model != 0L) {
            TinyAsrNative.free(model)
            model = 0L
        }
    }

    override fun capabilities() = TranscriberCapabilities().apply {
        contractVersion = TranscriptionEngine.CONTRACT_VERSION
        engineId = "tinyasr"
        engineVersion = "3"
        val restriction = ModelManager.tinyAsrLanguage(app)
        supportedLanguages = if (restriction == TinyAsrLanguage.Invalid) emptyArray()
            else restriction.code?.let { arrayOf(it) } ?: TinyAsrAssets.languages.toTypedArray()
        autoDetectLanguage = restriction == TinyAsrLanguage.Auto
        cancellable = true
        modelReady = TinyAsrAssets.ready(app)
        streaming = true
    }

    private fun checkCancellation(token: CancellationToken) {
        if (token.isCancelled) throw CancelledException()
    }

    private companion object {
        const val RATE = 16_000
        const val MAX_WINDOW = 90 * RATE
    }
}
