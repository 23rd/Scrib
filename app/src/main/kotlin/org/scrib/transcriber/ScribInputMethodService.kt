package org.scrib.transcriber

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.ExtractedTextRequest
import android.view.inputmethod.InputConnection
import android.view.inputmethod.InputMethodManager
import android.text.TextUtils
import android.util.TypedValue
import android.widget.Button
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.ui.graphics.toArgb
import org.opentranscribe.api.ErrorType
import org.opentranscribe.api.ITranscriptionCallback
import org.opentranscribe.api.StreamRequest
import org.opentranscribe.api.TranscriptionError
import org.opentranscribe.api.TranscriptionRequest
import java.io.File
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.sqrt

// Scrib as a voice keyboard. A keyboard's microphone key switches to whichever input method
// declares a voice subtype, so this is the only way to be reachable from one; the text then lands
// in the field the user was already typing in, and the keyboard comes back when the take is done.
// Whisper decodes whole utterances, so words appear at the pauses rather than one at a time.
class ScribInputMethodService : InputMethodService() {

    private enum class Stage { Idle, Listening, Finishing, Restarting }

    private enum class Blocker { None, Microphone, Model }

    private val main = Handler(Looper.getMainLooper())
    private val background = Executors.newSingleThreadExecutor()

    private var view: DictationView? = null
    private var palette = KeyboardPalette(false, emptyMap())
    private var keyboardHeight = KeyboardHeight.STANDARD
    private var stage = Stage.Idle
    private var inputViewStarted = false
    private var automaticTake = false
    private var digitTake = false
    private var takeEngine: TranscriptionEngine? = null
    private var stream: AudioStream? = null
    private var microphone: MicrophoneStream? = null
    private var fileRecorder: VoiceRecorder? = null
    private var batchFile: File? = null
    private var batchCancellation: CancellationToken? = null
    private var captureClosed = false
    private var restartAfter: Int? = null
    private var restartAutomatic = false
    private val takeText = DictationTakeText()

    // What has already been put into the field, so a progress report only adds what is new.
    private var inserted = ""
    private var lastWordHapticAt = -WORD_HAPTIC_INTERVAL_MS

    // Bumped whenever a take ends, so a report from the one before it cannot reach the field.
    private var session = 0

    private var takeStartMs = 0L

    private var notice: String? = null
    private var digitNotice: String? = null
    private var keyboardTargetsCache: List<KeyboardLayoutTarget>? = null
    private var modelChoicesCache: List<ModelManager.ModelChoice>? = null

    private companion object {
        const val LINGER_AFTER_STOP_MS = 250L

        const val NOTICE_CHARS = 120
        const val WORD_HAPTIC_INTERVAL_MS = 180L
    }

    override fun onCreateInputView(): View {
        palette = keyboardPalette(this)
        keyboardHeight = effectiveKeyboardHeight()
        val fresh = DictationView(this, palette, keyboardHeight)
        fresh.onRecord = { act() }
        fresh.onRestart = { restart() }
        fresh.onDictateDigits = { act(digits = true) }
        fresh.onKeyboard = { leave() }
        fresh.onKeyboardLayout = { target -> leave(target) }
        fresh.onBackspace = { deletePrevious() }
        fresh.onDialPadBackspace = { sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL) }
        fresh.onCustomKey = { snippet -> insertCustom(snippet) }
        fresh.onModel = { key -> selectModel(key) }
        view = fresh
        return fresh
    }

    override fun onStartInput(info: EditorInfo?, restarting: Boolean) {
        // A restart can change InputType even while the keyboard window remains on screen.
        // Cancel and invalidate the previous take before reports can reach the new editor.
        if (!restarting || automaticTake || digitTake || batchFile != null || stage == Stage.Restarting) abandon()
        else takeText.invalidate()
        if (!restarting) view?.closeDialPad()
        super.onStartInput(info, restarting)
    }

    override fun onFinishInput() {
        abandon()
        super.onFinishInput()
    }

    override fun onUnbindInput() {
        abandon()
        super.onUnbindInput()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        if (view != null && (palette != keyboardPalette(this) || keyboardHeight != effectiveKeyboardHeight())) {
            setInputView(onCreateInputView())
        }
        paintSystemKeys()
        notice = null
        digitNotice = null
        keyboardTargetsCache = null
        modelChoicesCache = null
        render()
        if (inputViewStarted) return
        inputViewStarted = true
        if (!restarting && stage == Stage.Idle && ModelManager.keyboardAutoListen(this) &&
            KeyboardAutoListenPolicy.allowsEditor(info?.inputType, info?.imeOptions ?: 0, currentInputConnection != null) &&
            blocker() == Blocker.None
        ) listen(automatic = true)
    }

    private fun effectiveKeyboardHeight(): KeyboardHeight =
        ModelManager.keyboardHeight(this).forScreen(resources.configuration.screenHeightDp)

    override fun onFinishInputView(finishingInput: Boolean) {
        super.onFinishInputView(finishingInput)
        view?.closeDialPad()
        abandon()
        inputViewStarted = false
    }

    override fun onWindowHidden() {
        view?.closeDialPad()
        if (automaticTake || digitTake || batchFile != null || stage == Stage.Restarting) abandon()
        inputViewStarted = false
        super.onWindowHidden()
    }

    // Never take over the whole screen: the field being dictated into is the point.
    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onWindowShown() {
        super.onWindowShown()
        keyboardTargetsCache = null
        modelChoicesCache = null
        render()
        paintSystemKeys()
    }

    // Gesture navigation draws the system's own hide and switcher keys inside the bottom of this
    // window, and their colour is picked from what the window declares — left alone they come out
    // white on a light keyboard.
    private fun paintSystemKeys() {
        val window = window?.window ?: return
        val night = palette.dark
        @Suppress("DEPRECATION")
        window.navigationBarColor = palette.color(this, R.color.ime_background)
        if (Build.VERSION.SDK_INT >= 30) {
            window.insetsController?.setSystemBarsAppearance(
                if (night) 0 else WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            )
            return
        }
        val decor = window.decorView
        @Suppress("DEPRECATION")
        decor.systemUiVisibility = if (night) {
            decor.systemUiVisibility and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
        } else {
            decor.systemUiVisibility or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
        }
    }

    override fun onDestroy() {
        abandon()
        background.shutdown()
        view = null
        super.onDestroy()
    }

    private fun act(digits: Boolean = false) {
        if (BenchmarkBatchGate.isActive) return
        when (blocker()) {
            // An input method cannot ask for a permission itself, so the app is opened to do it.
            Blocker.Microphone -> openApp(requestMicrophone = true)
            Blocker.Model -> openApp(requestMicrophone = false)
            Blocker.None -> when (stage) {
                Stage.Idle -> listen(digits = digits)
                Stage.Listening -> finish()
                Stage.Finishing, Stage.Restarting -> Unit
            }
        }
    }

    // A model picked here is the one the next take loads: the engine reads the active model for
    // every utterance, so nothing has to be reopened or restarted.
    private fun selectModel(key: String) {
        if (stage != Stage.Idle) {
            return
        }
        ModelManager.setActive(this, key)
        modelChoicesCache = null
        StateLog.log("ime model active: $key")
        render()
    }

    private fun listen(automatic: Boolean = false, digits: Boolean = false) {
        if (BenchmarkBatchGate.isActive || RecordingForegroundService.state.value != null) return
        if (digits && currentInputConnection == null) return
        val id = session
        if (digits) digitNotice = null else notice = null
        inserted = ""
        takeText.clear()
        captureClosed = false
        lastWordHapticAt = -WORD_HAPTIC_INTERVAL_MS
        val request = StreamRequest()
        request.sampleRate = MicrophoneStream.SAMPLE_RATE
        request.channels = 1
        val digitLanguage = if (digits) ModelManager.language(this) else null
        if (digits) request.languageHint = digitLanguage
        val engine = if (automatic) {
            TranscriptionEngine.forAutomaticKeyboard(this) ?: return
        } else {
            TranscriptionEngine.get(applicationContext)
        }
        if (automatic && EndpointPlugins.plugin?.isActive(this) == true) return
        if (!digits && ModelManager.transcribeAfterStop(this)) {
            listenToFile(engine, id, automatic)
            return
        }
        lateinit var audio: AudioStream
        val selectedLanguage = ModelManager.language(this)
        val formatNumbers = !digits && !automatic && Dictionary.numberNormalizationEnabled(this) &&
            (selectedLanguage.isNullOrEmpty() || selectedLanguage == "auto" ||
                NumberNormalization.isEnglish(selectedLanguage))
        val callback = report(id, digits, formatNumbers = formatNumbers) {
            audio.resultLanguage() ?: selectedLanguage.takeIf { formatNumbers }
        }
        audio = if (digits) {
            engine.openRecordingStream(request, callback, applyWordReplacements = false)
        } else {
            engine.openStream(request, callback)
        }
        // This stream is bound to a concrete local engine; never resolve the generic route
        // again for an automatic take, even if model selection changes during construction.
        if (automatic && EndpointPlugins.plugin?.isActive(this) == true) {
            audio.cancel()
            return
        }
        takeEngine = engine
        val capture = MicrophoneStream(
            this,
            audio,
            onLevel = { level -> main.post { if (id == session) view?.push(level) } },
            // The microphone dying mid-take is not a reason to lose what it already caught.
            onFailure = { main.post { if (id == session) finish() } },
            onClosed = { main.post {
                if (id == session) captureClosed = true
                if (restartAfter == id && stage == Stage.Restarting) completeRestart()
            } }
        )
        audio.start()
        if (!capture.start()) {
            audio.cancel()
            reset()
            if (digits) digitNotice = getString(R.string.record_failed) else notice = getString(R.string.record_failed)
            render()
            return
        }
        stream = audio
        microphone = capture
        takeStartMs = System.currentTimeMillis()
        ModelManager.addKeyboardSession(this)
        automaticTake = automatic
        digitTake = digits
        stage = Stage.Listening
        render()
    }

    // The optional mode writes only to a private temporary file. No engine is called until Stop.
    private fun listenToFile(engine: TranscriptionEngine, id: Int, automatic: Boolean) {
        val recorder = VoiceRecorder(this)
        var file: File? = null
        try {
            val dir = File(cacheDir, "dictation-recordings").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            file = File.createTempFile("dictation-", ".m4a", dir)
            recorder.start(file)
        } catch (e: Throwable) {
            file?.delete()
            reset()
            notice = getString(R.string.record_failed)
            render()
            return
        }
        batchFile = file
        fileRecorder = recorder
        takeEngine = engine
        takeStartMs = System.currentTimeMillis()
        ModelManager.addKeyboardSession(this)
        automaticTake = automatic
        stage = Stage.Listening
        render()
        pollFileLevel(id, recorder)
    }

    private fun pollFileLevel(id: Int, recorder: VoiceRecorder) {
        if (id != session || stage != Stage.Listening || fileRecorder !== recorder) return
        view?.push(recorder.level())
        main.postDelayed({ pollFileLevel(id, recorder) }, 100L)
    }

    private fun transcribeFile(file: File) {
        val recorder = fileRecorder
        fileRecorder = null
        if (recorder?.stop() != true || file.length() == 0L) {
            settled(getString(R.string.record_empty))
            return
        }
        val engine = takeEngine ?: run {
            settled(getString(R.string.transcribe_failed))
            return
        }
        val token = CancellationToken()
        batchCancellation = token
        val id = session
        val hint = ModelManager.language(this)
        val request = TranscriptionRequest().apply { languageHint = hint }
        // File callbacks do not report detected language, so format only an explicit English hint.
        val formatNumbers = !automaticTake && Dictionary.numberNormalizationEnabled(this) &&
            NumberNormalization.isEnglish(hint)
        val callback = report(id, false, finalOnly = true, formatNumbers = formatNumbers) { hint }
        background.execute {
            try {
                if (!token.isCancelled) {
                    ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY).use {
                        engine.transcribe(it, request, callback, token)
                    }
                }
            } catch (e: Throwable) {
                if (!token.isCancelled) callback.onTranscriptionError(
                    transcriptionError(ErrorType.UNEXPECTED, e.message)
                )
            } finally {
                file.delete()
            }
        }
    }

    // Only undo this take's exact accepted text, not a manual edit or another editor.
    private fun restart() {
        if (stage != Stage.Listening || digitTake) return
        val connection = currentInputConnection ?: return
        val length = takeText.rollbackLength(cursor(connection)) { count ->
            runCatching { connection.getTextBeforeCursor(count, 0)?.toString() }.getOrNull()
        }
        if (length == null || (length > 0 &&
                !runCatching { connection.deleteSurroundingText(length, 0) }.getOrDefault(false))) {
            notice = getString(R.string.ime_restart_edited)
            render()
            return
        }
        val id = session
        val closed = captureClosed || batchFile != null
        val automatic = automaticTake
        abandon()
        restartAfter = id
        restartAutomatic = automatic
        stage = Stage.Restarting
        render()
        if (closed) completeRestart()
    }

    private fun completeRestart() {
        if (stage != Stage.Restarting) return
        val automatic = restartAutomatic
        restartAfter = null
        stage = Stage.Idle
        if (inputViewStarted && currentInputConnection != null && blocker() == Blocker.None) {
            listen(automatic = automatic)
        }
        render()
    }

    private fun cursor(connection: InputConnection): Int? =
        editorSelection(connection)?.takeIf { it.first == it.second }?.first

    private fun editorSelection(connection: InputConnection): Pair<Int, Int>? {
        val request = ExtractedTextRequest().apply {
            hintMaxChars = 1
            hintMaxLines = 1
        }
        val text = runCatching { connection.getExtractedText(request, 0) }.getOrNull() ?: return null
        if (text.selectionStart < 0 || text.selectionEnd < 0 || text.startOffset < 0 ||
            maxOf(text.selectionStart, text.selectionEnd) > Int.MAX_VALUE - text.startOffset
        ) return null
        return (text.startOffset + text.selectionStart) to (text.startOffset + text.selectionEnd)
    }

    private fun selectFinalTake() {
        if (stage != Stage.Finishing || !ModelManager.keyboardSelectFinal(this)) return
        val connection = currentInputConnection ?: return
        val editor = currentInputEditorInfo
        if (!KeyboardAutoListenPolicy.allowsEditor(editor?.inputType, editor?.imeOptions ?: 0, true)) return
        val range = takeText.selection(cursor(connection)) { count ->
            runCatching { connection.getTextBeforeCursor(count, 0)?.toString() }.getOrNull()
        } ?: return
        runCatching { connection.setSelection(range.start, range.end) }
    }

    // Closes the microphone and waits for the tail: the last utterance is still being decoded.
    private fun finish() {
        if (stage != Stage.Listening) {
            return
        }
        stage = Stage.Finishing
        ModelManager.addKeyboardTime(this, System.currentTimeMillis() - takeStartMs)
        render()
        batchFile?.let { file ->
            transcribeFile(file)
            return
        }
        val id = session
        main.postDelayed({
            if (id == session && stage == Stage.Finishing) {
                microphone?.stop()
                stream?.endOfStream()
                render()
            }
        }, LINGER_AFTER_STOP_MS)
    }

    // Drops the take, tail and all. The cancelled report that follows belongs to a spent session.
    private fun abandon() {
        if (stage == Stage.Idle) {
            return
        }
        if (stage == Stage.Listening) {
            ModelManager.addKeyboardTime(this, System.currentTimeMillis() - takeStartMs)
        }
        microphone?.stop()
        stream?.cancel()
        reset()
        render()
    }

    private fun reset() {
        session++
        restartAfter = null
        stage = Stage.Idle
        automaticTake = false
        digitTake = false
        stream = null
        batchCancellation?.cancel()
        batchCancellation = null
        fileRecorder?.stop()
        fileRecorder = null
        batchFile?.delete()
        batchFile = null
        // A stream may fail or settle by itself while the recorder is still running.
        microphone?.stop()
        microphone = null
        inserted = ""
        takeText.clear()
        takeStartMs = 0
        view?.resetMeter()
        val engine = takeEngine
        takeEngine = null
        if (engine != null) releaseModel(engine)
    }

    private fun settled(message: String?, digits: Boolean = false) {
        val complete = stage == Stage.Finishing && message == null
        batchCancellation = null
        reset()
        if (digits) digitNotice = message else notice = message
        render()
        if (complete && !digits && !ModelManager.keyboardKeepOpen(this)) {
            keyboard()
        }
    }

    private fun leave() {
        abandon()
        keyboard()
    }

    @Suppress("DEPRECATION")
    private fun leave(target: KeyboardLayoutTarget) {
        abandon()
        keyboardTargetsCache = null
        val current = keyboardTargets().firstOrNull { it.key == target.key }
        if (current == null) {
            keyboard()
            return
        }
        val switched = if (Build.VERSION.SDK_INT >= 28) {
            runCatching { switchInputMethod(current.imeId, current.subtype) }.isSuccess
        } else {
            val token = window?.window?.attributes?.token
            val manager = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
            token != null && manager != null && runCatching {
                manager.setInputMethodAndSubtype(token, current.imeId, current.subtype)
            }.isSuccess
        }
        if (!switched) {
            keyboard()
        }
    }

    // Nothing here may leave the user in a voice keyboard with no way to type.
    private fun keyboard() {
        if (Build.VERSION.SDK_INT >= 28) {
            if (switchToPreviousInputMethod() || switchToNextInputMethod(false)) {
                return
            }
        }
        val manager = getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
        if (manager != null) {
            manager.showInputMethodPicker()
        } else {
            requestHideSelf(0)
        }
    }

    private fun report(
        id: Int,
        digits: Boolean,
        finalOnly: Boolean = false,
        formatNumbers: Boolean = false,
        resultLanguage: () -> String?
    ) =
        object : ITranscriptionCallback.Stub() {

            override fun onTranscriptionProgress(text: String?) {
                // Validate the entire number first; a partial result must never reach the editor.
                if (digits || finalOnly || formatNumbers) return
                val value = text ?: return
                main.post { if (id == session) insert(value, progress = true) }
            }

            override fun onTranscriptionSegment(startMs: Long, endMs: Long, text: String?) {
            }

            override fun onTranscriptionResult(text: String?) {
                val value = text ?: ""
                val recognizedLanguage = if (digits || formatNumbers) resultLanguage() else null
                val formatted = if (formatNumbers) NumberNormalization.format(value, recognizedLanguage) else value
                main.post {
                    if (id == session) {
                        if (digits) {
                            val number = SpokenDigits.format(value, recognizedLanguage)
                            if (number == null) {
                                settled(getString(R.string.ime_digits_retry), digits = true)
                                return@post
                            }
                            if (currentInputConnection?.commitText(number, 1) == true) {
                                ModelManager.addKeyboardWords(this@ScribInputMethodService, number)
                            }
                        } else {
                            insert(formatted)
                            selectFinalTake()
                        }
                        val feedback = if (Build.VERSION.SDK_INT >= 30) {
                            HapticFeedbackConstants.CONFIRM
                        } else {
                            HapticFeedbackConstants.LONG_PRESS
                        }
                        view?.takeIf { it.isShown }?.performHapticFeedback(feedback)
                        settled(null, digits)
                    }
                }
            }

            override fun onTranscriptionError(error: TranscriptionError?) {
                val message = when (error?.type) {
                    ErrorType.CANCELLED -> null
                    ErrorType.MODEL_NOT_AVAILABLE -> getString(
                        if (BuildConfig.ENDPOINTS_ONLY) R.string.ime_needs_endpoint else R.string.ime_needs_model
                    )
                    else -> brief(error?.message) ?: getString(R.string.transcribe_failed)
                }
                main.post { if (id == session) settled(message, digits) }
            }
        }

    private fun brief(message: String?): String? {
        val text = message?.trim().orEmpty()
        if (text.isEmpty()) {
            return null
        }
        return if (text.length <= NOTICE_CHARS) text else text.take(NOTICE_CHARS).trimEnd() + "…"
    }

    // Progress carries everything recognised so far and only ever grows, so what is new is
    // whatever the field has not been given yet.
    private fun insert(text: String, progress: Boolean = false) {
        val connection = currentInputConnection ?: return
        val delta = if (text.startsWith(inserted)) text.substring(inserted.length) else text
        if (delta.isEmpty()) {
            return
        }
        val committed = spaced(connection, delta)
        val before = editorSelection(connection)
        if (!connection.commitText(committed, 1)) {
            takeText.invalidate()
            return
        }
        takeText.committed(committed, before?.first, before?.second)
        if (progress && delta.any(Char::isLetterOrDigit)) {
            val now = SystemClock.uptimeMillis()
            if (now - lastWordHapticAt >= WORD_HAPTIC_INTERVAL_MS) {
                lastWordHapticAt = now
                view?.takeIf { it.isShown }?.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            }
        }
        inserted = text
        ModelManager.addKeyboardWords(this, delta)
    }

    // A custom key inserts exactly what the user put there — no spacing, no tracking: it is
    // typing, not dictation, and the next progress delta still follows the last dictated text.
    private fun deletePrevious() {
        takeText.invalidate()
        val editor = currentInputEditorInfo
        val connection = currentInputConnection
        if (ModelManager.keyboardDeleteWords(this) && connection != null &&
            KeyboardAutoListenPolicy.allowsEditor(editor?.inputType, editor?.imeOptions ?: 0, true) &&
            connection.getSelectedText(0).isNullOrEmpty()
        ) {
            val before = connection.getTextBeforeCursor(KeyboardDeletion.CONTEXT_LIMIT, 0)
            val length = KeyboardDeletion.previousUnitLength(before)
            if (length > 0 && connection.deleteSurroundingText(length, 0)) return
        }
        sendDownUpKeyEvents(KeyEvent.KEYCODE_DEL)
    }

    private fun insertCustom(snippet: String) {
        if (snippet.isEmpty()) {
            return
        }
        takeText.invalidate()
        currentInputConnection?.commitText(KeyboardLayouts.insertText(snippet), 1)
    }

    // Dictation lands wherever the cursor was left, which is often right after a word.
    private fun spaced(connection: InputConnection, delta: String): String {
        if (inserted.isNotEmpty() || delta.first().isWhitespace()) {
            return delta
        }
        val before = connection.getTextBeforeCursor(1, 0)
        return if (before.isNullOrEmpty() || before.last().isWhitespace()) delta else " $delta"
    }

    // An input method is kept alive for as long as the user is typing, and a model resident there
    // is hundreds of megabytes the low-memory killer takes first. A run in the app is still using
    // it, though, and reloading under one would only cost that run its warm start.
    private fun releaseModel(engine: TranscriptionEngine) {
        try {
            background.execute {
                if (!TranscriptionRun.running) {
                    engine.releaseModel()
                }
            }
        } catch (ignore: Exception) {
        }
    }

    private fun blocker(): Blocker = when {
        checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
            Blocker.Microphone
        !ModelManager.hasActiveModel(this) -> Blocker.Model
        else -> Blocker.None
    }

    private fun openApp(requestMicrophone: Boolean) {
        val intent = Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_REQUEST_MICROPHONE, requestMicrophone)
        try {
            startActivity(intent)
        } catch (ignore: Exception) {
        }
        requestHideSelf(0)
    }

    private fun render() {
        val blocker = blocker()
        val message = notice ?: when {
            blocker == Blocker.Microphone -> getString(R.string.record_denied)
            blocker == Blocker.Model -> getString(
                if (BuildConfig.ENDPOINTS_ONLY) R.string.ime_needs_endpoint else R.string.ime_needs_model
            )
            stage == Stage.Listening && batchFile != null -> getString(R.string.ime_listening_deferred)
            stage == Stage.Listening -> getString(R.string.ime_listening)
            stage == Stage.Finishing -> getString(R.string.ime_finishing)
            stage == Stage.Restarting -> getString(R.string.ime_restarting)
            else -> getString(R.string.ime_ready)
        }
        view?.render(
            message = message,
            alert = notice != null || blocker != Blocker.None,
            listening = stage == Stage.Listening,
            enabled = stage == Stage.Idle || stage == Stage.Listening,
            canRestart = stage == Stage.Listening && !digitTake,
            canOpenDialPad = stage == Stage.Idle,
            dictatingDigits = digitTake,
            digitMessage = when {
                digitNotice != null -> digitNotice
                digitTake && stage == Stage.Listening -> getString(R.string.ime_digits_hint)
                digitTake && stage == Stage.Finishing -> getString(R.string.ime_finishing)
                else -> null
            },
            digitAlert = digitNotice != null,
            modelName = ModelManager.activeDisplayName(this),
            models = if (stage == Stage.Idle) modelChoices() else emptyList(),
            keyboardTargets = keyboardTargets(),
            customKeys = KeyboardLayouts.customKeys(this)
        )
    }

    private fun modelChoices(): List<ModelManager.ModelChoice> {
        modelChoicesCache?.let { return it }
        return ModelManager.switchableModels(this).also { modelChoicesCache = it }
    }

    private fun keyboardTargets(): List<KeyboardLayoutTarget> {
        keyboardTargetsCache?.let { return it }
        return KeyboardLayouts.targets(this).also { keyboardTargetsCache = it }
    }
}

// Voice controls and the optional number pad share the same input window and palette.
private class DictationView(
    context: Context,
    private val palette: KeyboardPalette,
    private val keyboardHeight: KeyboardHeight,
) : LinearLayout(context) {

    var onRecord: () -> Unit = {}
    var onRestart: () -> Unit = {}
    var onDictateDigits: () -> Unit = {}
    var onKeyboard: () -> Unit = {}
    var onKeyboardLayout: (KeyboardLayoutTarget) -> Unit = {}
    var onBackspace: () -> Unit = {}
    var onDialPadBackspace: () -> Unit = {}
    var onCustomKey: (String) -> Unit = {}
    var onModel: (String) -> Unit = {}

    private val voiceControlsHeader = FrameLayout(context)
    private val voiceHeader = LinearLayout(context)
    private val voicePanel = LinearLayout(context)
    private val shortDialPad = resources.configuration.let {
        it.screenHeightDp in 1..440 && it.screenWidthDp >= 360
    }
    private val dialPad = object : LinearLayout(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val cap = dp(if (shortDialPad) 336 else 192)
            val width = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) {
                cap
            } else {
                min(MeasureSpec.getSize(widthMeasureSpec), cap)
            }
            super.onMeasure(
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), heightMeasureSpec
            )
        }
    }
    private val dialPadNotice = TextView(context)
    private val dialPadToggle = RoundKey(context, palette, filled = false)
    private val dialPadBack = RoundKey(context, palette, filled = false)
    private val digitRecord = RoundKey(context, palette, filled = true)
    private val digitKeys = mutableListOf<RoundKey>()
    private val status = TextView(context)
    private val model = TextView(context)
    private val modelScroller = HorizontalScrollView(context)
    private val modelKeys = LinearLayout(context)
    private val meter = LevelMeter(context)
    private val record = RoundKey(context, palette, filled = true)
    private val keyboard = RoundKey(context, palette, filled = false)
    private val backspace = RoundKey(context, palette, filled = false)
    private val layoutScroller = HorizontalScrollView(context)
    private val layoutKeys = LinearLayout(context)
    private val customScroller = HorizontalScrollView(context)
    private val customRow = LinearLayout(context)
    private val controlRow = FrameLayout(context)

    private val alertColor = color(R.color.ime_alert)
    private val quietColor = color(R.color.ime_on_surface_variant)
    private val basePadding = dp(keyboardHeight.bottomPaddingDp)
    private var targetKeys: List<String>? = null
    private var snippets: List<String>? = null
    private var customScrollRestored = false
    private var choices: List<ModelManager.ModelChoice> = emptyList()
    private var modelsOpen = false
    private var dialPadOpen = false

    init {
        orientation = VERTICAL
        setBackgroundColor(color(R.color.ime_background))
        setPadding(dp(20), dp(keyboardHeight.topPaddingDp), dp(20), basePadding)
        applyBottomInset()

        voiceHeader.orientation = VERTICAL
        voiceControlsHeader.addView(voiceHeader, FrameLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL
        ).apply {
            marginStart = dp(48)
            marginEnd = dp(48)
        })
        dialPadToggle.label = "123"
        dialPadToggle.contentDescription = context.getString(R.string.ime_number_pad)
        dialPadToggle.setOnClickListener { it.keyTap(); openDialPad() }
        voiceControlsHeader.addView(dialPadToggle, FrameLayout.LayoutParams(
            dp(48), dp(48), Gravity.END or Gravity.CENTER_VERTICAL
        ))
        addView(voiceControlsHeader, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        voicePanel.orientation = VERTICAL
        addView(voicePanel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        dialPad.orientation = VERTICAL
        // Keep the familiar digit order in right-to-left locales, too.
        dialPad.layoutDirection = LAYOUT_DIRECTION_LTR
        dialPad.visibility = GONE
        addView(dialPad, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            gravity = Gravity.CENTER_HORIZONTAL
        })

        status.textSize = 13.5f
        status.gravity = Gravity.CENTER
        status.setTextColor(quietColor)
        voiceHeader.addView(status, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        model.textSize = 11f
        model.gravity = Gravity.CENTER
        model.setTextColor(quietColor)
        model.alpha = 0.75f
        model.isClickable = false
        model.setOnClickListener { it.keyTap(); toggleModels() }
        voiceHeader.addView(model, LayoutParams(LayoutParams.MATCH_PARENT, dp(32)).apply {
            topMargin = dp(2)
        })

        modelKeys.orientation = HORIZONTAL
        modelKeys.gravity = Gravity.CENTER
        modelScroller.apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            visibility = GONE
            addView(modelKeys, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        voicePanel.addView(modelScroller, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })

        meter.color = color(R.color.ime_primary)
        voicePanel.addView(meter, LayoutParams(LayoutParams.MATCH_PARENT, dp(keyboardHeight.meterDp)).apply {
            topMargin = dp(keyboardHeight.rowGapDp)
        })

        keyboard.glyph = RoundKey.Glyph.Keyboard
        keyboard.contentDescription = context.getString(R.string.ime_keyboard)
        keyboard.setOnClickListener { it.keyTap(); onKeyboard() }

        backspace.glyph = RoundKey.Glyph.Backspace
        backspace.contentDescription = context.getString(R.string.ime_backspace)
        backspace.setOnClickListener { it.keyTap(); onBackspace() }
        backspace.onRepeat = { onBackspace() }

        record.glyph = RoundKey.Glyph.Mic
        record.setOnClickListener { it.keyTap(); onRecord() }

        layoutKeys.orientation = HORIZONTAL
        layoutKeys.gravity = Gravity.CENTER
        layoutScroller.apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(layoutKeys, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        }
        customRow.orientation = HORIZONTAL
        customRow.gravity = Gravity.CENTER_VERTICAL
        customScroller.apply {
            isHorizontalScrollBarEnabled = false
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
            visibility = GONE
            addView(customRow, FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            setOnScrollChangeListener { _, scrollX, _, _, _ ->
                KeyboardLayouts.saveCustomScroll(context, scrollX)
            }
        }
        voicePanel.addView(customScroller, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(12)
        })
        voicePanel.addView(controlRow, LayoutParams(LayoutParams.MATCH_PARENT, dp(64)).apply {
            topMargin = dp(keyboardHeight.rowGapDp)
        })
        controlRow.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            sizeLanguageScroller()
        }
        updateKeyboardKeys(emptyList())
    }

    fun render(
        message: String,
        alert: Boolean,
        listening: Boolean,
        enabled: Boolean,
        canRestart: Boolean,
        canOpenDialPad: Boolean,
        dictatingDigits: Boolean,
        digitMessage: String?,
        digitAlert: Boolean,
        modelName: String?,
        models: List<ModelManager.ModelChoice>,
        keyboardTargets: List<KeyboardLayoutTarget>,
        customKeys: List<String>
    ) {
        if (!canOpenDialPad && !dictatingDigits) closeDialPad()
        dialPadToggle.label = if (canRestart) "↺" else "123"
        dialPadToggle.contentDescription = context.getString(
            if (canRestart) R.string.ime_restart else R.string.ime_number_pad
        )
        dialPadToggle.setOnClickListener { it.keyTap(); if (canRestart) onRestart() else openDialPad() }
        dialPadToggle.isEnabled = canOpenDialPad || canRestart
        dialPadToggle.alpha = if (dialPadToggle.isEnabled) 1f else 0.45f
        dialPadBack.isEnabled = canOpenDialPad
        dialPadBack.alpha = dialPadToggle.alpha
        dialPadNotice.text = digitMessage.orEmpty()
        dialPadNotice.visibility = if (digitMessage.isNullOrEmpty()) GONE else VISIBLE
        dialPadNotice.setTextColor(if (digitAlert) alertColor else quietColor)
        val digitListening = dictatingDigits && listening
        digitRecord.glyph = if (digitListening) RoundKey.Glyph.Stop else RoundKey.Glyph.Mic
        digitRecord.contentDescription = context.getString(
            if (digitListening) R.string.action_stop else R.string.ime_dictate_digits
        )
        digitRecord.isEnabled = enabled
        digitRecord.alpha = if (enabled) 1f else 0.45f
        digitKeys.forEach { key ->
            if (dictatingDigits) key.isPressed = false
            key.isEnabled = !dictatingDigits
            key.alpha = if (dictatingDigits) 0.45f else 1f
        }
        status.text = message
        status.setTextColor(if (alert) alertColor else quietColor)
        val switchable = models.size > 1
        model.text = when {
            modelName.isNullOrEmpty() -> ""
            switchable -> "$modelName  ▾"
            else -> modelName
        }
        model.visibility = if (model.text.isEmpty()) View.GONE else View.VISIBLE
        model.isClickable = switchable
        model.alpha = if (switchable) 1f else 0.75f
        model.contentDescription = if (switchable) context.getString(R.string.switch_model_title) else null
        updateModels(models)
        record.glyph = if (listening) RoundKey.Glyph.Stop else RoundKey.Glyph.Mic
        record.contentDescription = context.getString(if (listening) R.string.action_stop else R.string.ime_speak)
        record.isEnabled = enabled
        record.alpha = if (enabled) 1f else 0.45f
        meter.alpha = if (listening) 1f else 0.4f
        updateKeyboardKeys(keyboardTargets)
        updateCustomKeys(customKeys)
    }

    private fun openDialPad() {
        if (dialPad.childCount == 0) populateDialPad()
        closeModels()
        showDialPad(true)
    }

    fun closeDialPad() {
        if (dialPadOpen) showDialPad(false)
    }

    private fun showDialPad(open: Boolean) {
        dialPadOpen = open
        voiceControlsHeader.visibility = if (open) GONE else VISIBLE
        voicePanel.visibility = if (open) GONE else VISIBLE
        dialPad.visibility = if (open) VISIBLE else GONE
    }

    private fun populateDialPad() {
        dialPadNotice.textSize = 13f
        dialPadNotice.gravity = Gravity.CENTER
        dialPadNotice.accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        dialPadNotice.setPadding(dp(6), 0, dp(6), dp(4))
        dialPad.addView(dialPadNotice, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val toolbar = FrameLayout(context)
        val title = TextView(context).apply {
            setText(R.string.ime_number_pad)
            textSize = 14f
            gravity = Gravity.CENTER
            setTextColor(quietColor)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        toolbar.addView(title, FrameLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER
        ).apply {
            marginStart = dp(55)
            marginEnd = dp(55)
        })

        val edge = dp(if (shortDialPad) 4 else 8)
        dialPadBack.glyph = RoundKey.Glyph.Back
        dialPadBack.contentDescription = context.getString(R.string.ime_back_to_dictation)
        dialPadBack.setOnClickListener { it.keyTap(); closeDialPad() }
        toolbar.addView(dialPadBack, FrameLayout.LayoutParams(
            dp(48), dp(48), Gravity.LEFT or Gravity.CENTER_VERTICAL
        ).apply { leftMargin = edge })
        digitRecord.contentDescription = context.getString(R.string.ime_dictate_digits)
        digitRecord.setOnClickListener { it.keyTap(); onDictateDigits() }
        toolbar.addView(digitRecord, FrameLayout.LayoutParams(
            dp(48), dp(48), Gravity.RIGHT or Gravity.CENTER_VERTICAL
        ).apply { rightMargin = edge })
        dialPad.addView(toolbar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        val rows = if (shortDialPad) {
            listOf(listOf("1", "2", "3", "4", "5", "+"), listOf("6", "7", "8", "9", "0", null))
        } else {
            listOf(listOf("1", "2", "3"), listOf("4", "5", "6"), listOf("7", "8", "9"), listOf("+", "0", null))
        }
        for (labels in rows) {
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER }
            for (label in labels) {
                val key = RoundKey(context, palette, filled = false, labelScale = 0.40f)
                key.label = label
                key.glyph = RoundKey.Glyph.Backspace
                key.contentDescription = label ?: context.getString(R.string.ime_backspace)
                if (label == null) {
                    key.setOnClickListener { it.keyTap(); onDialPadBackspace() }
                    key.onRepeat = { onDialPadBackspace() }
                } else {
                    key.setOnClickListener { it.keyTap(); onCustomKey(label) }
                }
                digitKeys.add(key)
                row.addView(key, LayoutParams(0, dp(48), 1f))
            }
            dialPad.addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            })
        }
    }

    // The whole list is one row of pills under the current model, opened by tapping that name and
    // closed by picking from it, so switching costs one gesture and never takes the field away.
    private fun updateModels(models: List<ModelManager.ModelChoice>) {
        if (models == choices) {
            return
        }
        choices = models
        modelKeys.removeAllViews()
        if (models.size <= 1) {
            closeModels()
            return
        }
        models.forEach { choice ->
            modelKeys.addView(modelPill(choice), LayoutParams(LayoutParams.WRAP_CONTENT, dp(36)).apply {
                rightMargin = dp(8)
            })
        }
    }

    private fun modelPill(choice: ModelManager.ModelChoice): TextView {
        val active = choice.current
        val pill = TextView(context)
        pill.text = if (active) "✓ ${choice.name}" else choice.name
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        pill.setTextColor(color(if (active) R.color.ime_on_primary else R.color.ime_on_surface_variant))
        pill.gravity = Gravity.CENTER
        pill.maxLines = 1
        pill.ellipsize = TextUtils.TruncateAt.END
        pill.maxWidth = dp(220)
        pill.isClickable = true
        pill.isFocusable = false
        pill.setPadding(dp(14), dp(6), dp(14), dp(6))
        pill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(18).toFloat()
            setColor(color(if (active) R.color.ime_primary else R.color.ime_surface))
            if (!active) {
                setStroke(dp(1), color(R.color.ime_outline))
            }
        }
        pill.contentDescription = choice.name
        pill.setOnClickListener {
            it.keyTap()
            closeModels()
            onModel(choice.key)
        }
        return pill
    }

    private fun toggleModels() {
        if (choices.size <= 1) {
            return
        }
        modelsOpen = !modelsOpen
        modelScroller.visibility = if (modelsOpen) View.VISIBLE else View.GONE
        if (modelsOpen) {
            modelScroller.scrollTo(0, 0)
        }
    }

    private fun closeModels() {
        modelsOpen = false
        modelScroller.visibility = View.GONE
    }

    // Custom snippets are the user's own punctuation and phrases. A horizontal strip holds
    // any number of them; the scroll position is remembered across takes, so a long strip
    // stays where it was left.
    private fun updateCustomKeys(keys: List<String>) {
        if (keys == snippets) {
            if (customScroller.visibility != VISIBLE && keys.isNotEmpty()) {
                customScroller.visibility = VISIBLE
            } else if (keys.isEmpty() && customScroller.visibility != GONE) {
                customScroller.visibility = GONE
            }
            return
        }
        snippets = keys
        customRow.removeAllViews()
        if (keys.isEmpty()) {
            customScroller.visibility = GONE
            return
        }
        customScroller.visibility = VISIBLE
        keys.forEach { snippet ->
            customRow.addView(pill(snippet), LayoutParams(LayoutParams.WRAP_CONTENT, dp(40)).apply {
                rightMargin = dp(8)
            })
        }
        if (!customScrollRestored) {
            customScrollRestored = true
            val saved = KeyboardLayouts.customScroll(context)
            if (saved > 0) {
                customScroller.post { customScroller.scrollTo(saved, 0) }
            }
        }
    }

    private fun pill(snippet: String): TextView {
        val label = KeyboardLayouts.labelRes(snippet)?.let { context.getString(it) } ?: snippet
        val pill = TextView(context)
        pill.text = label
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        pill.setTextColor(color(R.color.ime_on_surface_variant))
        pill.gravity = Gravity.CENTER
        pill.maxLines = 1
        pill.ellipsize = TextUtils.TruncateAt.END
        pill.maxWidth = dp(180)
        pill.isClickable = true
        pill.isFocusable = false
        pill.setPadding(dp(16), dp(8), dp(16), dp(8))
        pill.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(20).toFloat()
            setColor(color(R.color.ime_surface))
            setStroke(dp(1), color(R.color.ime_outline))
        }
        pill.contentDescription = label
        pill.setOnClickListener { it.keyTap(); onCustomKey(snippet) }
        return pill
    }

    private fun updateKeyboardKeys(targets: List<KeyboardLayoutTarget>) {
        val nextKeys = targets.map { it.key }
        if (nextKeys == targetKeys) {
            return
        }
        targetKeys = nextKeys
        val customLayouts = targets.isNotEmpty()
        controlRow.removeAllViews()
        layoutKeys.removeAllViews()
        layoutScroller.scrollTo(0, 0)
        if (customLayouts) {
            layoutScroller.visibility = VISIBLE
            layoutKeys.gravity = Gravity.END or Gravity.CENTER_VERTICAL
            targets.forEach { target ->
                val key = RoundKey(context, palette, filled = false)
                key.label = target.shortLabel
                key.contentDescription = target.label + " · " + target.imeLabel
                key.setOnClickListener { it.keyTap(); onKeyboardLayout(target) }
                layoutKeys.addView(key, LayoutParams(dp(58), dp(46)))
            }
            controlRow.addView(
                layoutScroller,
                FrameLayout.LayoutParams(
                    0,
                    FrameLayout.LayoutParams.WRAP_CONTENT,
                    Gravity.START or Gravity.CENTER_VERTICAL
                )
            )
            controlRow.post { sizeLanguageScroller() }
        } else {
            layoutScroller.visibility = GONE
            controlRow.addView(
                keyboard,
                FrameLayout.LayoutParams(dp(46), dp(46), Gravity.START or Gravity.CENTER_VERTICAL)
            )
        }
        controlRow.addView(
            record,
            FrameLayout.LayoutParams(dp(64), dp(64), Gravity.CENTER)
        )
        controlRow.addView(
            backspace,
            FrameLayout.LayoutParams(dp(46), dp(46), Gravity.END or Gravity.CENTER_VERTICAL)
        )
    }

    private fun sizeLanguageScroller() {
        if (layoutScroller.visibility != VISIBLE || controlRow.width <= 0) {
            return
        }
        val params = layoutScroller.layoutParams as? FrameLayout.LayoutParams ?: return
        val width = controlRow.width / 2 - dp(48)
        if (width > 0 && params.width != width) {
            params.width = width
            layoutScroller.layoutParams = params
        }
    }

    fun push(level: Float) = meter.push(level)

    fun resetMeter() = meter.reset()

    // Gesture navigation puts its bar over the bottom of the window, and the system draws its own
    // input method strip there too — without this the keys sit underneath both.
    private fun applyBottomInset() {
        setOnApplyWindowInsetsListener { view, insets ->
            val bottom = if (Build.VERSION.SDK_INT >= 30) {
                insets.getInsets(WindowInsets.Type.navigationBars()).bottom
            } else {
                @Suppress("DEPRECATION")
                insets.systemWindowInsetBottom
            }
            view.setPadding(view.paddingLeft, view.paddingTop, view.paddingRight, basePadding + bottom)
            insets
        }
    }

    private fun View.keyTap() {
        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP)
    }

    private fun color(id: Int): Int = palette.color(context, id)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}

// One round key, drawn rather than themed, so the filled microphone and the two quiet keys beside
// it are the same shape at different weights.
private class RoundKey(
    context: Context,
    private val palette: KeyboardPalette,
    filled: Boolean,
    private val labelScale: Float = 0.25f,
) : View(context) {

    enum class Glyph { Mic, Stop, Keyboard, Backspace, Back }

    var glyph = Glyph.Mic
        set(value) {
            field = value
            invalidate()
        }

    var label: String? = null
        set(value) {
            field = value
            invalidate()
        }

    // Held down, backspace keeps deleting — a single tap per character is no way to fix a word.
    var onRepeat: (() -> Unit)? = null

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val box = RectF()
    private val path = Path()

    private val faceColor = color(if (filled) R.color.ime_primary else R.color.ime_surface)
    private val markColor = color(if (filled) R.color.ime_on_primary else R.color.ime_on_surface_variant)

    private val repeater = Handler(Looper.getMainLooper())
    private var repeats = 0
    private val tick = object : Runnable {
        override fun run() {
            if (!isPressed) return
            onRepeat?.invoke()
            repeats++
            repeater.postDelayed(this, KeyboardDeletion.repeatDelayMs(repeats))
        }
    }

    init {
        isClickable = true
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun setPressed(pressed: Boolean) {
        super.setPressed(pressed)
        if (onRepeat == null) {
            return
        }
        repeater.removeCallbacks(tick)
        if (pressed) {
            repeats = 0
            repeater.postDelayed(tick, FIRST_REPEAT_MS)
        }
    }

    override fun performClick(): Boolean {
        if (repeats > 0) {
            repeats = 0
            return true
        }
        return super.performClick()
    }

    override fun drawableStateChanged() {
        super.drawableStateChanged()
        invalidate()
    }

    override fun onDetachedFromWindow() {
        repeater.removeCallbacks(tick)
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val size = min(width, height).toFloat()
        val cx = width / 2f
        val cy = height / 2f
        paint.style = Paint.Style.FILL
        paint.color = faceColor
        paint.alpha = if (isPressed) 170 else 255
        canvas.drawCircle(cx, cy, size / 2f, paint)
        paint.color = markColor
        paint.alpha = 255
        val text = label
        if (!text.isNullOrBlank()) {
            paint.style = Paint.Style.FILL
            paint.textAlign = Paint.Align.CENTER
            paint.typeface = Typeface.DEFAULT_BOLD
            paint.textSize = size * labelScale
            canvas.drawText(text, cx, cy - (paint.ascent() + paint.descent()) / 2f, paint)
            return
        }
        when (glyph) {
            Glyph.Mic -> drawMic(canvas, cx, cy, size)
            Glyph.Stop -> drawStop(canvas, cx, cy, size)
            Glyph.Keyboard -> drawKeyboard(canvas, cx, cy, size)
            Glyph.Backspace -> drawBackspace(canvas, cx, cy, size)
            Glyph.Back -> drawBack(canvas, cx, cy, size)
        }
    }

    private fun drawMic(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        val width = size * 0.23f
        val top = cy - size * 0.29f
        box.set(cx - width / 2f, top, cx + width / 2f, top + size * 0.36f)
        canvas.drawRoundRect(box, width / 2f, width / 2f, paint)
        stroke(size * 0.07f)
        val radius = size * 0.19f
        box.set(cx - radius, cy - radius * 0.6f, cx + radius, cy + radius)
        canvas.drawArc(box, 0f, 180f, false, paint)
        canvas.drawLine(cx, cy + radius, cx, cy + size * 0.29f, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawStop(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        val half = size * 0.16f
        box.set(cx - half, cy - half, cx + half, cy + half)
        canvas.drawRoundRect(box, size * 0.05f, size * 0.05f, paint)
    }

    private fun drawKeyboard(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        val halfWidth = size * 0.27f
        val halfHeight = size * 0.19f
        stroke(size * 0.055f)
        box.set(cx - halfWidth, cy - halfHeight, cx + halfWidth, cy + halfHeight)
        canvas.drawRoundRect(box, size * 0.05f, size * 0.05f, paint)
        paint.style = Paint.Style.FILL
        val key = size * 0.035f
        val gap = size * 0.105f
        for (column in -1..1) {
            canvas.drawCircle(cx + column * gap, cy - size * 0.075f, key, paint)
        }
        box.set(cx - gap, cy + size * 0.055f, cx + gap, cy + size * 0.105f)
        canvas.drawRoundRect(box, key, key, paint)
    }

    private fun drawBack(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        val tip = cx - size * 0.18f
        val wing = size * 0.13f
        stroke(size * 0.052f)
        canvas.drawLine(tip, cy, cx + size * 0.17f, cy, paint)
        canvas.drawLine(tip, cy, tip + wing, cy - wing, paint)
        canvas.drawLine(tip, cy, tip + wing, cy + wing, paint)
        paint.style = Paint.Style.FILL
    }

    private fun drawBackspace(canvas: Canvas, cx: Float, cy: Float, size: Float) {
        val left = cx - size * 0.28f
        val right = cx + size * 0.24f
        val half = size * 0.17f
        val corner = size * 0.11f
        path.reset()
        path.moveTo(left, cy)
        path.lineTo(left + corner, cy - half)
        path.lineTo(right, cy - half)
        path.lineTo(right, cy + half)
        path.lineTo(left + corner, cy + half)
        path.close()
        stroke(size * 0.055f)
        canvas.drawPath(path, paint)
        val cross = size * 0.075f
        val center = cx + size * 0.055f
        canvas.drawLine(center - cross, cy - cross, center + cross, cy + cross, paint)
        canvas.drawLine(center + cross, cy - cross, center - cross, cy + cross, paint)
        paint.style = Paint.Style.FILL
    }

    private fun stroke(width: Float) {
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = width
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeJoin = Paint.Join.ROUND
    }

    private fun color(id: Int): Int = palette.color(context, id)

    private companion object {
        const val FIRST_REPEAT_MS = 400L
    }
}

// The app's own meter, redrawn for a plain view: one bar per sampled level, newest on the right,
// and a square root so ordinary speech still moves them.
private class LevelMeter(context: Context) : View(context) {

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val bar = RectF()
    private val levels = FloatArray(BARS)
    private var next = 0

    var color = 0

    fun push(level: Float) {
        levels[next] = level.coerceIn(0f, 1f)
        next = (next + 1) % BARS
        invalidate()
    }

    fun reset() {
        levels.fill(0f)
        next = 0
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val density = resources.displayMetrics.density
        val gap = 3f * density
        val minimum = 2.5f * density
        val radius = 1.5f * density
        val width = (width - gap * (BARS - 1)) / BARS
        if (width <= 0f) {
            return
        }
        for (i in 0 until BARS) {
            val level = levels[(next + i) % BARS]
            val height = minimum + (getHeight() - minimum) * sqrt(level)
            val left = i * (width + gap)
            val top = (getHeight() - height) / 2f
            bar.set(left, top, left + width, top + height)
            paint.color = color
            paint.alpha = if (level > 0f) 255 else 77
            canvas.drawRoundRect(bar, radius, radius, paint)
        }
    }

    private companion object {
        const val BARS = 32
    }
}

private data class KeyboardPalette(val dark: Boolean, val colors: Map<Int, Int>) {
    fun color(context: Context, id: Int): Int = colors[id] ?: context.getColor(id)
}

private fun keyboardPalette(context: Context): KeyboardPalette {
    val systemDark = (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
        Configuration.UI_MODE_NIGHT_YES
    val prefs = AppThemePreferences.get(context)
    val mode = AppThemeMode.fromStorage(prefs.getString(AppThemePreferences.KEY, null))
    val dark = mode.usesDarkColors(systemDark)
    val palette = materialYouPalette(context, mode, dark, prefs.getBoolean(AppThemePreferences.MATERIAL_YOU_KEY, false))
        ?: return KeyboardPalette(systemDark, emptyMap())
    return KeyboardPalette(dark, mapOf(
        R.color.ime_background to palette.background.toArgb(),
        R.color.ime_surface to palette.surfaceContainer.toArgb(),
        R.color.ime_primary to palette.primary.toArgb(),
        R.color.ime_on_primary to palette.onPrimary.toArgb(),
        R.color.ime_on_surface_variant to palette.onSurfaceVariant.toArgb(),
        R.color.ime_outline to palette.outline.toArgb(),
        R.color.ime_alert to palette.error.toArgb(),
    ))
}
