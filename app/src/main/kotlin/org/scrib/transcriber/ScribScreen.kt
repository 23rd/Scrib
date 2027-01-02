package org.scrib.transcriber

import android.os.Build
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import android.text.format.DateUtils
import android.webkit.MimeTypeMap
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.DateFormat
import java.util.Collections
import java.util.Date
import java.util.Locale
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class Actions(
    val onDownload: (String) -> Unit,
    val onCancel: (String) -> Unit,
    val onUse: (String) -> Unit,
    val onDelete: (String) -> Unit,
    val onAddUrl: (String) -> Unit,
    val onImport: (Uri, String?) -> Unit,
    val onSelfTest: () -> Unit,
    val onTogglePinned: (String) -> Unit
)

internal enum class ScribTab(val labelRes: Int, val icon: Int) {
    Home(R.string.nav_home, R.drawable.ic_tab_home),
    Record(R.string.nav_record, R.drawable.ic_tab_mic),
    File(R.string.nav_transcribe, R.drawable.ic_tab_graphic_eq),
    Keyboard(R.string.nav_keyboard, R.drawable.ic_tab_keyboard),
    Settings(R.string.nav_settings, R.drawable.ic_tab_settings)
}

@Composable
internal fun ScribScreen(
    state: ScribUiState,
    onDownload: (String) -> Unit,
    onCancel: (String) -> Unit,
    onUse: (String) -> Unit,
    onDelete: (String) -> Unit,
    onAddUrl: (String) -> Unit,
    onImport: (Uri, String?) -> Unit,
    onImportExternal: (Uri, String?) -> Unit,
    onSelfTest: () -> Unit,
    onBenchmarkFile: (Uri, String?) -> Unit,
    onCancelBenchmark: () -> Unit,
    onPickLanguage: (LanguageOption?) -> Unit,
    onTinyAsrLanguage: (String, TinyAsrLanguage) -> Unit,
    onSkipSilence: (Boolean) -> Unit,
    onLiveStats: (Boolean) -> Unit,
    onTranscribeAfterStop: (Boolean) -> Unit,
    onPauseMediaOnRecording: (Boolean) -> Unit,
    onKeyboardStats: (Boolean) -> Unit,
    onKeyboardAutoListen: (Boolean) -> Unit,
    onKeyboardKeepOpen: (Boolean) -> Unit,
    onKeyboardDeleteWords: (Boolean) -> Unit,
    onKeyboardSelectFinal: (Boolean) -> Unit,
    onKeyboardHeight: (KeyboardHeight) -> Unit,
    onConfigureKeyboardLayouts: (Boolean, List<String>, List<String>) -> Unit,
    onImportSherpa: (String, String, List<String>?, Map<String, Uri>, (Throwable?) -> Unit) -> Unit,
    sherpaPlugin: SherpaPlugin?,
    endpointPlugin: EndpointPlugin?,
    onEndpointChanged: () -> Unit,
    recording: RecordingUi?,
    onStartRecording: () -> Unit,
    onSetRecordingPaused: (Boolean) -> Unit,
    onStopRecording: () -> Unit,
    onCancelRecording: () -> Unit,
    transcription: TranscribeUi?,
    onTranscribeFiles: (List<Pair<Uri, String?>>, AudioRange?, Boolean) -> Unit,
    externalFile: Uri?,
    onExternalFileHandled: (Uri) -> Unit,
    onCancelTranscription: () -> Unit,
    onDismissTranscription: () -> Unit,
    onSaveTranscript: (Uri) -> Unit,
    onTranscriptFormat: (TranscriptFormat) -> Unit,
    onDeleteHistory: (String) -> Unit,
    onRenameHistory: (String, String) -> Unit,
    onClearHistory: () -> Unit,
    onSaveHistoryFile: (String, Uri, TranscriptFormat) -> Unit,
    onSaveReviewedCopy: suspend (TranscriptReviewSource, String) -> Boolean,
    onTogglePinned: (String) -> Unit,
    benchmarkRuns: List<BenchmarkRun>,
    onAbout: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val actions = Actions(onDownload, onCancel, onUse, onDelete, onAddUrl, onImport, onSelfTest, onTogglePinned)
    var tab by rememberSaveable { mutableStateOf(ScribTab.Home) }
    val context = LocalContext.current
    val dockPrefs = remember(context) { context.getSharedPreferences("app_navigation", android.content.Context.MODE_PRIVATE) }
    var floatingDock by remember(dockPrefs) { mutableStateOf(dockPrefs.getBoolean("floating_dock", false)) }
    val filePrefs = remember(context) { context.getSharedPreferences("file_import", Context.MODE_PRIVATE) }
    var fileDenoiseDefault by remember(filePrefs) {
        mutableStateOf(filePrefs.getBoolean("denoise_default", false))
    }
    var dockTabs by remember(dockPrefs) {
        mutableStateOf(
            DockTabs.fromStorage(
                dockPrefs.getStringSet("dock_tabs", null),
                dockPrefs.getString("dock_tab_order", null)
            )
        )
    }
    var showAdd by remember { mutableStateOf(false) }
    var showLanguages by remember { mutableStateOf(false) }
    var showSwitcher by rememberSaveable { mutableStateOf(false) }
    val switchableModels = (state.standard + state.custom + state.sherpaRows)
        .filter { it.state == RowState.Installed || it.state == RowState.Active }
    var deleteTarget by remember { mutableStateOf<String?>(null) }
    var showBenchmarks by rememberSaveable { mutableStateOf(false) }
    var openHistoryId by rememberSaveable { mutableStateOf<String?>(null) }
    var showChangelog by rememberSaveable { mutableStateOf(false) }
    var showWhatsNew by rememberSaveable { mutableStateOf(false) }

    var modelFilter by rememberSaveable { mutableStateOf(ModelCatalogFilter.All) }
    var modelsExpanded by remember { mutableStateOf(SectionState.standardModels(context)) }
    var customExpanded by remember { mutableStateOf(SectionState.customModels(context)) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImport(uri, queryDisplayName(context, uri))
    }
    val externalPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) onImportExternal(uri, queryDisplayName(context, uri))
    }
    // One file offers both whole-file transcription and optional trimming; batches stay direct.
    var rangeTarget by rememberSaveable { mutableStateOf<Uri?>(null) }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        when (uris.size) {
            0 -> Unit
            1 -> rangeTarget = uris.single()
            else -> onTranscribeFiles(uris.map { it to queryDisplayName(context, it) }, null, false)
        }
    }
    val benchmarkPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            onBenchmarkFile(uri, queryDisplayName(context, uri))
        }
    }
    // Already granted, and the contract answers without showing anything; a refusal is reported by
    // the recording attempt itself.
    val exportScope = androidx.compose.runtime.rememberCoroutineScope()
    var denoiseUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pendingSource by rememberSaveable { mutableStateOf<Uri?>(null) }
    var pendingStart by rememberSaveable { mutableStateOf<Long?>(null) }
    var pendingEnd by rememberSaveable { mutableStateOf<Long?>(null) }
    var exportToken by remember { mutableStateOf<CancellationToken?>(null) }
    var exportCancelling by remember { mutableStateOf(false) }
    var exportResult by rememberSaveable { mutableStateOf<Int?>(null) }
    val currentToken by androidx.compose.runtime.rememberUpdatedState(exportToken)
    androidx.compose.runtime.DisposableEffect(Unit) {
        onDispose { currentToken?.cancel() }
    }
    val denoisePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        denoiseUri = uri
    }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { output ->
        val source = pendingSource
        val start = pendingStart
        val end = pendingEnd
        pendingSource = null
        pendingStart = null
        pendingEnd = null
        if (source != null && output != null && exportToken == null) {
            val token = CancellationToken()
            val range = if (start != null && end != null) AudioRange(start, end) else null
            exportCancelling = false
            exportToken = token
            exportScope.launch {
                try {
                    withContext(Dispatchers.IO) { DenoiseExport.save(context, source, output, range, token) }
                    exportResult = R.string.denoise_export_success
                } catch (_: CancelledException) {
                    exportResult = R.string.denoise_export_cancelled
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    exportResult = R.string.denoise_export_failed
                } finally {
                    exportToken = null
                }
            }
        }
    }
    fun requestCleanAudio(uri: Uri, fileName: String?, range: AudioRange?) {
        if (pendingSource != null || exportToken != null) return
        val stem = fileName?.substringBeforeLast('.')?.replace('/', '_')?.take(100)?.takeIf { it.isNotBlank() }
            ?: "audio"
        pendingSource = uri
        pendingStart = range?.startMs
        pendingEnd = range?.endMs
        try {
            exportPicker.launch("$stem-clean.wav")
        } catch (_: android.content.ActivityNotFoundException) {
            pendingSource = null
            pendingStart = null
            pendingEnd = null
            exportResult = R.string.denoise_export_failed
        }
    }
    val microphone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        onStartRecording()
    }
    // Asked for at the first run, where the shade is about to become the only place the progress
    // shows. A refusal costs the notification, not the run.
    val notifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    val started = recording?.live == true || (transcription != null && !state.benchmarkBatch.running)
    LaunchedEffect(started) {
        if (started && android.os.Build.VERSION.SDK_INT >= 33) {
            notifications.launch(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    LaunchedEffect(Unit) {
        if (Changelog.shouldAnnounce(context)) {
            showWhatsNew = true
        }
    }

    LaunchedEffect(AppNav.pendingTab) {
        AppNav.takePendingTab()?.let { requested ->
            ScribTab.entries.firstOrNull { it.name.equals(requested, ignoreCase = true) }?.let { tab = it }
        }
    }

    BackHandler(tab != ScribTab.Home) { tab = ScribTab.Home }

    Column(Modifier.fillMaxSize().background(cs.background)) {
        Column(Modifier.weight(1f).statusBarsPadding()) {
            AppBar(onAbout, showAbout = tab == ScribTab.Home || tab == ScribTab.Settings)
            when (tab) {
                ScribTab.Home -> HomeTab(
                    state,
                    actions,
                    onOpenTab = { tab = it },
                    onRecord = { microphone.launch(android.Manifest.permission.RECORD_AUDIO) },
                    onPickFile = { audioPicker.launch(arrayOf("audio/*", "video/*")) },
                    onSwitchModel = if (switchableModels.size > 1) {
                        { showSwitcher = true }
                    } else {
                        null
                    }
                )
                ScribTab.Record -> RecordTab(
                    state,
                    actions,
                    onOpenTab = { tab = it },
                    onRecord = { microphone.launch(android.Manifest.permission.RECORD_AUDIO) },
                    onOpenEntry = { openHistoryId = it.id },
                    onDeleteEntry = onDeleteHistory,
                    onRenameEntry = onRenameHistory,
                    onClearHistory = onClearHistory
                )
                ScribTab.File -> FileTab(
                    state, actions,
                    onOpenTab = { tab = it },
                    onPick = { audioPicker.launch(arrayOf("audio/*", "video/*")) },
                    onClean = if (sherpaPlugin != null && exportToken == null) {
                        { denoisePicker.launch(arrayOf("audio/*", "video/*")) }
                    } else null
                )
                ScribTab.Keyboard -> KeyboardTab(state.keyboardLayouts, onConfigureKeyboardLayouts)
                ScribTab.Settings -> SettingsTab(
                    state = state,
                    actions = actions,
                    modelFilter = modelFilter,
                    onModelFilter = { modelFilter = it },
                    modelsExpanded = modelsExpanded,
                    customExpanded = customExpanded,
                    onToggleStandard = {
                        val next = !modelsExpanded
                        modelsExpanded = next
                        SectionState.setStandardModels(context, next)
                    },
                    onToggleCustom = {
                        val next = !customExpanded
                        customExpanded = next
                        SectionState.setCustomModels(context, next)
                    },
                    sherpaPlugin = sherpaPlugin,
                    endpointPlugin = endpointPlugin,
                    onEndpointChanged = onEndpointChanged,
                    onImportSherpa = onImportSherpa,
                    onPickLanguage = { showLanguages = true },
                    onTinyAsrLanguage = onTinyAsrLanguage,
                    onAddCustom = { showAdd = true },
                    onImportBin = { picker.launch(arrayOf("*/*")) },
                    onImportExternal = { externalPicker.launch(arrayOf("*/*")) },
                    onRequestDelete = { deleteTarget = it },
                    onSkipSilence = onSkipSilence,
                    onLiveStats = onLiveStats,
                    onTranscribeAfterStop = onTranscribeAfterStop,
                    onPauseMediaOnRecording = onPauseMediaOnRecording,
                    onKeyboardStats = onKeyboardStats,
                    onKeyboardAutoListen = onKeyboardAutoListen,
                    onKeyboardKeepOpen = onKeyboardKeepOpen,
                    onKeyboardDeleteWords = onKeyboardDeleteWords,
                    onKeyboardSelectFinal = onKeyboardSelectFinal,
                    onKeyboardHeight = onKeyboardHeight,
                    floatingDock = floatingDock,
                    onFloatingDock = { enabled ->
                        floatingDock = enabled
                        dockPrefs.edit().putBoolean("floating_dock", enabled).apply()
                    },
                    fileDenoiseDefault = fileDenoiseDefault,
                    onFileDenoiseDefault = { enabled ->
                        fileDenoiseDefault = enabled
                        filePrefs.edit().putBoolean("denoise_default", enabled).apply()
                    },
                    dockTabs = dockTabs,
                    onDockTabs = { tabs ->
                        dockTabs = tabs
                        dockPrefs.edit()
                            .putStringSet("dock_tabs", tabs.visible.map { it.name }.toSet())
                            .putString("dock_tab_order", tabs.storeOrder())
                            .apply()
                    },
                    onOpenDictionary = { openDictionary(context) },
                    onOpenBenchmarks = {
                        if (BenchmarkStore.isFullscreen(context)) {
                            context.startActivity(Intent(context, BenchmarkHistoryActivity::class.java))
                        } else {
                            showBenchmarks = true
                        }
                    },
                    onOpenChangelog = { showChangelog = true },
                    onSelfTest = onSelfTest,
                    onBenchmarkFile = { benchmarkPicker.launch(arrayOf("audio/*", "video/*")) },
                    onCancelBenchmark = onCancelBenchmark,
                    transcription = transcription,
                    recording = recording
                )
            }
        }
        BottomBar(tab, floatingDock, dockTabs) { tab = it }
    }

    if (showAdd) {
        AddUrlDialog(onDismiss = { showAdd = false }, onConfirm = { showAdd = false; onAddUrl(it) })
    }
    if (showLanguages) {
        LanguageDialog(onDismiss = { showLanguages = false }, onPick = { showLanguages = false; onPickLanguage(it) })
    }
    if (showSwitcher) {
        ModelSwitchDialog(
            switchableModels,
            onDismiss = { showSwitcher = false },
            onUse = { showSwitcher = false; actions.onUse(it) }
        )
    }
    if (showBenchmarks) {
        BenchmarkHistoryDialog(
            benchmarkRuns,
            onDismiss = { showBenchmarks = false },
            onOpenFullscreen = {
                showBenchmarks = false
                BenchmarkStore.setFullscreen(context, true)
                context.startActivity(Intent(context, BenchmarkHistoryActivity::class.java))
            }
        )
    }
    recording?.let { r ->
        RecordingDialog(
            r, remoteHost = state.remoteHost, onSetPaused = onSetRecordingPaused,
            onStop = onStopRecording, onCancel = onCancelRecording
        )
    }
    denoiseUri?.takeIf { pendingSource == null && exportToken == null }?.let { uri ->
        val name = remember(uri) { queryDisplayName(context, uri) }
        val clean: (AudioRange?) -> Unit = { range ->
            denoiseUri = null
            requestCleanAudio(uri, name, range)
        }
        androidx.compose.runtime.key(uri) {
            RangeDialog(
                uri = uri, fileName = name, canTranscribe = true, canDenoise = false,
                denoiseByDefault = false, cleanOnly = true,
                onDismiss = { denoiseUri = null },
                onTranscribeRange = { range, _ -> clean(range) },
                onTranscribeWhole = { clean(null) }
            )
        }
    }
    exportToken?.let { token ->
        AlertDialog(
            onDismissRequest = {},
            title = { Text(stringResource(R.string.denoise_export_working)) },
            text = { LinearProgressIndicator(Modifier.fillMaxWidth()) },
            confirmButton = {
                TactileTextButton(enabled = !exportCancelling, onClick = { exportCancelling = true; token.cancel() }) {
                    Text(stringResource(android.R.string.cancel))
                }
            }
        )
    }
    exportResult?.let { message ->
        AlertDialog(
            onDismissRequest = { exportResult = null },
            title = { Text(stringResource(message)) },
            confirmButton = {
                TactileTextButton(onClick = { exportResult = null }) { Text(stringResource(android.R.string.ok)) }
            }
        )
    }
    val currentExternal = externalFile?.takeIf {
        denoiseUri == null && pendingSource == null && exportToken == null && exportResult == null &&
            recording == null && transcription == null && !state.benchmarkBatch.running
    }
    val currentInternal = rangeTarget?.takeIf {
        denoiseUri == null && pendingSource == null && exportToken == null && exportResult == null
    }
    (currentExternal ?: currentInternal)?.let { uri ->
        val isExternal = currentExternal != null
        val target = uri to remember(uri) { queryDisplayName(context, uri) }
        val close = {
            if (isExternal) onExternalFileHandled(uri) else rangeTarget = null
        }
        androidx.compose.runtime.key(uri) {
            RangeDialog(
                uri = uri,
                fileName = target.second,
                canTranscribe = !isExternal || state.activeName != null,
                canDenoise = sherpaPlugin != null && EndpointPlugins.plugin?.isActive(context) != true,
                denoiseByDefault = fileDenoiseDefault,
                onCleanExternal = if (isExternal && sherpaPlugin != null) {
                    { range ->
                        close()
                        requestCleanAudio(uri, target.second, range)
                    }
                } else null,
                onDismiss = close,
                onTranscribeRange = { range, denoise ->
                    close()
                    onTranscribeFiles(listOf(target), range, denoise)
                },
                onTranscribeWhole = { denoise ->
                    close()
                    onTranscribeFiles(listOf(target), null, denoise)
                }
            )
        }
    }
    if (recording == null && transcription != null && !state.benchmarkBatch.running) {
        transcription?.let { t ->
        TranscriptionDialog(
            t, showStats = state.liveStats, onCancel = onCancelTranscription, onClose = onDismissTranscription,
            onSave = onSaveTranscript, onFormat = onTranscriptFormat,
            onSaveReviewedCopy = onSaveReviewedCopy
        )
        }
    }
    openHistoryId?.let { id ->
        state.history.firstOrNull { it.id == id }?.let { entry ->
            HistoryEntryDialog(
                entry,
                onClose = { openHistoryId = null },
                onSaveFile = { uri, format -> onSaveHistoryFile(id, uri, format) },
                onSaveReviewedCopy = onSaveReviewedCopy
            )
        }
    }
    deleteTarget?.let { target ->
        val context = LocalContext.current
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text(stringResource(R.string.delete_model_q)) },
            text = { Text(sherpaPlugin?.displayNameFor(context, target) ?: target.removePrefix(ModelManager.EXTERNAL_PREFIX)) },
            confirmButton = { TactileTextButton(onClick = { onDelete(target); deleteTarget = null }) { Text(stringResource(R.string.action_delete)) } },
            dismissButton = { TactileTextButton(onClick = { deleteTarget = null }) { Text(stringResource(R.string.action_cancel)) } }
        )
    }
    if (showChangelog) {
        ChangelogDialog(remember { Changelog.load(context) }, onDismiss = { showChangelog = false })
    }
    if (showWhatsNew) {
        val release = remember { Changelog.load(context).firstOrNull() }
        if (release != null) {
            WhatsNewDialog(release, onClose = {
                showWhatsNew = false
                Changelog.markAnnounced(context)
            })
        }
    }
}

@Composable
private fun HomeTab(
    state: ScribUiState,
    actions: Actions,
    onOpenTab: (ScribTab) -> Unit,
    onRecord: () -> Unit,
    onPickFile: () -> Unit,
    onSwitchModel: (() -> Unit)?
) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)
    ) {
        item {
            if (state.firstRun) {
                NudgeCard(state, actions, onOpenSettings = { onOpenTab(ScribTab.Settings) })
            } else {
                StatusCard(
                    state,
                    onOpenSettings = { onOpenTab(ScribTab.Settings) },
                    onSwitchModel = onSwitchModel
                )
            }
        }
        if (!state.firstRun) {
            item {
                ServiceCard(
                    glyph = "🎙",
                    title = stringResource(R.string.record_and_transcribe),
                    tag = "scrib/home/record"
                ) { onRecord() }
            }
            item {
                ServiceCard(
                    glyph = "📁",
                    title = stringResource(R.string.transcribe_audio_file),
                    tag = "scrib/home/pick_file"
                ) { onPickFile() }
            }
            val quick = (state.standard + state.custom + state.sherpaRows).filter { it.id in state.pinnedIds }
            if (quick.isNotEmpty()) {
                item {
                    Text(
                        stringResource(R.string.quick_access_title),
                        fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(start = 4.dp, top = 14.dp, bottom = 8.dp)
                    )
                }
                items(quick, key = { it.id }) { row ->
                    QuickModelCard(row, actions)
                }
            }
        }
    }
}

@Composable
private fun QuickModelCard(row: ModelRow, actions: Actions) {
    val cs = MaterialTheme.colorScheme
    val active = row.state == RowState.Active
    Surface(
        color = if (active) cs.primaryContainer else cs.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(if (active) 1.5.dp else 1.dp, if (active) cs.primary else Color.Transparent),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
            .clickableRow(RoundedCornerShape(16.dp)) { actions.onUse(row.id) }
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    row.name,
                    fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    color = if (active) cs.onPrimaryContainer else cs.onSurface,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                Text(
                    row.badge,
                    fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    color = if (active) cs.onPrimaryContainer.copy(alpha = 0.75f) else cs.onSurfaceVariant
                )
            }
            TactileIconButton(onClick = { actions.onTogglePinned(row.id) }) {
                Icon(
                    painterResource(R.drawable.ic_star_filled),
                    contentDescription = stringResource(R.string.quick_access_remove),
                    tint = if (active) cs.primary else cs.onSurfaceVariant,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
private fun RecordTab(
    state: ScribUiState,
    actions: Actions,
    onOpenTab: (ScribTab) -> Unit,
    onRecord: () -> Unit,
    onOpenEntry: (TranscriptHistory.Entry) -> Unit,
    onDeleteEntry: (String) -> Unit,
    onRenameEntry: (String, String) -> Unit,
    onClearHistory: () -> Unit
) {
    if (state.firstRun) {
        SingleCardColumn { NudgeCard(state, actions, onOpenSettings = { onOpenTab(ScribTab.Settings) }) }
        return
    }
    val cs = MaterialTheme.colorScheme
    var showClearConfirmation by rememberSaveable { mutableStateOf(false) }
    var renameTargetId by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)
    ) {
        item { Spacer(Modifier.height(24.dp)) }
        item { RecordButton(onRecord) }
        item {
            Text(
                recordHint(state.remoteHost),
                fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant,
                lineHeight = 17.sp
            )
        }
        if (state.history.isNotEmpty()) {
            item {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.history_section_title),
                        fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.weight(1f).padding(start = 4.dp, top = 20.dp, bottom = 8.dp)
                    )
                    TactileTextButton(onClick = { showClearConfirmation = true }) {
                        Text(
                            stringResource(R.string.history_clear_all),
                            fontSize = 13.sp, fontWeight = FontWeight.Bold, color = cs.error
                        )
                    }
                }
            }
            items(state.history, key = { it.id }) { entry ->
                HistoryRowCard(
                    entry,
                    onOpen = { onOpenEntry(entry) },
                    onRename = { renameTargetId = entry.id },
                    onDelete = { onDeleteEntry(entry.id) }
                )
            }
        }
    }
    renameTargetId?.let { id ->
        state.history.firstOrNull { it.id == id }?.let { entry ->
            RenameDialog(
                entry,
                onDismiss = { renameTargetId = null },
                onRename = { renameTargetId = null; onRenameEntry(id, it) }
            )
        }
    }
    if (showClearConfirmation) {
        AlertDialog(
            onDismissRequest = { showClearConfirmation = false },
            title = { Text(stringResource(R.string.history_clear_title)) },
            text = { Text(stringResource(R.string.history_clear_message)) },
            confirmButton = {
                TactileTextButton(onClick = { showClearConfirmation = false; onClearHistory() }) {
                    Text(stringResource(R.string.history_clear_all), color = cs.error)
                }
            },
            dismissButton = {
                TactileTextButton(onClick = { showClearConfirmation = false }) {
                    Text(stringResource(R.string.action_cancel))
                }
            }
        )
    }
}

@Composable
private fun HistoryRowCard(
    entry: TranscriptHistory.Entry,
    onOpen: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainer, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).clickableRow(RoundedCornerShape(16.dp), onOpen)
    ) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 6.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        entry.title ?: entry.fileName,
                        fontSize = 14.sp, fontWeight = FontWeight.Bold, color = cs.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        historyTimestamp(entry.savedAtMs),
                        fontSize = 12.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant
                    )
                }
                TactileTextButton(onClick = onRename) {
                    Text(
                        stringResource(R.string.history_rename),
                        fontSize = 13.sp, fontWeight = FontWeight.Bold, color = cs.onSurfaceVariant
                    )
                }
                TactileTextButton(onClick = onDelete) {
                    Text(
                        stringResource(R.string.action_delete),
                        fontSize = 13.sp, fontWeight = FontWeight.Bold, color = cs.onSurfaceVariant
                    )
                }
            }
            Text(
                entry.text,
                fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant,
                lineHeight = 17.sp, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 8.dp)
            )
        }
    }
}

@Composable
private fun RenameDialog(entry: TranscriptHistory.Entry, onDismiss: () -> Unit, onRename: (String) -> Unit) {
    var name by remember(entry.id) { mutableStateOf(entry.title ?: entry.fileName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.history_rename_title)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        },
        confirmButton = {
            TactileTextButton(onClick = { onRename(name) }) { Text(stringResource(R.string.action_save)) }
        },
        dismissButton = {
            TactileTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        }
    )
}

private fun historyTimestamp(timestampMs: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(timestampMs))

@Composable
private fun FileTab(
    state: ScribUiState,
    actions: Actions,
    onOpenTab: (ScribTab) -> Unit,
    onPick: () -> Unit,
    onClean: (() -> Unit)?
) {
    if (state.firstRun && onClean == null) {
        SingleCardColumn { NudgeCard(state, actions, onOpenSettings = { onOpenTab(ScribTab.Settings) }) }
        return
    }
    val cs = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        if (state.firstRun) {
            NudgeCard(state, actions, onOpenSettings = { onOpenTab(ScribTab.Settings) })
        } else {
            TranscribeFileButton(stringResource(R.string.transcribe_audio_file), "scrib/transcribe/pick_file", onPick)
        }
        Text(
            stringResource(R.string.transcribe_background_hint),
            fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant,
            lineHeight = 17.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        if (onClean != null) {
            Spacer(Modifier.height(18.dp))
            TranscribeFileButton(stringResource(R.string.denoise_clean_audio), "scrib/denoise/pick_file", onClean)
            Text(
                stringResource(R.string.denoise_export_format),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun KeyboardTab(
    settings: KeyboardLayoutSettings,
    onConfigureKeyboardLayouts: (Boolean, List<String>, List<String>) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    var newKey by remember { mutableStateOf("") }
    var editingKey by remember { mutableStateOf<String?>(null) }
    var editText by remember { mutableStateOf("") }
    val selectedKeys = settings.options.filter { it.selected }.map { it.key }
    val customKeys = settings.customKeys
    fun addCustomKey(value: String): Boolean {
        val cleaned = value.replace("\r", "").replace("\n", "")
        if (cleaned.isEmpty() || cleaned in customKeys || customKeys.size >= KeyboardLayouts.MAX_CUSTOM_KEYS) {
            return false
        }
        onConfigureKeyboardLayouts(
            settings.enabled,
            selectedKeys,
            listOf(cleaned.take(KeyboardLayouts.MAX_CUSTOM_KEY_LENGTH)) + customKeys
        )
        return true
    }
    fun addNewKey() {
        if (addCustomKey(newKey)) {
            newKey = ""
        }
    }
    fun renameCustomKey(from: String, to: String) {
        val value = to.replace("\r", "").replace("\n", "").take(KeyboardLayouts.MAX_CUSTOM_KEY_LENGTH)
        if (value.isEmpty() || (value in customKeys && value != from)) {
            return
        }
        onConfigureKeyboardLayouts(settings.enabled, selectedKeys, customKeys.map { if (it == from) value else it })
        editingKey = null
    }
    fun moveCustomKey(key: String, delta: Int) {
        val index = customKeys.indexOf(key)
        val to = index + delta
        if (index < 0 || to !in customKeys.indices) {
            return
        }
        onConfigureKeyboardLayouts(
            settings.enabled,
            selectedKeys,
            customKeys.toMutableList().also { Collections.swap(it, index, to) }
        )
    }
    val canAdd = newKey.isNotEmpty() && newKey !in customKeys &&
        customKeys.size < KeyboardLayouts.MAX_CUSTOM_KEYS
    val canAddSpace = KeyboardLayouts.SPACE_KEY !in customKeys &&
        customKeys.size < KeyboardLayouts.MAX_CUSTOM_KEYS
    val canAddEnter = KeyboardLayouts.ENTER_KEY !in customKeys &&
        customKeys.size < KeyboardLayouts.MAX_CUSTOM_KEYS
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 16.dp)
    ) {
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.ime_layout_buttons_show),
                    modifier = Modifier.weight(1f),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface
                )
                TactileSwitch(
                    checked = settings.enabled,
                    onCheckedChange = { onConfigureKeyboardLayouts(it, selectedKeys, customKeys) }
                )
            }
        }
        item {
            Column {
                Spacer(Modifier.height(6.dp))
                Text(
                    stringResource(R.string.ime_layout_buttons_hint),
                    fontSize = 12.5.sp,
                    color = cs.onSurfaceVariant,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(10.dp))
            }
        }
        if (settings.options.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.ime_layout_buttons_empty),
                    fontSize = 13.sp,
                    color = cs.onSurfaceVariant,
                    lineHeight = 18.sp
                )
            }
        } else {
            items(settings.options, key = { it.key }) { option ->
                val selected = selectedKeys.contains(option.key)
                val detail = buildString {
                    append(option.imeLabel)
                    if (option.languageTag.isNotBlank()) {
                        append(" · ")
                        append(option.languageTag)
                    }
                }
                Surface(
                    color = if (selected) cs.primaryContainer else cs.surface,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .selectable(
                            selected = selected,
                            role = Role.Checkbox,
                            onClick = {
                                onConfigureKeyboardLayouts(
                                    settings.enabled,
                                    if (selected) selectedKeys - option.key else selectedKeys + option.key,
                                    customKeys
                                )
                            }
                        )
                ) {
                    Row(
                        Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            if (selected) "✓" else "",
                            modifier = Modifier.width(22.dp),
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = cs.primary
                        )
                        Text(
                            option.shortLabel,
                            modifier = Modifier.width(48.dp),
                            fontSize = 12.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = if (selected) cs.primary else cs.onSurfaceVariant
                        )
                        Column(Modifier.weight(1f)) {
                            Text(
                                option.label,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                detail,
                                fontSize = 11.5.sp,
                                color = cs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (selected) {
                            Text(
                                (selectedKeys.indexOf(option.key) + 1).toString(),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = cs.primary
                            )
                        }
                    }
                }
            }
            item {
                Box(
                    Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.CenterEnd
                ) {
                    TactileTextButton(
                        onClick = { onConfigureKeyboardLayouts(settings.enabled, emptyList(), customKeys) },
                        enabled = selectedKeys.isNotEmpty()
                    ) {
                        Text(stringResource(R.string.ime_layout_buttons_clear), fontSize = 12.sp)
                    }
                }
            }
        }
        item {
            TactileOutlinedButton(
                onClick = {
                    runCatching {
                        context.startActivity(Intent(android.provider.Settings.ACTION_INPUT_METHOD_SETTINGS))
                    }
                },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.ime_layout_buttons_open), fontSize = 12.sp)
            }
        }
        item {
            Column {
                Spacer(Modifier.height(12.dp))
                Text(
                    stringResource(R.string.ime_custom_keys_title),
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    stringResource(R.string.ime_custom_keys_hint),
                    fontSize = 12.5.sp,
                    color = cs.onSurfaceVariant,
                    lineHeight = 17.sp
                )
                Spacer(Modifier.height(10.dp))
            }
        }
        item {
            AddKeyRow(
                value = newKey,
                onValueChange = {
                    newKey = it.replace("\r", "").replace("\n", "")
                        .take(KeyboardLayouts.MAX_CUSTOM_KEY_LENGTH)
                },
                enabled = canAdd,
                spaceEnabled = canAddSpace,
                enterEnabled = canAddEnter,
                onAdd = { addNewKey() },
                onAddSpace = { addCustomKey(KeyboardLayouts.SPACE_KEY) },
                onAddEnter = { addCustomKey(KeyboardLayouts.ENTER_KEY) }
            )
        }
        if (customKeys.isEmpty()) {
            item {
                Text(
                    stringResource(R.string.ime_custom_keys_empty),
                    fontSize = 13.sp,
                    color = cs.onSurfaceVariant,
                    lineHeight = 18.sp
                )
            }
        } else {
            items(customKeys, key = { it }) { key ->
                val index = customKeys.indexOf(key)
                val editing = editingKey == key
                val cleaned = editText.replace("\r", "").replace("\n", "")
                val confirmEnabled = cleaned.isNotEmpty() &&
                    (cleaned == key || cleaned !in customKeys)
                CustomKeyRow(
                    key = key,
                    editing = editing,
                    editText = editText,
                    onEditTextChange = {
                        editText = it.replace("\r", "").replace("\n", "")
                            .take(KeyboardLayouts.MAX_CUSTOM_KEY_LENGTH)
                    },
                    confirmEnabled = confirmEnabled,
                    onConfirmEdit = { renameCustomKey(key, editText) },
                    actionsEnabled = editingKey == null,
                    canMoveUp = index > 0,
                    canMoveDown = index >= 0 && index < customKeys.lastIndex,
                    onStartEdit = { editingKey = key; editText = key },
                    onCancelEdit = { editingKey = null },
                    onMoveUp = { moveCustomKey(key, -1) },
                    onMoveDown = { moveCustomKey(key, 1) },
                    onDelete = {
                        onConfigureKeyboardLayouts(settings.enabled, selectedKeys, customKeys - key)
                        if (editingKey == key) {
                            editingKey = null
                        }
                    },
                    modifier = Modifier.animateItem()
                )
            }
        }
    }
}

@Composable
private fun SettingsTab(
    state: ScribUiState,
    actions: Actions,
    modelFilter: ModelCatalogFilter,
    onModelFilter: (ModelCatalogFilter) -> Unit,
    modelsExpanded: Boolean,
    customExpanded: Boolean,
    onToggleStandard: () -> Unit,
    onToggleCustom: () -> Unit,
    sherpaPlugin: SherpaPlugin?,
    endpointPlugin: EndpointPlugin?,
    onEndpointChanged: () -> Unit,
    onImportSherpa: (String, String, List<String>?, Map<String, Uri>, (Throwable?) -> Unit) -> Unit,
    onPickLanguage: () -> Unit,
    onTinyAsrLanguage: (String, TinyAsrLanguage) -> Unit,
    onAddCustom: () -> Unit,
    onImportBin: () -> Unit,
    onImportExternal: () -> Unit,
    onRequestDelete: (String) -> Unit,
    onSkipSilence: (Boolean) -> Unit,
    onLiveStats: (Boolean) -> Unit,
    onTranscribeAfterStop: (Boolean) -> Unit,
    onPauseMediaOnRecording: (Boolean) -> Unit,
    onKeyboardStats: (Boolean) -> Unit,
    onKeyboardAutoListen: (Boolean) -> Unit,
    onKeyboardKeepOpen: (Boolean) -> Unit,
    onKeyboardDeleteWords: (Boolean) -> Unit,
    onKeyboardSelectFinal: (Boolean) -> Unit,
    onKeyboardHeight: (KeyboardHeight) -> Unit,
    floatingDock: Boolean,
    onFloatingDock: (Boolean) -> Unit,
    fileDenoiseDefault: Boolean,
    onFileDenoiseDefault: (Boolean) -> Unit,
    dockTabs: DockTabs,
    onDockTabs: (DockTabs) -> Unit,
    onOpenDictionary: () -> Unit,
    onOpenBenchmarks: () -> Unit,
    onOpenChangelog: () -> Unit,
    onSelfTest: () -> Unit,
    onBenchmarkFile: () -> Unit,
    onCancelBenchmark: () -> Unit,
    transcription: TranscribeUi?,
    recording: RecordingUi?
) {
    val cs = MaterialTheme.colorScheme
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 28.dp)
    ) {
        if (state.firstRun) {
            item { NudgeCard(state, actions) }
        }
        item { AppThemeEntry() }
        item {
            KeyboardToggleEntry(floatingDock, onFloatingDock,
                R.string.floating_dock, R.string.floating_dock_sub, glyph = "◉")
        }
        item { DockTabsEntry(dockTabs, onDockTabs) }
        if (BuildConfig.LOCAL_MODELS) {
            item {
                Text(
                    stringResource(R.string.models_explainer),
                    fontSize = 13.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant,
                    lineHeight = 17.sp, modifier = Modifier.padding(horizontal = 4.dp, vertical = 14.dp)
                )
            }
            item { LanguageEntry(onPickLanguage) }
            if (BuildConfig.TINY_ASR) {
                item {
                    TinyAsrLanguageEntry(
                        language = state.tinyAsrLanguage,
                        modelName = state.tinyAsrModelName,
                        enabled = !state.benchmarkBatch.running,
                        onPick = { onTinyAsrLanguage(state.tinyAsrModelName, it) }
                    )
                }
            }
            item { ModelCatalogFilters(modelFilter, onModelFilter) }
            if (modelFilter == ModelCatalogFilter.All) {
                item { StandardHeader(expanded = modelsExpanded, onToggle = onToggleStandard) }
                if (modelsExpanded) {
                    items(state.standard, key = { "catalog:" + it.id }) { CompactModelRow(it, actions, onRequestDelete) }
                }
            } else {
                val matches = (state.standard + state.custom + state.sherpaRows).filter(modelFilter::matches)
                if (matches.isEmpty()) {
                    item {
                        Text(
                            stringResource(R.string.catalog_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp)
                        )
                    }
                }
                items(matches, key = { "catalog:" + it.id }) { CompactModelRow(it, actions, onRequestDelete) }
            }
        }
        if (sherpaPlugin != null && modelFilter == ModelCatalogFilter.All) {
            item {
                sherpaPlugin.SettingsBlocks(
                    rows = state.sherpaRows,
                    busy = state.sherpaBusy,
                    onUse = actions.onUse,
                    onDelete = actions.onDelete,
                    onTogglePinned = actions.onTogglePinned,
                    onRequestDelete = onRequestDelete,
                    onImportSherpa = onImportSherpa
                )
            }
        }
        if (endpointPlugin != null) {
            item { endpointPlugin.SettingsBlocks(onChanged = onEndpointChanged) }
        }
        if (BuildConfig.LOCAL_MODELS) {
            if (modelFilter == ModelCatalogFilter.All) {
                item { CustomHeader(expanded = customExpanded, onToggle = onToggleCustom) }
                if (customExpanded) {
                    if (state.custom.isEmpty()) {
                        item {
                            Text(
                                stringResource(R.string.custom_empty),
                                fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant,
                                lineHeight = 19.sp, modifier = Modifier.padding(horizontal = 4.dp)
                            )
                        }
                    } else {
                        items(state.custom, key = { "catalog:" + it.id }) { CompactModelRow(it, actions, onRequestDelete) }
                    }
                }
            }
            item {
                Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    AddButton("+", stringResource(R.string.add_from_hf), onAddCustom)
                    AddButton("↥", stringResource(R.string.import_bin), onImportBin)
                    AddButton("↧", stringResource(R.string.import_external), onImportExternal)
                }
            }
        }
        if (state.statusMsg.isNotEmpty()) {
            item { StatusBox(state.statusMsg, state.statusError) }
        }
        if (BuildConfig.LOCAL_MODELS) {
            item {
                Box(Modifier.fillMaxWidth().padding(top = 8.dp), contentAlignment = Alignment.Center) {
                    TactileTextButton(onClick = onSelfTest) {
                        Text(stringResource(R.string.run_self_test), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant)
                    }
                }
            }
            item {
                BenchmarkBatchControl(
                    state = state.benchmarkBatch,
                    enabled = state.benchmarkModelCount > 0 &&
                        !state.benchmarkBatch.running &&
                        transcription == null && recording == null,
                    onClick = onBenchmarkFile,
                    onCancel = onCancelBenchmark
                )
            }
            val batch = state.benchmarkBatch
            if (batch.total > 0 && !batch.running &&
                (batch.completed > 0 || batch.failed > 0 || batch.cancelled)) {
                item {
                    val text = when {
                        batch.cancelled -> stringResource(R.string.benchmark_batch_cancelled, batch.completed, batch.total)
                        batch.failed > 0 -> stringResource(
                            R.string.benchmark_batch_partial,
                            batch.completed - batch.failed,
                            batch.total,
                            batch.failed
                        )
                        else -> stringResource(R.string.benchmark_batch_done, batch.completed, batch.total)
                    }
                    StatusBox(text, batch.cancelled || batch.failed > 0)
                }
            }
            item { SkipSilenceEntry(state, onSkipSilence) }
            if (sherpaPlugin != null) {
                item {
                    KeyboardToggleEntry(
                        fileDenoiseDefault,
                        onFileDenoiseDefault,
                        R.string.file_denoise_default,
                        R.string.file_denoise_default_sub,
                        glyph = "≋"
                    )
                }
                item { sherpaPlugin.DenoiseModelSettings() }
            }
        }
        if (BuildConfig.LOCAL_MODELS) {
            item {
                KeyboardToggleEntry(state.keyboardAutoListen, onKeyboardAutoListen,
                    R.string.keyboard_auto_listen_title, R.string.keyboard_auto_listen_sub)
            }
            item {
                KeyboardToggleEntry(state.keyboardKeepOpen, onKeyboardKeepOpen,
                    R.string.keyboard_keep_open_title, R.string.keyboard_keep_open_sub)
            }
            item {
                KeyboardToggleEntry(state.keyboardDeleteWords, onKeyboardDeleteWords,
                    R.string.keyboard_delete_words_title, R.string.keyboard_delete_words_sub)
            }
        }
        item {
            KeyboardToggleEntry(
                state.keyboardSelectFinal, onKeyboardSelectFinal,
                R.string.keyboard_select_final_title, R.string.keyboard_select_final_sub
            )
        }
        item {
            KeyboardToggleEntry(
                state.transcribeAfterStop, onTranscribeAfterStop,
                R.string.transcribe_after_stop, R.string.transcribe_after_stop_sub,
                glyph = "◉"
            )
        }
        item {
            KeyboardToggleEntry(
                state.pauseMediaOnRecording, onPauseMediaOnRecording,
                R.string.pause_media_on_recording, R.string.pause_media_on_recording_sub,
                glyph = "Ⅱ"
            )
        }
        item { KeyboardHeightEntry(state.keyboardHeight, onKeyboardHeight) }
        item { LiveStatsEntry(state.liveStats, onLiveStats) }
        item { KeyboardStatsEntry(state, onKeyboardStats) }
        item { DictionaryEntry(state.dictionaryEnabled, onOpenDictionary) }
        if (BuildConfig.LOCAL_MODELS) {
            item { BenchmarkEntry(state.benchmarkRuns, onOpenBenchmarks) }
        }
        item { ChangelogEntry(onOpenChangelog) }
    }
}

@Composable
private fun KeyboardHeightEntry(selected: KeyboardHeight, onSelect: (KeyboardHeight) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.keyboard_height)
    val tap = tapFeedback()
    fun label(value: KeyboardHeight): Int = when (value) {
        KeyboardHeight.COMPACT -> R.string.keyboard_height_compact
        KeyboardHeight.STANDARD -> R.string.keyboard_height_standard
        KeyboardHeight.TALL -> R.string.keyboard_height_tall
    }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
            .testTag("scrib/settings/keyboard-height")
            .clickableRow(RoundedCornerShape(14.dp)) { expanded = true }
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(title, modifier = Modifier.weight(1f))
            Text(stringResource(label(selected)), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (expanded) {
        AlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text(title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()).selectableGroup()) {
                    KeyboardHeight.entries.forEach { height ->
                        Row(
                            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                                .selectable(selected = height == selected, role = Role.RadioButton) {
                                    tap()
                                    onSelect(height)
                                    expanded = false
                                },
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = height == selected, onClick = null)
                            Text(stringResource(label(height)))
                        }
                    }
                }
            },
            confirmButton = {
                TactileTextButton(onClick = { expanded = false }) { Text(stringResource(android.R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun AppThemeEntry() {
    val context = LocalContext.current
    val selected = LocalAppThemeMode.current
    val materialYou = LocalMaterialYouEnabled.current
    val tap = tapFeedback()
    var expanded by rememberSaveable { mutableStateOf(false) }
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
            .testTag("scrib/settings/theme")
            .clickableRow(RoundedCornerShape(14.dp)) { expanded = true }
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(stringResource(R.string.app_theme), modifier = Modifier.weight(1f))
            Text(stringResource(selected.title), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (expanded) {
        AlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text(stringResource(R.string.app_theme)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Column(Modifier.selectableGroup()) {
                        AppThemeMode.entries.forEach { item ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .selectable(selected = item == selected, role = Role.RadioButton) {
                                        tap()
                                        AppThemePreferences.set(context, item)
                                        expanded = false
                                    },
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(selected = item == selected, onClick = null)
                                Text(stringResource(item.title))
                            }
                        }
                    }
                    if (supportsMaterialYou(Build.VERSION.SDK_INT)) {
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .toggleable(value = materialYou, role = Role.Switch) {
                                    tap()
                                    AppThemePreferences.setMaterialYou(context, it)
                                },
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(stringResource(R.string.theme_material_you), modifier = Modifier.weight(1f))
                            TactileSwitch(checked = materialYou, onCheckedChange = null)
                        }
                    }
                }
            },
            confirmButton = {
                TactileTextButton(onClick = { expanded = false }) { Text(stringResource(android.R.string.cancel)) }
            }
        )
    }
}

@Composable
private fun SingleCardColumn(content: @Composable () -> Unit) {
    LazyColumn(
        Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp)
    ) {
        item { content() }
    }
}

@Composable
private fun ServiceCard(
    glyph: String,
    title: String,
    subtitle: String? = null,
    tag: String? = null,
    onClick: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainer, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier)
            .clickableRow(RoundedCornerShape(16.dp), onClick)
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                Text(glyph, fontSize = 18.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
                if (subtitle != null) {
                    Text(subtitle, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant, lineHeight = 16.sp)
                }
            }
            Spacer(Modifier.width(16.dp))
            Text("›", fontSize = 22.sp, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun DockTabsEntry(tabs: DockTabs, onSelect: (DockTabs) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val title = stringResource(R.string.dock_tabs)
    ServiceCard("◉", title, stringResource(R.string.dock_tabs_sub)) { expanded = true }
    if (expanded) {
        AlertDialog(
            onDismissRequest = { expanded = false },
            title = { Text(title) },
            text = { Column { DockTabReorderList(tabs, onSelect) } },
            confirmButton = {
                TactileTextButton(onClick = { expanded = false }) { Text(stringResource(R.string.action_close)) }
            }
        )
    }
}

@Composable
private fun BottomBar(selected: ScribTab, floating: Boolean, tabs: DockTabs, onSelect: (ScribTab) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Column {
        Surface(
            color = cs.surfaceContainer,
            shape = if (floating) RoundedCornerShape(24.dp) else RectangleShape,
            shadowElevation = if (floating) 3.dp else 0.dp,
            modifier = if (floating) {
                Modifier.navigationBarsPadding().padding(horizontal = 12.dp, vertical = 6.dp)
            } else Modifier,
        ) {
            Row(Modifier.fillMaxWidth()
                .then(if (floating) Modifier else Modifier.navigationBarsPadding()).height(64.dp)) {
                tabs.displayed.forEach { t ->
                    val on = t == selected
                    val select = withTapFeedback { onSelect(t) }
                    val columnInteraction = remember { MutableInteractionSource() }
                    Column(
                        Modifier.weight(1f).fillMaxHeight().testTag("scrib/tab/${t.name.lowercase()}")
                            .clickable(
                                interactionSource = columnInteraction,
                                indication = null,
                                onClick = select
                            ),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.Center
                    ) {
                        Box(
                            Modifier
                                .size(width = 48.dp, height = 32.dp)
                                .clip(RoundedCornerShape(50))
                                .background(if (on) cs.primaryContainer else Color.Transparent)
                                .clickable(onClick = select),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                painterResource(t.icon),
                                contentDescription = stringResource(t.labelRes),
                                tint = if (on) cs.onPrimaryContainer else cs.onSurfaceVariant,
                                modifier = Modifier.size(21.dp)
                            )
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(
                            stringResource(t.labelRes),
                            fontSize = 10.sp, lineHeight = 11.sp,
                            fontWeight = if (on) FontWeight.Bold else FontWeight.Medium,
                            color = if (on) cs.primary else cs.onSurfaceVariant,
                            maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun recordHint(remoteHost: String?): String =
    if (remoteHost != null) stringResource(R.string.record_hint_remote, remoteHost)
    else stringResource(R.string.record_hint)

@Composable
private fun AppBar(onAbout: () -> Unit, showAbout: Boolean) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(start = 20.dp, top = 10.dp, end = 8.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.5.dp)) {
            Bar(9.dp, cs.primary, 1f)
            Bar(18.dp, cs.primary, 1f)
            Bar(13.dp, cs.primary, 0.6f)
        }
        Spacer(Modifier.width(9.dp))
        Text(stringResource(R.string.app_name), fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = cs.onBackground, letterSpacing = (-0.6).sp)
        Spacer(Modifier.weight(1f))
        Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.CenterEnd) {
            if (showAbout) {
                TactileTextButton(onClick = onAbout, modifier = Modifier.testTag("scrib/appbar/about")) {
                    Text(stringResource(R.string.about), fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = cs.primary)
                }
            }
        }
    }
}

@Composable
private fun Bar(h: androidx.compose.ui.unit.Dp, color: Color, alpha: Float) {
    Box(Modifier.width(3.dp).height(h).clip(RoundedCornerShape(2.dp)).background(color.copy(alpha = alpha)))
}

@Composable
private fun StatusCard(state: ScribUiState, onOpenSettings: (() -> Unit)? = null, onSwitchModel: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    Surface(color = cs.surfaceContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 16.dp)) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
            if (state.activeName != null) {
                val rowModifier = if (onSwitchModel != null) {
                    Modifier.fillMaxWidth().testTag("scrib/home/active_model").clickableRow(RoundedCornerShape(12.dp), onSwitchModel)
                } else {
                    Modifier.fillMaxWidth()
                }
                Row(
                    rowModifier,
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Box(Modifier.size(9.dp).clip(RoundedCornerShape(50)).background(cs.primary))
                    Text(stringResource(if (BuildConfig.LOCAL_MODELS) R.string.active_model else R.string.active_endpoint), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.7.sp, color = cs.onSurfaceVariant)
                    Spacer(Modifier.weight(1f))
                    Text(state.activeName, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (onSwitchModel != null) {
                        Text("›", fontSize = 18.sp, color = cs.onSurfaceVariant)
                    }
                }
            } else {
                Text(stringResource(if (BuildConfig.LOCAL_MODELS) R.string.no_active_model else R.string.no_active_endpoint), fontSize = 19.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
                Text(stringResource(if (BuildConfig.LOCAL_MODELS) R.string.pick_model_hint else R.string.pick_endpoint_hint), fontSize = 13.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant, modifier = Modifier.padding(top = 5.dp))
                if (onOpenSettings != null) {
                    TactileTextButton(onClick = onOpenSettings, modifier = Modifier.padding(top = 2.dp)) {
                        Text(stringResource(R.string.nav_settings), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = cs.primary)
                    }
                }
            }
            PrivacyLine(cs.onSurfaceVariant, topBorder = true, remoteHost = state.remoteHost)
        }
    }
}

@Composable
private fun NudgeCard(state: ScribUiState, actions: Actions, onOpenSettings: (() -> Unit)? = null) {
    val cs = MaterialTheme.colorScheme
    val base = state.standard.firstOrNull { it.recommended }
    Surface(color = cs.primaryContainer, shape = RoundedCornerShape(20.dp), modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 16.dp)) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 20.dp)) {
            Text(stringResource(R.string.setup_transcription), fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, color = cs.onPrimaryContainer)
            Text(
                stringResource(if (BuildConfig.LOCAL_MODELS) R.string.nudge_body else R.string.nudge_remote_body),
                fontSize = 13.5.sp, fontWeight = FontWeight.Medium, color = cs.onPrimaryContainer, lineHeight = 20.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
            if (BuildConfig.LOCAL_MODELS) {
                Surface(
                    color = cs.primary, shape = RoundedCornerShape(22.dp),
                    modifier = Modifier.fillMaxWidth().padding(top = 16.dp).clickableRow(RoundedCornerShape(22.dp)) { base?.let { actions.onDownload(it.id) } }
                ) {
                    Box(Modifier.fillMaxWidth().padding(vertical = 12.dp), contentAlignment = Alignment.Center) {
                        Text(
                            if (base != null) stringResource(R.string.download_named_size, base.name, base.sizeMb) else stringResource(R.string.action_download),
                            fontSize = 14.5.sp, fontWeight = FontWeight.Bold, color = cs.onPrimary
                        )
                    }
                }
            } else if (onOpenSettings != null) {
                TactileTextButton(onClick = onOpenSettings, modifier = Modifier.padding(top = 8.dp)) {
                    Text(stringResource(R.string.nav_settings), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = cs.primary)
                }
            }
            PrivacyLine(cs.onPrimaryContainer.copy(alpha = 0.9f), topBorder = false, remoteHost = null)
        }
    }
}

@Composable
private fun PrivacyLine(textColor: Color, topBorder: Boolean, remoteHost: String?) {
    val text = when {
        remoteHost != null -> stringResource(R.string.privacy_remote, remoteHost)
        topBorder -> stringResource(R.string.privacy_full)
        else -> stringResource(R.string.privacy_short)
    }
    Row(
        Modifier.fillMaxWidth().padding(top = if (topBorder) 13.dp else 16.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Text(if (remoteHost != null) "☁️" else "🔒", fontSize = 14.sp)
        Text(
            text,
            fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = textColor, lineHeight = 17.sp
        )
    }
}

@Composable
internal fun SectionHeader(
    title: String,
    expanded: Boolean,
    onToggle: () -> Unit,
    top: Dp = 0.dp,
    trailing: @Composable () -> Unit = {},
) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().padding(top = top, bottom = 8.dp)
            .clip(RoundedCornerShape(18.dp)).clickable(onClick = withTapFeedback(onToggle))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chevron(expanded = expanded, color = cs.onSurfaceVariant)
            Text(title, fontSize = 13.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.8.sp, color = cs.onSurfaceVariant)
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            trailing()
        }
    }
}

@Composable
private fun StandardHeader(expanded: Boolean, onToggle: () -> Unit) {
    SectionHeader(
        title = stringResource(R.string.standard_models),
        expanded = expanded,
        onToggle = onToggle
    )
}

@Composable
private fun CustomHeader(expanded: Boolean, onToggle: () -> Unit) {
    SectionHeader(
        title = stringResource(R.string.custom_models),
        expanded = expanded,
        onToggle = onToggle,
        top = 8.dp,
    )
}

@Composable
internal fun Chevron(expanded: Boolean, color: Color) {
    // Next to all-caps text the ink sits above the line-box center, so the mark is nudged up
    // to meet the caps rather than the box.
    Canvas(Modifier.size(12.dp).offset(y = -1.dp)) {
        val stroke = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
        val path = Path().apply {
            if (expanded) {
                moveTo(size.width * 0.15f, size.height * 0.35f)
                lineTo(size.width * 0.5f, size.height * 0.7f)
                lineTo(size.width * 0.85f, size.height * 0.35f)
            } else {
                moveTo(size.width * 0.35f, size.height * 0.15f)
                lineTo(size.width * 0.7f, size.height * 0.5f)
                lineTo(size.width * 0.35f, size.height * 0.85f)
            }
        }
        drawPath(path, color, style = stroke)
    }
}

@Composable
private fun Pill(text: String, bg: Color, fg: Color, modifier: Modifier = Modifier) {
    Surface(color = bg, shape = RoundedCornerShape(20.dp), modifier = modifier) {
        Text(text, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.4.sp, color = fg, modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

@Composable
private fun Chip(text: String, bg: Color, fg: Color, onClick: () -> Unit) {
    Surface(color = bg, shape = RoundedCornerShape(20.dp), modifier = Modifier.clickableRow(RoundedCornerShape(20.dp), onClick)) {
        Text(text, fontSize = 13.5.sp, fontWeight = FontWeight.Bold, color = fg, modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp))
    }
}

@Composable
private fun AddButton(glyph: String, label: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surface, shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, cs.outline),
        modifier = Modifier.fillMaxWidth().clickableRow(RoundedCornerShape(16.dp), onClick)
    ) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(glyph, fontSize = 17.sp, fontWeight = FontWeight.Bold, color = cs.primary)
            Text(label, fontSize = 14.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
        }
    }
}

@Composable
private fun StatusBox(msg: String, error: Boolean) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = if (error) cs.errorContainer else cs.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = Modifier.fillMaxWidth().padding(top = 18.dp)
    ) {
        Text(
            msg, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, lineHeight = 18.sp,
            color = if (error) cs.onErrorContainer else cs.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp)
        )
    }
}

@Composable
private fun RecordButton(onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.primary, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
            .testTag("scrib/record/button").clickableRow(RoundedCornerShape(16.dp), onClick)
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
        ) {
            Box(Modifier.size(10.dp).clip(RoundedCornerShape(50)).background(cs.onPrimary))
            Spacer(Modifier.width(10.dp))
            Text(stringResource(R.string.record_and_transcribe), fontSize = 15.sp, fontWeight = FontWeight.Bold, color = cs.onPrimary)
        }
    }
}

@Composable
private fun RecordingDialog(
    r: RecordingUi, remoteHost: String?, onSetPaused: (Boolean) -> Unit,
    onStop: () -> Unit, onCancel: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        // Neither a tap outside nor Back may drop a take by accident.
        onDismissRequest = {},
        title = { Text(stringResource(when {
            r.finishing -> R.string.notif_transcribing
            r.paused -> R.string.recording_paused
            else -> R.string.recording
        })) },
        text = {
            Column {
                Text(
                    elapsed(r.elapsedMs), fontSize = 32.sp, fontWeight = FontWeight.ExtraBold,
                    fontFamily = FontFamily.Monospace, color = cs.onSurface
                )
                Spacer(Modifier.height(14.dp))
                LevelMeter(r.levels)
                Spacer(Modifier.height(14.dp))
                Text(
                    if (r.paused) stringResource(R.string.record_pause_hint)
                    else if (remoteHost != null) stringResource(R.string.record_hint_remote, remoteHost)
                    else stringResource(if (r.live) R.string.record_hint_background else R.string.record_hint),
                    fontSize = 12.5.sp, color = cs.onSurfaceVariant, lineHeight = 17.sp
                )
                if (!r.finishing) {
                    Spacer(Modifier.height(12.dp))
                    TactileOutlinedButton(
                        onClick = { onSetPaused(!r.paused) },
                        modifier = Modifier.fillMaxWidth().testTag("scrib/record/pause"),
                        enabled = !r.resuming
                    ) {
                        Text(stringResource(if (r.paused) R.string.action_resume_recording else R.string.action_pause_recording))
                    }
                }
                if (r.text.isNotBlank()) {
                    Spacer(Modifier.height(12.dp))
                    Text(r.text.takeLast(800), maxLines = 8, overflow = TextOverflow.Ellipsis)
                }
            }
        },
        confirmButton = {
            TactileTextButton(onClick = onStop, enabled = !r.finishing) { Text(stringResource(R.string.action_stop)) }
        },
        dismissButton = { TactileTextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) } }
    )
}

// The app's own bars, driven by the microphone: one per sampled level, newest on the right, and a
// square root so ordinary speech still moves them.
@Composable
private fun LevelMeter(levels: List<Float>) {
    val cs = MaterialTheme.colorScheme
    Row(
        Modifier.fillMaxWidth().height(34.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        for (i in 0 until METER_BARS) {
            val level = levels.getOrElse(levels.size - METER_BARS + i) { 0f }
            val height = 3.dp + 29.dp * sqrt(level.coerceIn(0f, 1f))
            Box(
                Modifier.weight(1f).height(height).clip(RoundedCornerShape(2.dp))
                    .background(cs.primary.copy(alpha = if (level > 0f) 1f else 0.35f))
            )
        }
    }
}

private const val METER_BARS = 28

private fun elapsed(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

@Composable
private fun TranscribeFileButton(label: String, tag: String, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.primaryContainer, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)
            .testTag(tag).clickableRow(RoundedCornerShape(16.dp), onClick)
    ) {
        Row(
            Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center
        ) {
            Text(label, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = cs.onPrimaryContainer)
        }
    }
}

// Choosing the stretch of a recording to transcribe. The container's own duration bounds the
// slider; the slider and the two fields are views of one range, so every edit keeps the others
// current. When the container does not say how long the file is, only the fields remain.
@Composable
private fun RangeDialog(
    uri: Uri,
    fileName: String?,
    canTranscribe: Boolean,
    canDenoise: Boolean,
    denoiseByDefault: Boolean,
    cleanOnly: Boolean = false,
    onCleanExternal: ((AudioRange?) -> Unit)? = null,
    onDismiss: () -> Unit,
    onTranscribeRange: (AudioRange, Boolean) -> Unit,
    onTranscribeWhole: (Boolean) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    var probing by remember { mutableStateOf(true) }
    var chooseClean by rememberSaveable(uri) { mutableStateOf(onCleanExternal != null && !canTranscribe) }
    val cleaning = cleanOnly || (onCleanExternal != null && chooseClean)
    val enabled = cleaning || canTranscribe
    var denoise by rememberSaveable(uri) { mutableStateOf(denoiseByDefault) }
    fun submit(range: AudioRange?) {
        if (cleaning && onCleanExternal != null) {
            onCleanExternal(range)
        } else if (range == null) {
            onTranscribeWhole(canDenoise && denoise)
        } else {
            onTranscribeRange(range, canDenoise && denoise)
        }
    }
    var durationMs by remember { mutableStateOf<Long?>(null) }
    var bounds by remember { mutableStateOf(0L to 0L) }
    var startText by remember { mutableStateOf("") }
    var endText by remember { mutableStateOf("") }
    var previewPosition by remember(uri) { mutableStateOf<Long?>(null) }

    LaunchedEffect(uri) {
        durationMs = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openFileDescriptor(uri, "r")?.use { AudioDecoder.probeDurationMs(it) }
            }.getOrNull()
        }
        durationMs?.let { duration ->
            bounds = 0L to duration
            startText = formatRangeField(0L)
            endText = formatRangeField(duration)
        }
        probing = false
    }

    fun moveSlider(value: ClosedFloatingPointRange<Float>) {
        bounds = value.start.toLong() to value.endInclusive.toLong()
        startText = formatRangeField(bounds.first)
        endText = formatRangeField(bounds.second)
    }

    // A parsed field snaps the range and reformats the other field; the edited one stays as
    // typed. With a known duration the bounds can never invert, because the slider is showing.
    fun applyField(start: Boolean, raw: String) {
        val ms = parseRangeField(raw) ?: return
        val clamped = durationMs?.let { ms.coerceIn(0L, it) } ?: ms.coerceAtLeast(0L)
        bounds = if (start) {
            (if (durationMs != null) clamped.coerceAtMost(bounds.second) else clamped) to bounds.second
        } else {
            bounds.first to (if (durationMs != null) clamped.coerceAtLeast(bounds.first) else clamped)
        }
        if (start) endText = formatRangeField(bounds.second) else startText = formatRangeField(bounds.first)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(stringResource(
                when {
                    onCleanExternal != null -> R.string.external_file_action_title
                    cleanOnly -> R.string.denoise_clean_audio
                    else -> R.string.transcribe_audio_file
                }
            ))
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (!fileName.isNullOrBlank()) {
                    Text(fileName, maxLines = 2, overflow = TextOverflow.Ellipsis, color = cs.onSurfaceVariant)
                    Spacer(Modifier.height(8.dp))
                }
                if (onCleanExternal != null) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !chooseClean, onClick = { chooseClean = false },
                            label = { Text(stringResource(R.string.external_file_transcribe)) },
                            modifier = Modifier.weight(1f).testTag("scrib/external/transcribe")
                        )
                        FilterChip(
                            selected = chooseClean, onClick = { chooseClean = true },
                            label = { Text(stringResource(R.string.denoise_clean_audio)) },
                            modifier = Modifier.weight(1f).testTag("scrib/external/clean")
                        )
                    }
                }
                if (cleaning) {
                    Text(
                        stringResource(R.string.denoise_export_format),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
                if (!enabled) {
                    Text(
                        stringResource(R.string.external_file_needs_model),
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
                if (probing) {
                    Text(
                        stringResource(R.string.range_probing),
                        fontSize = 12.5.sp, color = cs.onSurfaceVariant
                    )
                    Spacer(Modifier.height(10.dp))
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Spacer(Modifier.height(10.dp))
                }
                val known = durationMs
                if (known != null) {
                    RangeSlider(
                        value = bounds.first.toFloat()..bounds.second.toFloat(),
                        onValueChange = { moveSlider(it) },
                        valueRange = 0f..known.toFloat(),
                        modifier = Modifier.fillMaxWidth().testTag("scrib/range/slider")
                    )
                    Spacer(Modifier.height(10.dp))
                }
                if (!probing) {
                    FileVideoPreview(uri, (previewPosition ?: bounds.first).coerceIn(bounds.first, bounds.second.coerceAtLeast(bounds.first)))
                    FileAudioPreview(uri, bounds, durationMs != null) { previewPosition = it }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = startText,
                        onValueChange = { applyField(true, it) },
                        label = { Text(stringResource(R.string.range_start)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { startText = formatRangeField(bounds.first) }),
                        modifier = Modifier.weight(1f).testTag("scrib/range/start")
                    )
                    OutlinedTextField(
                        value = endText,
                        onValueChange = { applyField(false, it) },
                        label = { Text(stringResource(R.string.range_end)) },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                        keyboardActions = KeyboardActions(onDone = { endText = formatRangeField(bounds.second) }),
                        modifier = Modifier.weight(1f).testTag("scrib/range/end")
                    )
                }
                if (canDenoise && !cleaning) {
                    val tap = tapFeedback()
                    Row(
                        Modifier.fillMaxWidth().toggleable(
                            value = denoise,
                            role = Role.Checkbox,
                            onValueChange = { tap(); denoise = it }
                        ).testTag("scrib/range/denoise").padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Checkbox(checked = denoise, onCheckedChange = null)
                        Text(stringResource(R.string.file_denoise))
                    }
                }
            }
        },
        confirmButton = {
            TactileTextButton(
                enabled = enabled && bounds.first < bounds.second,
                onClick = { submit(AudioRange(bounds.first, bounds.second)) },
                modifier = Modifier.fillMaxWidth().testTag(if (cleaning) "scrib/range/clean_range" else "scrib/range/transcribe_range")
            ) {
                Text(stringResource(if (cleaning) R.string.denoise_clean_range else R.string.range_transcribe_button))
            }
        },
        dismissButton = {
            TactileTextButton(
                enabled = enabled,
                onClick = { submit(null) },
                modifier = Modifier.fillMaxWidth().testTag(if (cleaning) "scrib/range/clean_all" else "scrib/range/transcribe_all")
            ) {
                Text(stringResource(if (cleaning) R.string.denoise_clean_whole else R.string.range_whole_button))
            }
        }
    )
}

// The dialog's fields speak h:mm:ss and accept plain mm:ss; the root locale keeps the digits
// parseable whatever the phone prefers to display.
private fun formatRangeField(ms: Long): String {
    val seconds = (ms / 1000).coerceAtLeast(0)
    return String.format(Locale.ROOT, "%d:%02d:%02d", seconds / 3_600, seconds / 60 % 60, seconds % 60)
}

private fun parseRangeField(raw: String): Long? {
    val parts = raw.trim().split(':')
    if (parts.size < 2 || parts.size > 3) {
        return null
    }
    val numbers = parts.map { it.toLongOrNull()?.takeIf { n -> n >= 0 } ?: return null }
    return when (numbers.size) {
        2 -> numbers[0] * 60_000 + numbers[1] * 1_000
        else -> numbers[0] * 3_600_000 + numbers[1] * 60_000 + numbers[2] * 1_000
    }
}

@Composable
private fun BenchmarkBatchControl(
    state: BenchmarkBatchState,
    enabled: Boolean,
    onClick: () -> Unit,
    onCancel: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    if (state.running) {
        Column(Modifier.fillMaxWidth().padding(top = 8.dp)) {
            Text(
                stringResource(
                    R.string.benchmark_batch_running,
                    (state.completed + 1).coerceAtMost(state.total),
                    state.total,
                    state.currentModel.orEmpty()
                ),
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurfaceVariant
            )
            LinearProgressIndicator(
                progress = {
                    if (state.total > 0) state.completed.toFloat() / state.total else 0f
                },
                drawStopIndicator = {},
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp).clip(RoundedCornerShape(3.dp)),
                color = cs.primary,
                trackColor = cs.outlineVariant
            )
            TactileTextButton(
                onClick = onCancel,
                modifier = Modifier.align(Alignment.End)
            ) {
                Text(stringResource(R.string.action_cancel), fontSize = 12.sp, color = cs.onSurfaceVariant)
            }
        }
    } else {
        TactileTextButton(
            enabled = enabled,
            onClick = onClick,
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
        ) {
            Text(
                stringResource(R.string.benchmark_all_models),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = cs.onSurfaceVariant
            )
        }
    }
}

// Pre-fills the save dialog with the transcript name and, when the provider supports it, opens
// the picker at the source recording's location — SAF cannot write there without the user's pick.
private class CreateTranscriptDocument(private val initialUri: Uri?, mimeType: String) : ActivityResultContracts.CreateDocument(mimeType) {
    override fun createIntent(context: Context, input: String): Intent =
        super.createIntent(context, input).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            if (initialUri != null) {
                putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialUri)
            }
        }
}

// Document providers rewrite a file name whose extension disagrees with the type they were asked
// for — .srt would come back as .srt.txt. Asking for the type the platform itself maps the
// extension to keeps the name, and an unmapped one passes as an opaque file rather than as text.
private fun transcriptMimeType(format: TranscriptFormat): String =
    MimeTypeMap.getSingleton().getMimeTypeFromExtension(format.extension) ?: "application/octet-stream"

@Composable
private fun TranscriptionDialog(
    t: TranscribeUi,
    showStats: Boolean,
    onCancel: () -> Unit,
    onClose: () -> Unit,
    onSave: (Uri) -> Unit,
    onFormat: (TranscriptFormat) -> Unit,
    onSaveReviewedCopy: suspend (TranscriptReviewSource, String) -> Boolean
) {
    val cs = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val baseName = t.fileName.substringBeforeLast('.').ifBlank { "transcript" }
    val saveContract = remember(t.sourceUri, t.format) {
        CreateTranscriptDocument(t.sourceUri, transcriptMimeType(t.format))
    }
    val saveLauncher = rememberLauncherForActivityResult(saveContract) { uri ->
        if (uri != null) onSave(uri)
    }
    // Copy and Share are offered the moment there is text, not only at the end: a long run's words
    // should never be trapped behind its remaining minutes. Save waits — a partial file on disk
    // looks finished later on.
    val finished = !t.running && t.error == null && t.text.isNotBlank()
    val hasText = t.error == null && t.text.isNotBlank()
    val timed = t.format != TranscriptFormat.TXT && t.segments.isNotEmpty()
    val canReview = finished && (t.batchTotal <= 1 || t.batchIndex + 1 >= t.batchTotal)
    var reviewing by remember(t.fileName, t.startedAtElapsedMs) { mutableStateOf(false) }
    if (canReview && reviewing) {
        TranscriptReviewDialog(
            source = TranscriptReviewSource(t.fileName, t.modelName, t.fileName, t.text),
            onClose = { reviewing = false },
            onSaveCopy = onSaveReviewedCopy
        )
        return
    }
    AlertDialog(
        onDismissRequest = { if (!t.running) onClose() },
        title = {
            Column {
                Text(t.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (t.range != null) {
                    Text(
                        elapsed(t.range.startMs) + " – " + elapsed(t.range.endMs),
                        fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant
                    )
                }
            }
        },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (t.running && t.batchTotal > 1) {
                    Text(
                        stringResource(R.string.transcribe_batch_position, t.batchIndex + 1, t.batchTotal),
                        fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = cs.primary
                    )
                    Spacer(Modifier.height(12.dp))
                }
                when {
                    t.error != null -> Text(t.error, fontSize = 13.sp, color = cs.error, lineHeight = 18.sp)
                    t.running && t.text.isEmpty() -> RunProgress(t)
                    else -> {
                        Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                            Text(
                                t.formatted,
                                fontSize = if (timed) 12.sp else 14.sp,
                                lineHeight = if (timed) 17.sp else 20.sp,
                                fontFamily = if (timed) FontFamily.Monospace else null,
                                color = cs.onSurface
                            )
                        }
                        if (t.running) {
                            Spacer(Modifier.height(12.dp))
                            RunProgress(t)
                        }
                    }
                }
                if (t.error == null && (t.running || showStats && t.metrics.hasData)) {
                    Spacer(Modifier.height(12.dp))
                    TranscriptionStats(t, showStats)
                }
                if (hasText) {
                    Spacer(Modifier.height(12.dp))
                    if (finished && t.segments.isNotEmpty()) {
                        FormatPicker(
                            t.format,
                            onFormat,
                            TranscriptFormat.entries.filter {
                                it != TranscriptFormat.WORDS || t.segments.any { cue -> cue.words.isNotEmpty() }
                            }
                        )
                        Spacer(Modifier.height(10.dp))
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
                    ) {
                        TactileIconButton(onClick = { clipboard.setText(AnnotatedString(t.formatted)) }) {
                            Icon(painterResource(R.drawable.ic_action_copy), stringResource(R.string.action_copy))
                        }
                        TactileIconButton(onClick = {
                            val send = Intent(Intent.ACTION_SEND)
                                .setType("text/plain")
                                .putExtra(Intent.EXTRA_TEXT, t.formatted)
                                .putExtra(Intent.EXTRA_SUBJECT, baseName)
                            context.startActivity(Intent.createChooser(send, null))
                        }) {
                            Icon(painterResource(R.drawable.ic_action_share), stringResource(R.string.action_share))
                        }
                        if (canReview) {
                            TactileIconButton(onClick = { reviewing = true }) {
                                Icon(
                                    painterResource(R.drawable.ic_edit),
                                    stringResource(R.string.transcript_review)
                                )
                            }
                        }
                        if (finished) {
                            TactileIconButton(onClick = { saveLauncher.launch("$baseName.${t.format.extension}") }) {
                                Icon(
                                    painterResource(R.drawable.ic_action_save),
                                    stringResource(R.string.action_save_ext, t.format.extension)
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (t.running) {
                TactileTextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.action_cancel))
                }
            } else {
                TactileOutlinedButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.action_close))
                }
            }
        }
    )
}

@Composable
private fun HistoryEntryDialog(
    entry: TranscriptHistory.Entry,
    onClose: () -> Unit,
    onSaveFile: (Uri, TranscriptFormat) -> Unit,
    onSaveReviewedCopy: suspend (TranscriptReviewSource, String) -> Boolean
) {
    val cs = MaterialTheme.colorScheme
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    // A custom title stands in for the file name everywhere the transcript is named: the dialog
    // header and the names offered to Share/Save.
    val displayName = entry.title ?: entry.fileName
    var reviewing by remember(entry.id) { mutableStateOf(false) }
    if (reviewing) {
        TranscriptReviewDialog(
            source = TranscriptReviewSource(entry.fileName, entry.modelName, displayName, entry.text),
            onClose = { reviewing = false },
            onSaveCopy = onSaveReviewedCopy
        )
        return
    }
    val baseName = (entry.title ?: entry.fileName.substringBeforeLast('.')).ifBlank { "transcript" }
    val formats = remember(entry) { entry.exportFormats() }
    var selection by rememberSaveable(entry.id) { mutableStateOf(TranscriptFormat.TXT) }
    var pendingFormat by rememberSaveable(entry.id) { mutableStateOf<TranscriptFormat?>(null) }
    val format = selection.takeIf { it in formats } ?: TranscriptFormat.TXT
    val saveContract = remember(format) { CreateTranscriptDocument(null, transcriptMimeType(format)) }
    val saveLauncher = rememberLauncherForActivityResult(saveContract) { uri ->
        val chosen = pendingFormat
        pendingFormat = null
        if (uri != null && chosen != null) onSaveFile(uri, chosen)
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(displayName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        text = {
            Column {
                Column(Modifier.heightIn(max = 340.dp).verticalScroll(rememberScrollState())) {
                    Text(entry.text, fontSize = 14.sp, lineHeight = 20.sp, color = cs.onSurface)
                }
                Spacer(Modifier.height(12.dp))
                if (formats.size > 1) {
                    FormatPicker(format, { selection = it }, formats)
                    Spacer(Modifier.height(10.dp))
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)
                ) {
                    TactileIconButton(onClick = { clipboard.setText(AnnotatedString(entry.text)) }) {
                        Icon(painterResource(R.drawable.ic_action_copy), stringResource(R.string.action_copy))
                    }
                    TactileIconButton(onClick = {
                        val send = Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, entry.text)
                            .putExtra(Intent.EXTRA_SUBJECT, baseName)
                        context.startActivity(Intent.createChooser(send, null))
                    }) {
                        Icon(painterResource(R.drawable.ic_action_share), stringResource(R.string.action_share))
                    }
                    TactileIconButton(onClick = { reviewing = true }) {
                        Icon(
                            painterResource(R.drawable.ic_edit),
                            stringResource(R.string.transcript_review)
                        )
                    }
                    TactileIconButton(onClick = {
                        pendingFormat = format
                        saveLauncher.launch("$baseName.${format.extension}")
                    }) {
                        Icon(
                            painterResource(R.drawable.ic_action_save),
                            stringResource(R.string.action_save_ext, format.extension)
                        )
                    }
                }
            }
        },
        confirmButton = {
            TactileTextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.action_close))
            }
        }
    )
}

@Composable
internal fun memoryText(megabytes: Int): String =
    if (megabytes >= 1024) {
        stringResource(R.string.transcribe_stats_gb, megabytes / 1024f)
    } else {
        stringResource(R.string.transcribe_stats_mb, megabytes)
    }

@Composable
private fun memoryOrDash(megabytes: Int): String = if (megabytes > 0) memoryText(megabytes) else "—"

private fun rtfText(metrics: TranscriptionMetrics): String =
    metrics.rtf?.let { String.format(Locale.ROOT, "%.2f", it) } ?: "—"

// The engine only starts reporting once decoding is done and the model is loaded, so the bar spins
// until then rather than sitting at a misleading zero. The line underneath doubles as the promise
// that walking away is safe — the run keeps going in the notification.
@Composable
private fun RunProgress(t: TranscribeUi) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    Column(Modifier.fillMaxWidth()) {
        if (t.percent < 0) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            LinearProgressIndicator(
                progress = { t.percent.coerceIn(0, 100) / 100f },
                drawStopIndicator = {},
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Text(
                if (t.etaMs != null) {
                    stringResource(R.string.transcribing_pct_eta, t.percent, remaining(context, t.etaMs))
                } else {
                    stringResource(R.string.transcribing_pct, t.percent)
                },
                fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, color = cs.primary
            )
        }
        Spacer(Modifier.height(6.dp))
        Text(
            stringResource(R.string.transcribe_background_hint),
            fontSize = 11.5.sp, color = cs.onSurfaceVariant, lineHeight = 16.sp
        )
    }
}

// Plain text, or one of the timestamped formats. The pick drives the view as well as the export,
// so what is copied or saved is what was on screen.
@Composable
private fun FormatPicker(
    selected: TranscriptFormat,
    onSelect: (TranscriptFormat) -> Unit,
    formats: List<TranscriptFormat>
) {
    val cs = MaterialTheme.colorScheme
    @OptIn(ExperimentalLayoutApi::class)
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        formats.forEach { format ->
            val on = format == selected
            Surface(
                color = if (on) cs.primary else cs.surfaceContainer,
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier.clickableRow(RoundedCornerShape(20.dp)) { onSelect(format) }
            ) {
                Text(
                    format.name, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.5.sp,
                    color = if (on) cs.onPrimary else cs.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun LanguageEntry(onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainer, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp).clickableRow(RoundedCornerShape(16.dp), onClick)
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                Text("🌐", fontSize = 18.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.lang_entry_title), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
                Text(stringResource(R.string.lang_entry_sub), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant, lineHeight = 16.sp)
            }
            Spacer(Modifier.width(16.dp))
            Text("›", fontSize = 22.sp, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun TinyAsrLanguageEntry(
    language: TinyAsrLanguage,
    modelName: String,
    enabled: Boolean,
    onPick: (TinyAsrLanguage) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    val pack = TinyAsrAssets.pack(modelName) ?: return
    var show by rememberSaveable(modelName) { mutableStateOf(false) }
    fun nameRes(option: TinyAsrLanguage): Int = when (option) {
        TinyAsrLanguage.Auto -> R.string.lang_auto
        TinyAsrLanguage.English -> R.string.lang_english
        TinyAsrLanguage.Russian -> R.string.lang_russian
        TinyAsrLanguage.Ukrainian -> R.string.lang_ukrainian
        TinyAsrLanguage.Hindi -> R.string.lang_hindi
        TinyAsrLanguage.Marathi -> R.string.lang_marathi
        TinyAsrLanguage.Urdu -> R.string.lang_urdu
        TinyAsrLanguage.Invalid -> R.string.tinyasr_language_invalid
    }
    Surface(
        color = cs.surfaceContainer, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 14.dp)
            .clickableRow(RoundedCornerShape(16.dp)) { if (enabled) show = true }
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.tinyasr_language), fontSize = 14.sp, fontWeight = FontWeight.Bold,
                    color = if (enabled) cs.onSurface else cs.onSurfaceVariant)
                Text(pack.displayName + " · " + stringResource(nameRes(language)), fontSize = 12.sp, color = cs.onSurfaceVariant)
            }
            Spacer(Modifier.width(16.dp))
            Text("›", fontSize = 22.sp, color = cs.onSurfaceVariant)
        }
    }
    if (show && enabled) {
        AlertDialog(
            onDismissRequest = { show = false },
            title = { Text(stringResource(R.string.tinyasr_language)) },
            text = {
                Column(Modifier.selectableGroup()) {
                    Text(stringResource(if (pack.allowsAuto) R.string.tinyasr_language_hint else R.string.tinyasr_language_manual_hint), color = cs.onSurfaceVariant, fontSize = 12.5.sp)
                    pack.languageChoices.forEach { option ->
                        Row(
                            Modifier.fillMaxWidth().selectable(
                                selected = language == option,
                                onClick = { onPick(option); show = false },
                                role = Role.RadioButton
                            ).padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(selected = language == option, onClick = null)
                            Spacer(Modifier.width(10.dp))
                            Text(stringResource(nameRes(option)), fontSize = 15.sp)
                        }
                    }
                }
            },
            confirmButton = { TactileTextButton(onClick = { show = false }) { Text(stringResource(R.string.action_close)) } }
        )
    }
}

// Finding the speech first needs a detector of its own, so the switch downloads it once and only
// then takes effect. Off by default: it is a second pass over the audio and a second copy of the
// speech in memory, which a short voice message has nothing to gain from.
@Composable
private fun SkipSilenceEntry(state: ScribUiState, onToggle: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val busy = state.vadProgress >= 0
    val usable = state.vadSupported
    Surface(
        color = cs.surfaceContainer, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
            .clickableRow(RoundedCornerShape(16.dp)) { if (!busy && usable) onToggle(!state.skipSilence) }
    ) {
        Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                Text("🤫", fontSize = 18.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.vad_entry_title), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = if (usable) cs.onSurface else cs.onSurfaceVariant)
                Text(
                    when {
                        !usable -> stringResource(R.string.vad_entry_unsupported)
                        busy -> stringResource(R.string.vad_entry_downloading, state.vadProgress)
                        else -> stringResource(R.string.vad_entry_sub)
                    },
                    fontSize = 12.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant, lineHeight = 16.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            TactileSwitch(checked = state.skipSilence && usable, enabled = !busy && usable, onCheckedChange = { onToggle(it) })
        }
    }
}

@Composable
private fun KeyboardToggleEntry(enabled: Boolean, onToggle: (Boolean) -> Unit, title: Int, subtitle: Int, glyph: String = "🎙️") {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainer, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
            .clickableRow(RoundedCornerShape(16.dp)) { onToggle(!enabled) }
    ) {
        Row(
            Modifier.padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                Text(glyph, fontSize = 18.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    stringResource(title),
                    fontSize = 14.sp, fontWeight = FontWeight.Bold, color = cs.onSurface
                )
                Text(
                    stringResource(subtitle),
                    fontSize = 12.sp, fontWeight = FontWeight.Medium,
                    color = cs.onSurfaceVariant, lineHeight = 16.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            TactileSwitch(checked = enabled, onCheckedChange = onToggle)
        }
    }
}

// Reading the process's own memory is a trip into the system server, twice a second, while the
// model is loaded and the phone is already the tightest it will be. It buys the live speed and
// memory figures, so it stays on by default — but it is the one moving part a user may want to
// weigh against the run, and a phone with little to spare may rather not pay for it at all.
@Composable
private fun LiveStatsEntry(enabled: Boolean, onToggle: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainer, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
            .clickableRow(RoundedCornerShape(16.dp)) { onToggle(!enabled) }
    ) {
        Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                Text("📈", fontSize = 18.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.live_stats_entry_title), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
                Text(
                    if (enabled) stringResource(R.string.live_stats_entry_on)
                    else stringResource(R.string.live_stats_entry_sub),
                    fontSize = 12.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant, lineHeight = 16.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            TactileSwitch(checked = enabled, onCheckedChange = { onToggle(it) })
        }
    }
}
@Composable
private fun KeyboardStatsEntry(state: ScribUiState, onToggle: (Boolean) -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainer, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)
            .clickableRow(RoundedCornerShape(16.dp)) { onToggle(!state.keyboardStats) }
    ) {
        Row(Modifier.padding(start = 16.dp, end = 12.dp, top = 14.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                Text("📊", fontSize = 18.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.ime_stats_title), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
                Text(
                    if (state.keyboardStats) stringResource(
                        R.string.ime_stats_line,
                        state.keyboardUsage.sessions,
                        state.keyboardUsage.words,
                        elapsed(state.keyboardUsage.timeMs)
                    ) else stringResource(R.string.ime_stats_sub),
                    fontSize = 12.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant, lineHeight = 16.sp
                )
            }
            Spacer(Modifier.width(8.dp))
            TactileSwitch(checked = state.keyboardStats, onCheckedChange = { onToggle(it) })
        }
    }
}
@Composable
private fun DictionaryEntry(enabled: Boolean, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainer, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).clickableRow(RoundedCornerShape(16.dp), onClick)
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                Text("\uD83D\uDCDD", fontSize = 18.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.dict_entry_title), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
                Text(
                    stringResource(if (enabled) R.string.dict_entry_on else R.string.dict_entry_sub),
                    fontSize = 12.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant, lineHeight = 16.sp
                )
            }
            Spacer(Modifier.width(16.dp))
            Text("›", fontSize = 22.sp, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun BenchmarkEntry(runs: List<BenchmarkRun>, onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val latest = runs.firstOrNull()
    val subtitle = if (latest == null) {
        stringResource(R.string.benchmark_history_empty)
    } else {
        stringResource(
            R.string.benchmark_latest,
            latest.modelName ?: "—",
            rtfText(latest.metrics),
            memoryText(latest.metrics.peakPssMb)
        )
    }
    Surface(
        color = cs.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).clickableRow(RoundedCornerShape(16.dp), onClick)
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                Text("↗", fontSize = 18.sp, fontWeight = FontWeight.Bold, color = cs.primary)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.benchmark_history), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
                Text(subtitle, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant, lineHeight = 16.sp)
            }
            Spacer(Modifier.width(16.dp))
            Text("›", fontSize = 22.sp, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
private fun BenchmarkHistoryDialog(
    runs: List<BenchmarkRun>,
    onDismiss: () -> Unit,
    onOpenFullscreen: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = cs.background,
        tonalElevation = 0.dp,
        title = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.benchmark_history), modifier = Modifier.weight(1f))
                TactileIconButton(onClick = onOpenFullscreen) {
                    Icon(
                        painterResource(R.drawable.ic_fullscreen),
                        contentDescription = stringResource(R.string.benchmark_fullscreen),
                        tint = cs.primary
                    )
                }
            }
        },
        text = {
            if (runs.isEmpty()) {
                Text(stringResource(R.string.benchmark_history_empty), fontSize = 13.sp, color = cs.onSurfaceVariant)
            } else {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    runs.forEach { run ->
                        BenchmarkRunCard(run, Modifier.padding(bottom = 8.dp))
                    }
                }
            }
        },
        confirmButton = { TactileTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } }
    )
}

@Composable
private fun ChangelogDialog(releases: List<Changelog.Release>, onDismiss: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = cs.background,
        tonalElevation = 0.dp,
        title = { Text(stringResource(R.string.whats_new_entry_title)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                releases.forEachIndexed { i, release ->
                    Text(
                        release.version,
                        fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, color = cs.primary,
                        modifier = Modifier.padding(top = if (i == 0) 0.dp else 14.dp, bottom = 4.dp)
                    )
                    release.lines.forEach { line ->
                        Text(line, fontSize = 12.5.sp, lineHeight = 18.sp, color = cs.onSurfaceVariant)
                    }
                }
            }
        },
        confirmButton = { TactileTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } }
    )
}

@Composable
private fun WhatsNewDialog(release: Changelog.Release, onClose: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onClose,
        containerColor = cs.background,
        tonalElevation = 0.dp,
        title = { Text(stringResource(R.string.whats_new_title, release.version)) },
        text = {
            Column {
                release.lines.forEach { line ->
                    Text(line, fontSize = 13.sp, lineHeight = 19.sp, color = cs.onSurfaceVariant)
                }
            }
        },
        confirmButton = { TactileTextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) } }
    )
}

@Composable
private fun ChangelogEntry(onClick: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainer, shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).clickableRow(RoundedCornerShape(16.dp), onClick)
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(24.dp), contentAlignment = Alignment.Center) {
                Text("✨", fontSize = 18.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.whats_new_entry_title), fontSize = 14.sp, fontWeight = FontWeight.Bold, color = cs.onSurface)
                Text(stringResource(R.string.whats_new_entry_sub), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant, lineHeight = 16.sp)
            }
            Spacer(Modifier.width(16.dp))
            Text("›", fontSize = 22.sp, color = cs.onSurfaceVariant)
        }
    }
}

@Composable
internal fun BenchmarkRunCard(run: BenchmarkRun, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surfaceContainer,
        shape = RoundedCornerShape(14.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        run.modelName ?: "—",
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        run.fileName,
                        fontSize = 11.sp,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    benchmarkTimestamp(run.timestampMs),
                    fontSize = 10.sp,
                    color = cs.onSurfaceVariant,
                    maxLines = 1
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BenchmarkMetric(
                    stringResource(R.string.benchmark_column_rtf),
                    rtfText(run.metrics),
                    Modifier.weight(1f)
                )
                BenchmarkMetric(
                    stringResource(R.string.benchmark_column_load),
                    elapsed(run.metrics.modelLoadMs),
                    Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BenchmarkMetric(
                    stringResource(R.string.benchmark_column_model_pss),
                    memoryOrDash(run.metrics.modelPssMb),
                    Modifier.weight(1f)
                )
                BenchmarkMetric(
                    stringResource(R.string.benchmark_column_peak),
                    memoryOrDash(run.metrics.peakPssMb),
                    Modifier.weight(1f)
                )
            }
            Spacer(Modifier.height(6.dp))
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                BenchmarkMetric(
                    stringResource(R.string.benchmark_column_model_delta),
                    memoryOrDash(run.metrics.modelMemoryDeltaMb),
                    Modifier.weight(1f)
                )
                BenchmarkMetric(
                    stringResource(R.string.benchmark_column_free),
                    memoryOrDash(run.metrics.freeRamMb),
                    Modifier.weight(1f)
                )
            }
        }
    }
}

private fun benchmarkTimestamp(timestampMs: Long): String {
    val date = Date(timestampMs)
    return if (DateUtils.isToday(timestampMs)) {
        DateFormat.getTimeInstance(DateFormat.SHORT).format(date)
    } else {
        DateFormat.getDateInstance(DateFormat.SHORT).format(date)
    }
}

@Composable
private fun BenchmarkMetric(label: String, value: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surface,
        shape = RoundedCornerShape(10.dp),
        modifier = modifier
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 8.dp)) {
            Text(
                label,
                fontSize = 10.sp,
                fontWeight = FontWeight.Medium,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                value,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                color = cs.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// Every custom key occupies this height whether it is being read or edited, so switching one to
// an edit field never resizes the row the list has already placed.
private val ROW_HEIGHT = 56.dp

// The same white row the keys live in, only empty and adding rather than holding one: a new key
// is typed and confirmed in one place, in the same shape as what is being edited.
@Composable
private fun AddKeyRow(
    value: String,
    onValueChange: (String) -> Unit,
    enabled: Boolean,
    spaceEnabled: Boolean,
    enterEnabled: Boolean,
    onAdd: () -> Unit,
    onAddSpace: () -> Unit,
    onAddEnter: () -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        color = cs.surface,
        shape = RoundedCornerShape(14.dp),
        // The same bottom spacing every key row keeps below itself, so it sits in line with them.
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).height(ROW_HEIGHT)
    ) {
        Row(
            Modifier.padding(start = 8.dp, end = 4.dp).fillMaxHeight(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            KeyField(
                value = value,
                onValueChange = onValueChange,
                hint = stringResource(R.string.ime_custom_keys_add_hint),
                modifier = Modifier.weight(1f),
                onDone = onAdd
            )
            Spacer(Modifier.width(2.dp))
            KeyActionButton(
                icon = R.drawable.ic_add,
                description = stringResource(R.string.ime_custom_keys_add),
                tint = cs.primary,
                enabled = enabled,
                onClick = onAdd
            )
            Spacer(Modifier.width(2.dp))
            KeyWordButton(
                label = stringResource(R.string.ime_custom_key_space_name),
                enabled = spaceEnabled,
                onClick = onAddSpace
            )
            Spacer(Modifier.width(2.dp))
            KeyWordButton(
                label = stringResource(R.string.ime_custom_key_enter_name),
                enabled = enterEnabled,
                onClick = onAddEnter
            )
        }
    }
}

// The field of an edit or an add row: one height, one alignment, no decoration box of its own.
@Composable
private fun KeyField(
    value: String,
    onValueChange: (String) -> Unit,
    hint: String,
    onDone: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    Box(
        modifier
            .height(40.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(cs.surfaceContainerHighest)
            .padding(horizontal = 10.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = TextStyle(
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                color = cs.onSurface
            ),
            cursorBrush = SolidColor(cs.primary),
            modifier = Modifier.fillMaxWidth(),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() })
        )
        if (value.isEmpty()) {
            Text(
                hint,
                fontSize = 15.sp,
                fontWeight = FontWeight.Normal,
                color = cs.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

// One key per row: the text on the left, order and edit actions on the right.

@Composable
private fun CustomKeyRow(
    key: String,
    editing: Boolean,
    editText: String,
    onEditTextChange: (String) -> Unit,
    confirmEnabled: Boolean,
    onConfirmEdit: () -> Unit,
    actionsEnabled: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onStartEdit: () -> Unit,
    onCancelEdit: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val labelRes = KeyboardLayouts.labelRes(key)
    val label = labelRes?.let { stringResource(it) } ?: key
    Surface(
        color = cs.surface,
        shape = RoundedCornerShape(14.dp),
        // Both states measure the same: an edit field that grows on focus makes the row jump.
        modifier = modifier.fillMaxWidth().padding(bottom = 8.dp).height(ROW_HEIGHT)
    ) {
        if (editing) {
                // The same left inset as the text of a plain row, and the same right inset as its
                // last action, so swapping states moves nothing.
                Row(
                    Modifier.padding(start = 8.dp, end = 4.dp).fillMaxHeight(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    KeyField(
                        value = editText,
                        onValueChange = onEditTextChange,
                        hint = key,
                        modifier = Modifier.weight(1f),
                        onDone = onConfirmEdit
                    )
                    Spacer(Modifier.width(2.dp))
                KeyActionButton(
                    icon = R.drawable.ic_check,
                    description = stringResource(R.string.action_save),
                    tint = cs.primary,
                    enabled = confirmEnabled,
                    onClick = onConfirmEdit
                )
                KeyActionButton(
                    icon = R.drawable.ic_close,
                    description = stringResource(R.string.action_cancel),
                    enabled = true,
                    onClick = onCancelEdit
                )
            }
        } else {
            Row(
                Modifier.padding(start = 14.dp, end = 4.dp).fillMaxHeight(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    label,
                    modifier = Modifier.weight(1f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                KeyActionButton(
                    icon = R.drawable.ic_chevron_up,
                    description = stringResource(R.string.ime_custom_keys_move_up, label),
                    enabled = actionsEnabled && canMoveUp,
                    onClick = onMoveUp
                )
                KeyActionButton(
                    icon = R.drawable.ic_chevron_down,
                    description = stringResource(R.string.ime_custom_keys_move_down, label),
                    enabled = actionsEnabled && canMoveDown,
                    onClick = onMoveDown
                )
                if (labelRes == null) {
                    KeyActionButton(
                        icon = R.drawable.ic_edit,
                        description = stringResource(R.string.ime_custom_keys_edit, label),
                        enabled = actionsEnabled,
                        onClick = onStartEdit
                    )
                }
                KeyActionButton(
                    icon = R.drawable.ic_close,
                    description = stringResource(R.string.ime_custom_keys_delete, label),
                    enabled = actionsEnabled,
                    onClick = onDelete
                )
            }
        }
    }
}

@Composable
private fun KeyActionButton(
    icon: Int,
    description: String,
    enabled: Boolean,
    onClick: () -> Unit,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant
) {
    TactileIconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(40.dp)
    ) {
        Icon(
            painterResource(icon),
            contentDescription = description,
            tint = tint,
            modifier = Modifier.size(22.dp)
        )
    }
}

// The word-labelled sibling of KeyActionButton for the two special keys: their labels are words,
// so the button widens to hold them instead of clipping like a fixed icon slot would.
@Composable
private fun KeyWordButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(20.dp))
            .clickable(enabled = enabled, onClick = withTapFeedback(onClick))
            .padding(horizontal = 8.dp, vertical = 12.dp)
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant
                .copy(alpha = if (enabled) 1f else 0.38f)
        )
    }
}

@Composable
private fun LanguageDialog(onDismiss: () -> Unit, onPick: (LanguageOption?) -> Unit) {
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.your_language)) },
        text = {
            Column {
                Text(
                    stringResource(R.string.lang_dialog_hint),
                    fontSize = 12.5.sp, color = cs.onSurfaceVariant, lineHeight = 17.sp
                )
                Spacer(Modifier.height(6.dp))
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Column(
                        Modifier.fillMaxWidth().clickableRow(RectangleShape) { onPick(null) }.padding(vertical = 10.dp)
                    ) {
                        Text(stringResource(R.string.lang_auto), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                        Text(stringResource(R.string.lang_auto_sub), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant)
                    }
                    LanguageCatalog.LANGUAGES.forEach { lang ->
                        Column(
                            Modifier.fillMaxWidth().clickableRow(RectangleShape) { onPick(lang) }.padding(vertical = 10.dp)
                        ) {
                            Text(stringResource(lang.nameRes), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface)
                            Text(stringResource(lang.noteRes), fontSize = 12.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = { TactileTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } }
    )
}

@Composable
private fun ModelSwitchDialog(rows: List<ModelRow>, onDismiss: () -> Unit, onUse: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.switch_model_title)) },
        text = {
            Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                rows.forEach { row ->
                    Row(
                        Modifier.fillMaxWidth().clickableRow(RectangleShape) { onUse(row.id) }.padding(vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                row.name,
                                fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = cs.onSurface,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            Text(row.badge, fontSize = 12.sp, fontWeight = FontWeight.Medium, color = cs.onSurfaceVariant)
                        }
                        if (row.state == RowState.Active) {
                            Pill(stringResource(R.string.active_pill), cs.primary, cs.onPrimary)
                        }
                    }
                }
            }
        },
        confirmButton = { TactileTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_close)) } }
    )
}

@Composable
private fun AddUrlDialog(onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hf_dialog_title)) },
        text = {
            Column {
                Text(stringResource(R.string.hf_dialog_body), fontSize = 13.sp)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(value = text, onValueChange = { text = it }, singleLine = false, placeholder = { Text(stringResource(R.string.hf_placeholder)) })
            }
        },
        confirmButton = { TactileTextButton(onClick = { if (text.isNotBlank()) onConfirm(text.trim()) }) { Text(stringResource(R.string.action_download)) } },
        dismissButton = { TactileTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } }
    )
}

@Composable
private fun Modifier.clickableRow(shape: Shape, onClick: () -> Unit): Modifier =
    this.clip(shape).clickable(onClick = withTapFeedback(onClick))

private fun openDictionary(context: android.content.Context) {
    runCatching {
        context.startActivity(
            Intent().setClassName(
                context.packageName,
                "org.scrib.transcriber.DictionaryActivity"
            )
        )
    }
}

internal fun queryDisplayName(context: android.content.Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, null, null, null, null)?.use { c ->
        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
        if (i >= 0 && c.moveToFirst()) c.getString(i) else null
    }
}.getOrNull()
