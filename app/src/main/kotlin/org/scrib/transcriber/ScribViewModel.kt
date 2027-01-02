package org.scrib.transcriber

import android.Manifest
import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.widget.Toast
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class RowState { NotDownloaded, Downloading, Installed, Active, Failed }

data class ModelRow(
    val id: String,
    val name: String,
    val badge: String,
    val multilingual: Boolean,
    val sizeMb: Int,
    val tier: Int,
    val recommended: Boolean,
    val custom: Boolean,
    val state: RowState,
    val progress: Int,
    val pinned: Boolean = false
)

data class ScribUiState(
    val firstRun: Boolean,
    val activeName: String?,
    val standard: List<ModelRow>,
    val sherpaRows: List<ModelRow>,
    val sherpaBusy: Boolean,
    val custom: List<ModelRow>,
    val statusMsg: String,
    val statusError: Boolean,
    val skipSilence: Boolean,
    val vadSupported: Boolean,
    val liveStats: Boolean,
    val transcribeAfterStop: Boolean,
    val pauseMediaOnRecording: Boolean,
    val keyboardStats: Boolean,
    val keyboardAutoListen: Boolean,
    val keyboardKeepOpen: Boolean,
    val keyboardDeleteWords: Boolean,
    val keyboardSelectFinal: Boolean,
    val keyboardHeight: KeyboardHeight,
    val keyboardUsage: ModelManager.KeyboardUsage,
    val keyboardLayouts: KeyboardLayoutSettings,
    // Progress of the one-off VAD model download, or -1 when nothing is being fetched.
    val vadProgress: Int,
    val dictionaryEnabled: Boolean,
    val benchmarkRuns: List<BenchmarkRun>,
    val benchmarkBatch: BenchmarkBatchState,
    val benchmarkModelCount: Int,
    val history: List<TranscriptHistory.Entry>,
    val pinnedIds: Set<String>,
    val remoteHost: String?,
    val tinyAsrLanguage: TinyAsrLanguage = TinyAsrLanguage.Auto,
    val tinyAsrModelName: String = TinyAsrAssets.MODEL_NAME
)

// A take in progress: how long it has been running and the recent microphone levels the meter
// draws, newest last.
data class RecordingUi(
    val elapsedMs: Long,
    val levels: List<Float>,
    val text: String = "",
    val finishing: Boolean = false,
    val live: Boolean = false,
    val paused: Boolean = false,
    val resuming: Boolean = false
)

data class TranscribeUi(
    val fileName: String,
    val text: String,
    val running: Boolean,
    val error: String?,
    val sourceUri: Uri? = null,
    val modelName: String? = null,
    val metrics: TranscriptionMetrics = TranscriptionMetrics(),
    val segments: List<TranscriptSegment> = emptyList(),
    val format: TranscriptFormat = TranscriptFormat.TXT,
    // How far whisper is through the audio, or -1 while the file is still being decoded.
    val percent: Int = -1,
    val etaMs: Long? = null,
    val batchIndex: Int = 0,
    val batchTotal: Int = 0,
    // The stretch of the file this run covers, or null for the whole recording.
    val range: AudioRange? = null,
    val startedAtElapsedMs: Long? = null,
    val usesEndpoint: Boolean = false,
    val audioPrepared: Boolean = false
) {
    // The completed plain text is authoritative: timed recording callbacks trim segments,
    // so rejoining them can lose spaces. Only timed exports need segment formatting.
    val formatted: String get() =
        if (format == TranscriptFormat.TXT || segments.isEmpty()) text else segments.format(format)
}

class ScribViewModel(app: Application) : AndroidViewModel(app) {

    private val downloads get() = ModelDownloads.state.value.active
    private val failed get() = ModelDownloads.state.value.failed
    private val vadPct get() = ModelDownloads.state.value.vadPercent

    @Volatile private var statusMsg = ""
    @Volatile private var statusError = false
    @Volatile private var benchmarkBatch = BenchmarkBatchState()
    private var keyboardLayouts: KeyboardLayoutSettings? = null

    @Volatile private var sherpaBusy = false

    private val ctx get() = getApplication<Application>()
    private fun str(id: Int, vararg args: Any): String = ctx.getString(id, *args)

    private val _state = MutableStateFlow(build())
    val state: StateFlow<ScribUiState> = _state

    init {
        viewModelScope.launch {
            var status: ModelDownloads.Status? = null
            ModelDownloads.state.collect { snapshot ->
                if (snapshot.status !== status) {
                    status = snapshot.status
                    snapshot.status?.let {
                        statusMsg = it.message
                        statusError = it.error
                    }
                }
                push()
            }
        }
    }

    private fun push() { _state.value = build() }

    private fun build(): ScribUiState {
        val installed = if (BuildConfig.LOCAL_MODELS) {
            ModelManager.installedFileNames(ctx).toHashSet()
        } else {
            emptySet()
        }
        val active = ModelManager.activeFileName(ctx)
        val pinnedIds = ModelManager.pinnedModels(ctx)
        fun stateOf(f: String): RowState = when {
            downloads.containsKey(f) -> RowState.Downloading
            failed.contains(f) -> RowState.Failed
            installed.contains(f) -> if (f == active) RowState.Active else RowState.Installed
            else -> RowState.NotDownloaded
        }
        val standard = if (!BuildConfig.LOCAL_MODELS) emptyList() else ModelCatalog.MODELS.map { m ->
            ModelRow(
                id = m.fileName, name = m.displayName,
                badge = listOfNotNull(
                    str(if (m.multilingual) R.string.badge_multilingual else R.string.badge_english_only),
                    m.license
                ).joinToString(" · "),
                multilingual = m.multilingual,
                sizeMb = (m.approxBytes / 1_000_000).toInt(), tier = m.tier,
                recommended = m.recommended, custom = false,
                state = stateOf(m.fileName), progress = downloads[m.fileName]?.percent ?: 0,
                pinned = m.fileName in pinnedIds
            )
        }
        val customFiles = LinkedHashSet<String>()
        if (BuildConfig.LOCAL_MODELS) {
            customFiles.addAll(ModelManager.installedCustomFileNames(ctx))
            downloads.forEach { (f, p) -> if (p.model?.custom == true) customFiles.add(f) }
        }
        val custom = customFiles.map { f ->
            val multi = !ModelCatalog.isEnglishOnly(f)
            ModelRow(
                id = f, name = f.removePrefix("ggml-").removeSuffix(".bin").removeSuffix(".gguf"),
                badge = str(if (multi) R.string.badge_multilingual else R.string.badge_english_only),
                multilingual = multi, sizeMb = 0,
                tier = downloads[f]?.model?.tier ?: 3, recommended = false, custom = true,
                state = stateOf(f), progress = downloads[f]?.percent ?: 0,
                pinned = f in pinnedIds
            )
        }.toMutableList()
        ModelManager.externalModel(ctx)?.let { (name, _) ->
            val id = ModelManager.EXTERNAL_PREFIX + name
            custom.add(
                0,
                ModelRow(
                    id = id, name = name, badge = str(R.string.badge_external),
                    multilingual = !ModelCatalog.isEnglishOnly(name),
                    sizeMb = (ModelManager.externalModelSize(ctx) / 1_000_000).toInt(),
                    tier = 3, recommended = false, custom = false,
                    state = if (id == active) RowState.Active else RowState.Installed, progress = 0,
                    pinned = id in pinnedIds
                )
            )
        }
        val activeFriendly = ModelManager.activeDisplayName(ctx)
        val tinyAsrModelName = TinyAsrAssets.selectedPack(active)?.modelName ?: TinyAsrAssets.MODEL_NAME
        val sherpaRows = (SherpaPlugins.plugin?.modelRows(ctx, active) ?: emptyList())
            .map { if (it.id in pinnedIds) it.copy(pinned = true) else it }
        val endpointReady = EndpointPlugins.plugin?.isActive(ctx) == true
        return ScribUiState(
            firstRun = !endpointReady && installed.isEmpty() && downloads.isEmpty() &&
                sherpaRows.isEmpty() && !sherpaBusy && ModelManager.externalModel(ctx) == null,
            activeName = activeFriendly, standard = standard, sherpaRows = sherpaRows, sherpaBusy = sherpaBusy, custom = custom,
            statusMsg = statusMsg, statusError = statusError,
            skipSilence = BuildConfig.LOCAL_MODELS && ModelManager.skipSilence(ctx), vadProgress = vadPct,
            vadSupported = BuildConfig.LOCAL_MODELS && ModelManager.activeModelUsesVad(ctx),
            liveStats = ModelManager.liveStats(ctx),
            transcribeAfterStop = ModelManager.transcribeAfterStop(ctx),
            pauseMediaOnRecording = ModelManager.pauseMediaOnRecording(ctx),
            keyboardStats = ModelManager.keyboardStats(ctx),
            keyboardAutoListen = ModelManager.keyboardAutoListen(ctx),
            keyboardKeepOpen = ModelManager.keyboardKeepOpen(ctx),
            keyboardDeleteWords = ModelManager.keyboardDeleteWords(ctx),
            keyboardSelectFinal = ModelManager.keyboardSelectFinal(ctx),
            keyboardHeight = ModelManager.keyboardHeight(ctx),
            keyboardUsage = ModelManager.keyboardUsage(ctx),
            keyboardLayouts = keyboardLayouts ?: KeyboardLayouts.settings(ctx).also { keyboardLayouts = it },
            dictionaryEnabled = Dictionary.isEnabled(ctx),
            benchmarkRuns = BenchmarkStore.load(ctx),
            benchmarkBatch = benchmarkBatch,
            benchmarkModelCount = if (BuildConfig.LOCAL_MODELS) installed.size + sherpaRows.size else 0,
            history = history(),
            pinnedIds = pinnedIds,
            tinyAsrLanguage = ModelManager.tinyAsrLanguage(ctx, tinyAsrModelName),
            tinyAsrModelName = tinyAsrModelName,
            remoteHost = EndpointPlugins.plugin
                ?.takeIf { it.isActive(ctx) }
                ?.host(ctx)
                ?.takeIf { it.isNotEmpty() }
        )
    }

    fun download(fileName: String) {
        val model = ModelCatalog.byFileName(fileName) ?: downloads[fileName]?.model ?: return
        startDownload(model)
    }

    fun importSherpa(
        displayName: String,
        modelType: String,
        languages: List<String>?,
        parts: Map<String, Uri>,
        completed: (Throwable?) -> Unit = {}
    ) {
        if (BenchmarkBatchGate.isActive) {
            completed(IllegalStateException("Benchmark is active"))
            return
        }
        val plugin = SherpaPlugins.plugin
        if (plugin == null) {
            completed(IllegalStateException("Sherpa support is unavailable"))
            return
        }
        if (sherpaBusy) {
            completed(IllegalStateException("Another model import is already running"))
            return
        }
        sherpaBusy = true
        statusMsg = ""; statusError = false
        push()
        viewModelScope.launch {
            var failure: Throwable? = null
            try {
                val id = withContext(Dispatchers.IO) {
                    plugin.importModel(ctx, displayName, modelType, languages, parts)
                }
                if (!ModelManager.hasActiveModel(ctx)) {
                    ModelManager.setActive(ctx, id)
                }
            } catch (e: Throwable) {
                failure = e
                statusMsg = e.message ?: "Sherpa import failed"
                statusError = true
            }
            sherpaBusy = false
            completed(failure)
            push()
        }
    }

    private fun startDownload(model: WhisperModel, activateOnComplete: Boolean = false, statusLabel: String? = null) {
        if (BenchmarkBatchGate.isActive) return
        ModelDownloads.model(ctx, model, activateOnComplete, statusLabel)
    }

    fun cancel(fileName: String) = ModelDownloads.cancel(fileName)

    // The setting only goes on once its detector is present, and can cancel a pending download.
    fun setSkipSilence(enabled: Boolean) {
        if (BenchmarkBatchGate.isActive) return
        if (enabled && !ModelManager.activeModelUsesVad(ctx)) return
        if (!enabled) {
            ModelDownloads.cancelVad()
            ModelManager.setSkipSilence(ctx, false)
            push()
            return
        }
        val sherpaActive = SherpaPlugins.plugin?.selectedId(ctx) != null
        val installed = if (sherpaActive) ModelManager.isSherpaVadInstalled(ctx) else ModelManager.isVadInstalled(ctx)
        if (installed) {
            ModelManager.setSkipSilence(ctx, true)
            push()
        } else {
            ModelDownloads.vad(ctx, sherpaActive)
        }
    }

    fun setLiveStats(enabled: Boolean) {
        if (BenchmarkBatchGate.isActive) return
        ModelManager.setLiveStats(ctx, enabled)
        push()
    }

    fun setTranscribeAfterStop(enabled: Boolean) {
        if (BenchmarkBatchGate.isActive) return
        ModelManager.setTranscribeAfterStop(ctx, enabled)
        push()
    }

    fun setPauseMediaOnRecording(enabled: Boolean) {
        if (BenchmarkBatchGate.isActive) return
        ModelManager.setPauseMediaOnRecording(ctx, enabled)
        push()
    }

    fun setKeyboardStats(enabled: Boolean) {
        if (BenchmarkBatchGate.isActive) return
        ModelManager.setKeyboardStats(ctx, enabled)
        push()
    }

    fun setKeyboardHeight(height: KeyboardHeight) {
        if (BenchmarkBatchGate.isActive) return
        ModelManager.setKeyboardHeight(ctx, height)
        push()
    }

    fun setKeyboardDeleteWords(enabled: Boolean) {
        if (BenchmarkBatchGate.isActive) return
        ModelManager.setKeyboardDeleteWords(ctx, enabled)
        push()
    }

    fun setKeyboardKeepOpen(enabled: Boolean) {
        if (BenchmarkBatchGate.isActive) return
        ModelManager.setKeyboardKeepOpen(ctx, enabled)
        push()
    }

    fun setKeyboardSelectFinal(enabled: Boolean) {
        if (BenchmarkBatchGate.isActive) return
        ModelManager.setKeyboardSelectFinal(ctx, enabled)
        push()
    }

    fun setKeyboardAutoListen(enabled: Boolean) {
        if (BenchmarkBatchGate.isActive) return
        ModelManager.setKeyboardAutoListen(ctx, enabled)
        push()
    }

    fun activate(fileName: String) {
        if (BenchmarkBatchGate.isActive) return
        ModelManager.setActive(ctx, fileName)
        releaseSwitchedAwayModel()
        statusMsg = ""; statusError = false
        push()
        StateLog.log("model active: $fileName")
    }

    fun togglePinned(fileName: String) {
        ModelManager.togglePinned(ctx, fileName)
        push()
    }

    // Releasing blocks behind a running transcription, so it cannot happen on the main thread.
    private fun releaseSwitchedAwayModel() {
        viewModelScope.launch(Dispatchers.IO) { TranscriptionEngine.releaseAll(ctx) }
    }

    fun setKeyboardLayouts(enabled: Boolean, keys: List<String>, customKeys: List<String>) {
        KeyboardLayouts.save(ctx, enabled, keys, customKeys)
        keyboardLayouts = KeyboardLayouts.settings(ctx)
        push()
    }

    fun setTinyAsrLanguage(modelName: String, language: TinyAsrLanguage) {
        if (!BuildConfig.TINY_ASR || BenchmarkBatchGate.isActive) return
        ModelManager.setTinyAsrLanguage(ctx, modelName, language)
        push()
    }

    fun setupForLanguage(language: LanguageOption?) {
        if (BenchmarkBatchGate.isActive) return
        if (language == null) {
            ModelManager.clearLanguage(ctx)
            statusMsg = str(R.string.status_lang_auto)
            statusError = false
            push()
            return
        }
        val f = language.recommendedFileName
        val model = ModelCatalog.byFileName(f) ?: return
        ModelManager.setLanguage(ctx, language.code)
        val langName = str(language.nameRes)
        if (ModelManager.installedFileNames(ctx).contains(f)) {
            ModelManager.setActive(ctx, f)
            releaseSwitchedAwayModel()
            statusMsg = str(R.string.status_lang_ready_active, langName, model.displayName)
            statusError = false
            push()
        } else {
            startDownload(
                model, activateOnComplete = true,
                statusLabel = str(R.string.status_lang_downloading, langName, model.displayName)
            )
        }
    }

    fun delete(fileName: String) {
        if (BenchmarkBatchGate.isActive) return
        if (SherpaPlugins.plugin?.deleteModel(ctx, fileName) == true) {
            push()
            return
        }
        ModelManager.delete(ctx, fileName)
        ModelDownloads.clearFailure(fileName)
        push()
    }

    fun refresh() {
        keyboardLayouts = KeyboardLayouts.settings(ctx)
        push()
    }

    fun addCustom(url: String) {
        if (BenchmarkBatchGate.isActive) return
        val model = try {
            ModelManager.customModelFromUrl(url)
        } catch (e: Exception) {
            statusMsg = str(R.string.status_invalid_link); statusError = true; push(); return
        }
        statusMsg = str(R.string.status_fetching_from, hostOf(model.url))
        statusError = false
        startDownload(model)
    }

    fun importModel(uri: Uri, suggestedName: String?) {
        if (BenchmarkBatchGate.isActive) return
        statusMsg = str(R.string.status_importing); statusError = false; push()
        viewModelScope.launch {
            try {
                val name = withContext(Dispatchers.IO) {
                    val imported = ModelManager.importFromUri(ctx, uri, suggestedName)
                    // An existing take can finish using the old inode. Future takes should
                    // not keep the previously loaded weights after replacing the active file.
                    if (ModelManager.activeFileName(ctx) == imported) TranscriptionEngine.releaseAll(ctx)
                    imported
                }
                statusMsg = str(R.string.status_imported, name); statusError = false
            } catch (e: Throwable) {
                statusMsg = str(R.string.status_import_failed, e.message ?: ""); statusError = true
            }
            push()
        }
    }

    fun importExternalModel(uri: Uri, suggestedName: String?) {
        if (BenchmarkBatchGate.isActive) return
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { ModelManager.useSharedModel(ctx, uri, suggestedName) }
                releaseSwitchedAwayModel()
                statusMsg = if (result.inPlace) {
                    str(R.string.status_external_active, result.name)
                } else {
                    str(R.string.status_imported, result.name)
                }
                statusError = false
            } catch (e: Throwable) {
                statusMsg = str(R.string.status_import_failed, e.message ?: ""); statusError = true
            }
            push()
        }
    }

    fun selfTest() {
        if (BenchmarkBatchGate.isActive) return
        SherpaPlugins.plugin?.selfTestNotice(ctx)?.let {
            statusMsg = it
            statusError = false; push(); return
        }
        val local = LocalModelsPlugins.plugin ?: return
        statusMsg = str(R.string.status_running_selftest); statusError = false; push()
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { local.selfTest(ctx) }
            statusMsg = result.message; statusError = result.failed
            push()
        }
    }

    private fun hostOf(url: String): String = try {
        Uri.parse(url).host ?: "huggingface.co"
    } catch (e: Exception) {
        "huggingface.co"
    }

    // The run itself lives outside the view model so that leaving the app cannot take it down.
    val transcription: StateFlow<TranscribeUi?> = TranscriptionRun.state

    init {
        TranscriptionRun.restore(ctx)
        viewModelScope.launch {
            BenchmarkStore.revisions.collect { push() }
        }
        viewModelScope.launch {
            BenchmarkRunner.state.collect {
                benchmarkBatch = it
                push()
            }
        }
        viewModelScope.launch {
            TranscriptionRun.historyUpdates.collect {
                historyCache = null
                push()
            }
        }
    }

    fun transcribeFiles(
        items: List<Pair<Uri, String?>>,
        range: AudioRange? = null,
        denoise: Boolean = false
    ) {
        if (items.isEmpty()) return
        TranscriptionRun.startFiles(ctx, items.map { (uri, name) -> uri to (name ?: "audio") }, range, denoise)
    }

    fun benchmarkFile(uri: Uri, displayName: String?) {
        BenchmarkRunner.start(ctx, uri, displayName ?: "audio")
    }

    fun cancelBenchmark() {
        BenchmarkRunner.cancel()
    }

    fun setTranscriptFormat(format: TranscriptFormat) {
        TranscriptionRun.setFormat(format)
    }

    fun saveTranscript(uri: Uri) {
        val text = transcription.value?.formatted ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val ok = try {
                writeText(uri, text, "wt")
                true
            } catch (e: Throwable) {
                // Some providers reject the explicit truncate mode; retry with the default one.
                try {
                    writeText(uri, text, "w")
                    true
                } catch (e2: Throwable) {
                    false
                }
            }
            withContext(Dispatchers.Main) {
                val msg = if (ok) R.string.transcript_saved else R.string.transcript_save_failed
                Toast.makeText(ctx, str(msg), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun writeText(uri: Uri, text: String, mode: String) {
        val out = ctx.contentResolver.openOutputStream(uri, mode)
            ?: throw RuntimeException("Can't open $uri")
        out.bufferedWriter().use { it.write(text) }
    }

    fun cancelTranscription() {
        TranscriptionRun.cancel(ctx)
    }

    fun dismissTranscription() {
        TranscriptionRun.dismiss(ctx)
    }

    private var historyCache: List<TranscriptHistory.Entry>? = null

    private fun history(): List<TranscriptHistory.Entry> =
        historyCache ?: TranscriptHistory.load(ctx).also { historyCache = it }

    fun deleteHistoryEntry(id: String) {
        TranscriptHistory.delete(ctx, id)
        historyCache = null
        push()
    }

    fun renameHistoryEntry(id: String, title: String) {
        TranscriptHistory.rename(ctx, id, title)
        historyCache = null
        push()
    }

    fun clearHistory() {
        TranscriptHistory.clearAll(ctx)
        historyCache = null
        push()
    }

    internal suspend fun saveReviewedCopy(source: TranscriptReviewSource, text: String): Boolean {
        val saved = withContext(Dispatchers.IO) {
            TranscriptHistory.saveReviewedCopy(ctx, source, text)
        }
        if (saved) {
            historyCache = null
            push()
        }
        return saved
    }

    fun saveHistoryEntryToFile(id: String, uri: Uri, format: TranscriptFormat) {
        val entry = history().firstOrNull { it.id == id } ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val text = entry.formatForExport(format) ?: return@launch
            val ok = try {
                writeText(uri, text, "wt")
                true
            } catch (e: Throwable) {
                try {
                    writeText(uri, text, "w")
                    true
                } catch (e2: Throwable) {
                    false
                }
            }
            withContext(Dispatchers.Main) {
                val msg = if (ok) R.string.transcript_saved else R.string.transcript_save_failed
                Toast.makeText(ctx, str(msg), Toast.LENGTH_SHORT).show()
            }
        }
    }

    private val recorder = VoiceRecorder(ctx)

    private val _recording = MutableStateFlow<RecordingUi?>(null)
    val recording: StateFlow<RecordingUi?> =
        combine(RecordingForegroundService.state, _recording) { live, file -> live ?: file }
            .stateIn(viewModelScope, SharingStarted.Eagerly, RecordingForegroundService.state.value)

    private var recordJob: Job? = null
    private var recordFile: File? = null
    private var recordClock: RecordingClock? = null

    fun startRecording() {
        if (_recording.value != null || RecordingForegroundService.state.value != null ||
            TranscriptionRun.running || BenchmarkBatchGate.isActive) return
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            toast(R.string.record_denied); return
        }
        if (RecordingForegroundService.localRecording(ctx) && !ModelManager.transcribeAfterStop(ctx)) {
            RecordingForegroundService.start(ctx)
            return
        }
        val file = File(recordingsDir(), str(R.string.record_name, stamp()) + RECORDING_EXTENSION)
        try {
            recorder.start(file)
        } catch (e: Throwable) {
            toast(R.string.record_failed); return
        }
        recordFile = file
        _recording.value = RecordingUi(0, emptyList())
        val clock = RecordingClock(SystemClock.elapsedRealtime())
        recordClock = clock
        recordJob = viewModelScope.launch {
            while (true) {
                delay(LEVEL_INTERVAL_MS)
                val current = _recording.value ?: break
                if (current.paused) continue
                _recording.value = current.copy(
                    elapsedMs = clock.elapsed(SystemClock.elapsedRealtime()),
                    levels = (current.levels + recorder.level()).takeLast(LEVEL_HISTORY)
                )
            }
        }
    }

    fun setRecordingPaused(paused: Boolean) {
        if (RecordingForegroundService.state.value != null) {
            RecordingForegroundService.setPaused(paused)
            return
        }
        val current = _recording.value ?: return
        val clock = recordClock ?: return
        if (current.paused == paused) return
        val changed = if (paused) recorder.pause() else recorder.resume()
        if (!changed) {
            toast(R.string.record_state_failed)
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (paused) clock.pause(now) else clock.resume(now)
        _recording.value = current.copy(
            paused = paused, elapsedMs = clock.elapsed(now), levels = emptyList()
        )
    }

    // Stopping hands the take straight to transcription — that is the only reason it was recorded.
    fun stopRecording() {
        if (RecordingForegroundService.state.value != null) {
            RecordingForegroundService.stop()
        } else {
            stopFileRecording()
        }
    }

    fun stopFileRecording() {
        val file = endRecording() ?: return
        if (!recorder.stop() || file.length() == 0L) {
            file.delete()
            toast(R.string.record_empty); return
        }
        TranscriptionRun.start(ctx, Uri.fromFile(file), file.nameWithoutExtension, source = null, onFinished = { file.delete() })
    }

    fun cancelRecording() {
        if (RecordingForegroundService.state.value != null) {
            RecordingForegroundService.cancel()
        } else {
            cancelFileRecording()
        }
    }

    private fun cancelFileRecording() {
        val file = endRecording() ?: return
        recorder.stop()
        file.delete()
    }

    private fun endRecording(): File? {
        recordJob?.cancel()
        recordJob = null
        recordClock = null
        _recording.value = null
        val file = recordFile
        recordFile = null
        return file
    }

    // Nothing is kept between runs: a leftover here is from a take whose process died mid-recording.
    private fun recordingsDir(): File {
        val dir = File(ctx.cacheDir, "recordings")
        dir.mkdirs()
        dir.listFiles()?.forEach { it.delete() }
        return dir
    }

    private fun stamp(): String = SimpleDateFormat(STAMP_PATTERN, Locale.ROOT).format(Date())

    // The status box sits far below the record button; a take that never started has to say so
    // where the user is looking.
    private fun toast(id: Int) = Toast.makeText(ctx, str(id), Toast.LENGTH_SHORT).show()

    override fun onCleared() {
        super.onCleared()
        cancelFileRecording()
    }

    private companion object {
        const val LEVEL_INTERVAL_MS = 100L
        const val LEVEL_HISTORY = 28
        const val RECORDING_EXTENSION = ".m4a"

        // Doubles as the name on screen and on the saved transcript, so no colon and no dot.
        const val STAMP_PATTERN = "yyyy-MM-dd HH-mm"
    }
}
