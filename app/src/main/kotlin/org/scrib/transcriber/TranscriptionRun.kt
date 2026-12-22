package org.scrib.transcriber

import android.content.Context
import android.net.Uri
import android.os.SystemClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.isActive
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch

enum class TranscriptionRunResult {
    SUCCESS,
    FAILED,
    CANCELLED,
    REJECTED
}

// A run outlives the screen that started it. The work sits on a process-wide scope rather than in
// the view model, so leaving the app neither cancels it nor drops the text already recognised, and
// the foreground service alongside keeps the process off the low-memory killer's list — an hour of
// audio is hundreds of megabytes of native buffers, which is what the system reclaims first.
object TranscriptionRun {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _state = MutableStateFlow<TranscribeUi?>(null)
    val state: StateFlow<TranscribeUi?> = _state

    private val _historyUpdates = MutableStateFlow(0L)
    val historyUpdates: StateFlow<Long> = _historyUpdates

    @Volatile
    private var token: CancellationToken? = null

    @Volatile
    private var liveRecording = false

    val running: Boolean get() = token != null || liveRecording

    internal fun reserveLiveRecording(): Boolean = synchronized(this) {
        if (running || BenchmarkBatchGate.isActive) return@synchronized false
        liveRecording = true
        true
    }

    internal fun releaseLiveRecording() {
        synchronized(this) { liveRecording = false }
    }

    private val batchQueue = ArrayDeque<BatchItem>()
    private var batchPosition = 0
    private var batchTotal = 0
    private var batchId = 0L

    // A recording has no place in the user's storage to point the save dialog at, and its file is
    // the app's own — hence source stays null there and onFinished cleans the file up.
    fun start(
        context: Context,
        uri: Uri,
        name: String,
        source: Uri?,
        onFinished: () -> Unit = {},
        range: AudioRange? = null
    ): Boolean = startInternal(context, uri, name, source, { onFinished() }, persistTranscript = true, allowBatch = false, range = range)

    fun startEphemeral(
        context: Context,
        uri: Uri,
        name: String,
        source: Uri?,
        range: AudioRange? = null
    ): Boolean =
        startInternal(context, uri, name, source, onFinished = {}, persistTranscript = false, allowBatch = false, ephemeral = true, range = range)

    // A range belongs to one file, so only the first item of a batch can carry one; the rest
    // transcribe whole.
    fun startFiles(
        context: Context,
        items: List<Pair<Uri, String>>,
        range: AudioRange? = null,
        denoise: Boolean = false
    ): Boolean {
        if (items.isEmpty()) return false
        val id: Long
        synchronized(this) {
            if (running || BenchmarkBatchGate.isActive) return false
            batchQueue.clear()
            items.drop(1).forEach { batchQueue.addLast(BatchItem(it.first, it.second, denoise = denoise)) }
            batchPosition = 0
            batchTotal = items.size
            id = ++batchId
        }
        val first = items.first()
        val started = startInternal(
            context, first.first, first.second, first.first,
            onFinished = {}, persistTranscript = true, allowBatch = false,
            batchIndex = 0, batchTotal = items.size, batchId = id, range = range, denoise = denoise
        )
        if (!started) {
            synchronized(this) {
                batchQueue.clear()
                batchTotal = 0
            }
        }
        return started
    }

    fun startForBenchmark(
        context: Context,
        uri: Uri,
        name: String,
        source: Uri?,
        onFinished: (TranscriptionRunResult) -> Unit
    ): Boolean = startInternal(
        context,
        uri,
        name,
        source,
        onFinished,
        persistTranscript = false,
        allowBatch = true
    )

    private fun startInternal(
        context: Context,
        uri: Uri,
        name: String,
        source: Uri?,
        onFinished: (TranscriptionRunResult) -> Unit,
        persistTranscript: Boolean,
        allowBatch: Boolean,
        ephemeral: Boolean = false,
        batchIndex: Int = 0,
        batchTotal: Int = 0,
        batchId: Long = 0,
        range: AudioRange? = null,
        denoise: Boolean = false
    ): Boolean {
        val app = context.applicationContext
        val cancellation = CancellationToken()
        synchronized(this) {
            if (running ||
                (BenchmarkBatchGate.isActive && !allowBatch)) {
                return false
            }
            token = cancellation
        }
        val modelName = ModelManager.activeDisplayName(app)
        if (persistTranscript) TranscriptStore.clear(app)
        _state.value = TranscribeUi(
            fileName = name,
            text = "",
            running = true,
            error = null,
            sourceUri = source,
            modelName = modelName,
            batchIndex = batchIndex,
            batchTotal = batchTotal,
            range = range,
            startedAtElapsedMs = SystemClock.elapsedRealtime(),
            usesEndpoint = BuildConfig.ENDPOINTS_ONLY || EndpointPlugins.plugin?.isActive(app) == true
        )
        StateLog.log(
            "run started: file=$name model=$modelName${if (ephemeral) " (ephemeral)" else ""}" +
                (range?.let { " range=${it.startMs}-${it.endMs}ms" } ?: "")
        )
        TranscriptionForegroundService.start(app)
        scope.launch {
            val eta = EtaClock()
            val liveStats = ModelManager.liveStats(app)
            val initialMemory = processMemory(app)
            val startedAt = SystemClock.elapsedRealtime()
            var audioDurationMs = 0L
            var decodeMs = 0L
            var modelLoadMs = 0L
            var modelPssMb = 0
            var modelMemoryDeltaMb = 0
            val recognition = RecognitionTiming()
            var peakPssMb = initialMemory.pssMb
            var currentPssMb = initialMemory.pssMb
            var freeRamMb = initialMemory.freeRamMb
            val metricsLock = Any()

            fun currentMetrics(): TranscriptionMetrics = synchronized(metricsLock) {
                val now = SystemClock.elapsedRealtime()
                val memory = processMemory(app)
                currentPssMb = memory.pssMb
                freeRamMb = memory.freeRamMb
                peakPssMb = maxOf(peakPssMb, currentPssMb)

                TranscriptionMetrics(
                    audioDurationMs = audioDurationMs,
                    decodeMs = decodeMs,
                    inferenceMs = recognition.durationAt(now),
                    modelLoadMs = modelLoadMs,
                    modelPssMb = modelPssMb,
                    modelMemoryDeltaMb = modelMemoryDeltaMb,
                    totalMs = now - startedAt,
                    pssMb = currentPssMb,
                    peakPssMb = peakPssMb,
                    freeRamMb = freeRamMb
                )
            }

            fun publishMetrics() {
                val metrics = currentMetrics()
                _state.update { it?.copy(metrics = metrics) }
            }

            // Sampling every tick is what makes the figures live, and it is the only thing in the run
            // that reaches outside the process. With the setting off the run keeps its timings and
            // takes a single reading when it ends, so the result and the history still have numbers.
            val metricsJob = if (liveStats) launch {
                while (isActive) {
                    publishMetrics()
                    delay(METRICS_INTERVAL_MS)
                }
            } else {
                null
            }
            var result = TranscriptionRunResult.FAILED
            var nextMilestone = 25
            try {
                val pfd = app.contentResolver.openFileDescriptor(uri, "r")
                    ?: throw RuntimeException(app.getString(R.string.transcribe_cant_open))
                val decoded = TranscriptionEngine.get(app).transcribeToSegments(
                    pfd, ModelManager.language(app), cancellation,
                    // Percent and ETA are cheap state writes. The figures are not re-read here: the
                    // ticker above already republishes them twice a second, and sampling the process
                    // once per progress tick doubles that cost for nothing a person can see.
                    onProgress = { pct ->
                        val left = eta.mark(pct)
                        _state.update { it?.copy(percent = pct, etaMs = left) }
                        if (pct >= nextMilestone) {
                            nextMilestone += 25
                            StateLog.log("run $pct%: file=$name")
                        }
                    },
                    onPartial = { partial -> _state.update { it?.copy(text = partial) } },
                    onMetrics = { metrics ->
                        var audioJustPrepared = false
                        synchronized(metricsLock) {
                            if (metrics.audioDurationMs > 0L) {
                                audioJustPrepared = audioDurationMs == 0L
                                audioDurationMs = metrics.audioDurationMs
                            }
                            if (metrics.decodeMs > 0L) {
                                decodeMs = metrics.decodeMs
                            }
                            recognition.update(metrics, SystemClock.elapsedRealtime())
                            if (metrics.modelLoadMs > 0L) {
                                modelLoadMs = metrics.modelLoadMs
                            }
                            if (metrics.modelPssMb > 0) {
                                modelPssMb = metrics.modelPssMb
                            }
                            if (metrics.modelMemoryDeltaMb > 0) {
                                modelMemoryDeltaMb = metrics.modelMemoryDeltaMb
                            }
                        }
                        if (audioJustPrepared) {
                            // The phase transition does not depend on the optional live sampler.
                            _state.update { it?.copy(audioPrepared = true) }
                        }
                    },
                    range = range,
                    denoise = denoise
                )
                // An engine that honors the range never reports outside it; the filter is the net
                // for engines that ignore the range — correct output, wasted compute.
                val segments = if (range == null) decoded else decoded.filter { it.overlapsRange(range) }
                val text = segments.format(TranscriptFormat.TXT)
                if (cancellation.isCancelled) {
                    _state.value = null
                    result = TranscriptionRunResult.CANCELLED
                    StateLog.log("run cancelled: file=$name")
                } else {
                    // Keep the result non-dismissible until its persistent copies are ready.
                    // Dismissing a completed dialog must not discard its History entry or let
                    // the worker recreate the just-dismissed last-transcript mirror.
                    metricsJob?.cancelAndJoin()
                    val settled = processMemory(app)
                    synchronized(metricsLock) {
                        modelPssMb = settled.pssMb
                        modelMemoryDeltaMb = maxOf(0, settled.pssMb - initialMemory.pssMb)
                    }
                    val completed = _state.value?.copy(
                        text = text.ifBlank { app.getString(R.string.transcribe_no_speech) },
                        segments = segments, running = false, percent = 100, etaMs = null,
                        metrics = currentMetrics()
                    )
                    if (completed == null || cancellation.isCancelled) {
                        _state.value = null
                        result = TranscriptionRunResult.CANCELLED
                    } else {
                        val saved = if (persistTranscript && segments.isNotEmpty()) {
                            TranscriptStore.save(app, completed)
                            TranscriptHistory.save(app, completed)
                        } else {
                            null
                        }
                        val published = synchronized(this@TranscriptionRun) {
                            !cancellation.isCancelled && _state.updateAndGet { current ->
                                current?.let { completed.copy(format = it.format) }
                            } != null
                        }
                        if (!published) {
                            if (persistTranscript) TranscriptStore.clear(app)
                            saved?.let { TranscriptHistory.delete(app, it.id) }
                            _state.value = null
                            result = TranscriptionRunResult.CANCELLED
                        } else {
                            if (saved != null) _historyUpdates.value += 1
                            result = TranscriptionRunResult.SUCCESS
                            StateLog.log("run done: file=$name text=${text.take(120)}")
                            if (!ephemeral) {
                                BenchmarkStore.record(
                                    app,
                                    BenchmarkRun(
                                        timestampMs = System.currentTimeMillis(),
                                        modelName = modelName,
                                        fileName = name,
                                        metrics = completed.metrics
                                    )
                                )
                            }
                        }
                    }
                }
            } catch (e: DecodeStoppedException) {
                if (cancellation.isCancelled) {
                    _state.value = null
                    result = TranscriptionRunResult.CANCELLED
                    StateLog.log("run cancelled: file=$name")
                } else {
                    result = TranscriptionRunResult.FAILED
                    val message = if (e.totalMs > 0L) {
                        app.getString(R.string.transcribe_decode_stopped, elapsedOf(e.decodedMs), elapsedOf(e.totalMs))
                    } else {
                        app.getString(R.string.transcribe_decode_stopped_unknown, elapsedOf(e.decodedMs))
                    }
                    _state.update {
                        it?.copy(running = false, etaMs = null, error = message)
                    }
                    publishMetrics()
                    StateLog.log("run failed: file=$name error=$message")
                }
            } catch (e: Throwable) {
                if (cancellation.isCancelled) {
                    _state.value = null
                    result = TranscriptionRunResult.CANCELLED
                    StateLog.log("run cancelled: file=$name")
                } else {
                    result = TranscriptionRunResult.FAILED
                    _state.update {
                        it?.copy(
                            running = false, etaMs = null,
                            error = e.message ?: app.getString(R.string.transcribe_failed)
                        )
                    }
                    publishMetrics()
                    StateLog.log("run failed: file=$name error=${e.message}")
                }
            } finally {
                metricsJob?.cancelAndJoin()
                synchronized(this@TranscriptionRun) {
                    if (token === cancellation) token = null
                }
                onFinished(result)
                if (persistTranscript) chainBatch(app, batchId, result)
            }
        }
        return true
    }

    private fun chainBatch(context: Context, id: Long, last: TranscriptionRunResult) {
        synchronized(this) {
            if (id != batchId) {
                return
            }
            val next = if (last == TranscriptionRunResult.CANCELLED) null else batchQueue.removeFirstOrNull()
            if (next == null) {
                batchQueue.clear()
                batchTotal = 0
                return
            }
            batchPosition += 1
            startInternal(
                context, next.uri, next.name, next.uri,
                onFinished = {}, persistTranscript = true, allowBatch = false,
                batchIndex = batchPosition, batchTotal = batchTotal, batchId = id,
                range = next.range, denoise = next.denoise
            )
        }
    }

    internal fun publishLiveRecording(context: Context, result: TranscribeUi, keep: Boolean) {
        _state.value = result
        if (keep) {
            TranscriptStore.save(context, result)
            TranscriptHistory.save(context, result)
            _historyUpdates.value += 1
        } else {
            TranscriptStore.clear(context)
        }
    }

    fun restore(context: Context) {
        if (token != null || _state.value != null) {
            return
        }
        TranscriptStore.load(context.applicationContext)?.let { _state.value = it }
    }

    fun cancel(context: Context) {
        synchronized(this) {
            token?.cancel()
            batchQueue.clear()
            batchTotal = 0
        }
        TranscriptStore.clear(context.applicationContext)
        _state.value = null
    }

    fun cancelForBenchmark() {
        token?.cancel()
        _state.value = null
    }

    fun dismiss(context: Context) {
        TranscriptStore.clear(context.applicationContext)
        _state.value = null
    }

    fun clearState() {
        _state.value = null
    }

    fun setFormat(format: TranscriptFormat) {
        _state.update { it?.copy(format = format) }
    }
}

private const val METRICS_INTERVAL_MS = 500L

private data class BatchItem(
    val uri: Uri,
    val name: String,
    val range: AudioRange? = null,
    val denoise: Boolean = false
)

// Whisper reports how far through the audio it is, and it advances at a steady rate once the model
// is warm — so the time the run has taken to cover the percent so far carries over to what is left.
// The first report starts the clock: everything before it was decoding, at a different speed.
private class EtaClock {

    private var startedAt = 0L
    private var basePercent = -1

    fun mark(percent: Int): Long? {
        val now = SystemClock.elapsedRealtime()
        if (basePercent < 0) {
            if (percent in 0..99) {
                startedAt = now
                basePercent = percent
            }
            return null
        }
        val covered = percent - basePercent
        val elapsed = now - startedAt
        if (covered <= 0 || percent >= 100 || elapsed < SETTLE_MS) {
            return null
        }
        return elapsed * (100 - percent) / covered
    }

    private companion object {
        // Too early on, one slow window skews the estimate into the absurd.
        const val SETTLE_MS = 4000L
    }
}
