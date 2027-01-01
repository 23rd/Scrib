package org.scrib.transcriber

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel

class MainActivity : ComponentActivity() {

    private val sharedVm: ScribViewModel by viewModels()

    private var pendingMicrophone = false
    private var pendingExternalFile by mutableStateOf<Uri?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Only on the first creation: a recreation (rotation) must not restart the work.
        if (savedInstanceState == null) {
            handleIncomingIntent(intent)
        } else {
            pendingExternalFile = savedInstanceState.getString(STATE_EXTERNAL_FILE)?.let(Uri::parse)
                ?.takeIf(::hasExternalReadGrant)
        }
        setContent {
            ScribTheme {
                val vm: ScribViewModel = viewModel()
                val lifecycleOwner = LocalLifecycleOwner.current
                DisposableEffect(lifecycleOwner) {
                    val observer = LifecycleEventObserver { _, event ->
                        if (event == Lifecycle.Event.ON_RESUME) {
                            vm.refresh()
                        }
                    }
                    lifecycleOwner.lifecycle.addObserver(observer)
                    onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
                }
                val state by vm.state.collectAsState()
                val recording by vm.recording.collectAsState()
                val transcription by vm.transcription.collectAsState()
                var showAbout by rememberSaveable { mutableStateOf(false) }
                val externalFile = pendingExternalFile
                LaunchedEffect(externalFile) {
                    if (externalFile != null) showAbout = false
                }
                if (showAbout) {
                    BackHandler { showAbout = false }
                    AboutScreen(onBack = { showAbout = false })
                } else {
                    ScribScreen(
                        state = state,
                        onDownload = vm::download,
                        onCancel = vm::cancel,
                        onUse = vm::activate,
                        onDelete = vm::delete,
                        onAddUrl = vm::addCustom,
                        onImport = vm::importModel,
                        onImportExternal = vm::importExternalModel,
                        onSelfTest = vm::selfTest,
                        onBenchmarkFile = vm::benchmarkFile,
                        onCancelBenchmark = vm::cancelBenchmark,
                        onPickLanguage = vm::setupForLanguage,
                        onTinyAsrLanguage = vm::setTinyAsrLanguage,
                        onSkipSilence = vm::setSkipSilence,
                        onLiveStats = vm::setLiveStats,
                        onTranscribeAfterStop = vm::setTranscribeAfterStop,
                        onPauseMediaOnRecording = vm::setPauseMediaOnRecording,
                        onKeyboardStats = vm::setKeyboardStats,
                        onKeyboardAutoListen = vm::setKeyboardAutoListen,
                        onKeyboardKeepOpen = vm::setKeyboardKeepOpen,
                        onKeyboardDeleteWords = vm::setKeyboardDeleteWords,
                        onKeyboardSelectFinal = vm::setKeyboardSelectFinal,
                        onKeyboardHeight = vm::setKeyboardHeight,
                        onConfigureKeyboardLayouts = vm::setKeyboardLayouts,
                        onImportSherpa = vm::importSherpa,
                        sherpaPlugin = SherpaPlugins.plugin,
                        endpointPlugin = EndpointPlugins.plugin,
                        onEndpointChanged = vm::refresh,
                        recording = recording,
                        onStartRecording = vm::startRecording,
                        onSetRecordingPaused = vm::setRecordingPaused,
                        onStopRecording = vm::stopRecording,
                        onCancelRecording = vm::cancelRecording,
                        transcription = transcription,
                        onTranscribeFiles = vm::transcribeFiles,
                        externalFile = externalFile,
                        onExternalFileHandled = { handled ->
                            if (pendingExternalFile == handled) pendingExternalFile = null
                        },
                        onCancelTranscription = vm::cancelTranscription,
                        onDismissTranscription = vm::dismissTranscription,
                        onSaveTranscript = vm::saveTranscript,
                        onTranscriptFormat = vm::setTranscriptFormat,
                        onDeleteHistory = vm::deleteHistoryEntry,
                        onRenameHistory = vm::renameHistoryEntry,
                        onClearHistory = vm::clearHistory,
                        onSaveHistoryFile = vm::saveHistoryEntryToFile,
                        onSaveReviewedCopy = vm::saveReviewedCopy,
                        onTogglePinned = vm::togglePinned,
                        benchmarkRuns = state.benchmarkRuns,
                        onAbout = { showAbout = true }
                    )
                }
            }
        }
    }

    // The app is often already running when the voice keyboard sends the user here, and then the
    // intent arrives without a fresh creation.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        pendingExternalFile?.let { outState.putString(STATE_EXTERNAL_FILE, it.toString()) }
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            val uri = intent.data ?: return
            if (!supportsExternalFile(uri.scheme, intent.type) || !hasExternalReadGrant(uri)) return
            pendingExternalFile = uri
            return
        }
        maybeTranscribeShared(intent)
        takeMicrophoneRequest(intent)
        takeOpenTabRequest(intent)
    }

    private fun hasExternalReadGrant(uri: Uri): Boolean {
        if (uri.scheme != "content" || uri.authority.isNullOrBlank()) return false
        return checkUriPermission(
            uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION
        ) == PackageManager.PERMISSION_GRANTED
    }

    // Asked for here rather than where the intent arrives: a request made while the activity is
    // still coming to the front is dropped without ever showing the dialog.
    override fun onResume() {
        super.onResume()
        if (!pendingMicrophone) {
            return
        }
        pendingMicrophone = false
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 0)
        }
    }

    // Remote recording keeps its existing record-then-upload flow. Local live recording
    // belongs to a microphone foreground service and outlives this activity.
    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            sharedVm.stopFileRecording()
        }
    }

    private fun maybeTranscribeShared(intent: Intent?) {
        val uris = when (intent?.action) {
            Intent.ACTION_SEND -> listOfNotNull(
                if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                }
            )
            Intent.ACTION_SEND_MULTIPLE -> {
                val shared: List<Uri>? = if (Build.VERSION.SDK_INT >= 33) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)
                }
                shared.orEmpty()
            }
            else -> emptyList()
        }
        if (uris.isEmpty() || !ModelManager.hasActiveModel(this)) {
            return
        }
        sharedVm.transcribeFiles(uris.map { it to queryDisplayName(this, it) })
    }

    // An input method has no activity of its own to ask from, so the voice keyboard sends the user
    // here for the one permission it cannot do without. The extra is consumed on arrival, or a
    // rotation would ask again.
    private fun takeMicrophoneRequest(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_REQUEST_MICROPHONE, false) != true) {
            return
        }
        intent.removeExtra(EXTRA_REQUEST_MICROPHONE)
        pendingMicrophone = true
    }

    private fun takeOpenTabRequest(intent: Intent?) {
        val name = intent?.getStringExtra(EXTRA_OPEN_TAB) ?: return
        intent.removeExtra(EXTRA_OPEN_TAB)
        AppNav.openTab(name)
    }

    companion object {
        private const val STATE_EXTERNAL_FILE = "scrib.externalFile"
        const val EXTRA_REQUEST_MICROPHONE = "org.scrib.transcriber.REQUEST_MICROPHONE"
        const val EXTRA_OPEN_TAB = "org.scrib.transcriber.OPEN_TAB"
    }
}
