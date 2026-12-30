package org.scrib.transcriber

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.widget.Toast
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.opentranscribe.api.ErrorType
import org.opentranscribe.api.ITranscriptionCallback
import org.opentranscribe.api.StreamRequest
import org.opentranscribe.api.TranscriptionError
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// The service owns the take, not the activity. Only the in-app Record button can start it.
class RecordingForegroundService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private var take: Take? = null
    private var inForeground = false
    private var reserved = false

    private class Take(startedAt: Long, val name: String, val model: String?) {
        val clock = RecordingClock(startedAt)
        var stream: AudioStream? = null
        var capture: MicrophoneStream? = null
        var resumeRequested = false
        var stopping = false
        var interrupted = false
        var text = ""
        @Volatile var level = 0f
        val segments = mutableListOf<TranscriptSegment>()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            START -> if (take == null) begin()
            STOP -> finish()
            PAUSE -> setTakePaused(true)
            RESUME -> setTakePaused(false)
            else -> if (take == null) shutDown()
        }
        return START_NOT_STICKY
    }

    private fun begin() {
        try {
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.recording), NotificationManager.IMPORTANCE_LOW)
            )
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(ID, notification(false), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            } else {
                startForeground(ID, notification(false))
            }
            inForeground = true
            // Re-check after the activity hands us the start. Never stream to a remote endpoint.
            check(localRecording(this) && TranscriptionRun.reserveLiveRecording())
            reserved = true
            val current = Take(
                SystemClock.elapsedRealtime(),
                getString(R.string.record_name, SimpleDateFormat("yyyy-MM-dd HH-mm", Locale.ROOT).format(Date())),
                ModelManager.activeDisplayName(this)
            )
            take = current
            mutableState.value = RecordingUi(0, emptyList(), live = true)
            val request = StreamRequest().apply {
                sampleRate = MicrophoneStream.SAMPLE_RATE
                channels = 1
                languageHint = ModelManager.language(this@RecordingForegroundService)
            }
            val stream = TranscriptionEngine.get(this).openRecordingStream(request, report(current))
            current.stream = stream
            stream.reportTimestamps = true
            stream.start()
            check(startCapture(current))
            poll(current)
        } catch (e: Exception) {
            abort()
            Toast.makeText(this, R.string.record_failed, Toast.LENGTH_SHORT).show()
        }
    }

    // Each pause closes the physical microphone, not the transcription stream. A new
    // capture can start only after the old reader has released the device and drained.
    private fun startCapture(current: Take): Boolean {
        val stream = current.stream ?: return false
        check(current.capture == null)
        current.level = 0f
        lateinit var capture: MicrophoneStream
        capture = MicrophoneStream(
            this, stream,
            onLevel = { level -> current.level = level },
            onFailure = { main.post {
                if (take === current && current.capture === capture &&
                    !current.stopping && !current.clock.paused) {
                    current.interrupted = true
                    finish()
                }
            } },
            onClosed = { main.post {
                if (take === current && current.capture === capture) {
                    current.capture = null
                    if (current.stopping) stream.endOfStream()
                    else if (current.resumeRequested) resumeCapture(current)
                }
            } }
        )
        current.capture = capture
        if (capture.start()) return true
        current.capture = null
        return false
    }

    private fun setTakePaused(paused: Boolean) {
        val current = take ?: return
        if (current.stopping || current.clock.paused == paused) return
        if (paused) {
            current.clock.pause(SystemClock.elapsedRealtime())
            current.capture?.stop()
            publishPause(current)
        } else if (current.capture != null) {
            // AudioStream.write can still be draining a previously captured chunk.
            current.resumeRequested = true
            publishPause(current)
        } else {
            resumeCapture(current)
        }
    }

    private fun resumeCapture(current: Take) {
        current.resumeRequested = false
        if (startCapture(current)) {
            current.clock.resume(SystemClock.elapsedRealtime())
        } else {
            Toast.makeText(this, R.string.record_state_failed, Toast.LENGTH_SHORT).show()
        }
        publishPause(current)
    }

    private fun publishPause(current: Take) {
        mutableState.value = mutableState.value?.copy(
            paused = current.clock.paused,
            resuming = current.resumeRequested,
            elapsedMs = current.clock.elapsed(SystemClock.elapsedRealtime()),
            levels = emptyList()
        )
        getSystemService(NotificationManager::class.java).notify(
            ID, notification(false, current.clock.paused, current.resumeRequested)
        )
    }

    private fun poll(current: Take) {
        if (take !== current || current.stopping) return
        val previous = mutableState.value ?: return
        if (!current.clock.paused) {
            mutableState.value = previous.copy(
                elapsedMs = current.clock.elapsed(SystemClock.elapsedRealtime()),
                levels = (previous.levels + current.level).takeLast(28)
            )
        }
        main.postDelayed({ poll(current) }, 100L)
    }

    private fun finish() {
        val current = take ?: return
        if (current.stopping) return
        current.stopping = true
        current.resumeRequested = false
        val now = SystemClock.elapsedRealtime()
        current.clock.pause(now)
        mutableState.value = mutableState.value?.copy(
            elapsedMs = current.clock.elapsed(now),
            finishing = true, paused = false, resuming = false
        )
        // Stopping a paused take still seals the same stream. If its reader is
        // closing, that callback will deliver end-of-stream after the last chunk.
        val capture = current.capture
        if (capture == null) current.stream?.endOfStream() else capture.stop()
        getSystemService(NotificationManager::class.java).notify(ID, notification(true))
    }

    private fun report(current: Take) = object : ITranscriptionCallback.Stub() {
        override fun onTranscriptionProgress(text: String?) {
            main.post {
                if (take === current && text != null) {
                    current.text = text
                    mutableState.value = mutableState.value?.copy(text = text)
                }
            }
        }

        override fun onTranscriptionSegment(startMs: Long, endMs: Long, text: String?) {
            main.post {
                if (take === current && !text.isNullOrBlank()) {
                    current.segments.add(TranscriptSegment(startMs, endMs, text))
                }
            }
        }

        override fun onTranscriptionResult(text: String?) {
            main.post {
                if (take === current) settle(
                    current, text.orEmpty(),
                    if (current.interrupted) getString(R.string.record_failed) else null
                )
            }
        }

        override fun onTranscriptionError(error: TranscriptionError?) {
            main.post {
                if (take === current) settle(
                    current, current.text,
                    when (error?.type) {
                        ErrorType.MODEL_NOT_AVAILABLE -> getString(R.string.ime_needs_model)
                        else -> error?.message?.ifBlank { null } ?: getString(R.string.transcribe_failed)
                    }
                )
            }
        }
    }

    private fun settle(current: Take, text: String, error: String?) {
        current.capture?.stop()
        take = null
        main.removeCallbacksAndMessages(null)
        val elapsed = current.clock.elapsed(SystemClock.elapsedRealtime())
        mutableState.value = null
        TranscriptionRun.publishLiveRecording(
            this,
            TranscribeUi(
                fileName = current.name,
                text = text.ifBlank { if (error == null) getString(R.string.transcribe_no_speech) else "" },
                running = false,
                error = error,
                modelName = current.model,
                segments = current.segments.toList(),
                metrics = TranscriptionMetrics(audioDurationMs = elapsed)
            ),
            keep = text.isNotBlank()
        )
        releaseReservation()
        shutDown()
    }

    private fun discard() {
        val current = take
        take = null
        main.removeCallbacksAndMessages(null)
        current?.capture?.stop()
        current?.stream?.cancel()
        mutableState.value = null
        releaseReservation()
    }

    private fun abort() {
        discard()
        shutDown()
    }

    private fun releaseReservation() {
        if (reserved) {
            TranscriptionRun.releaseLiveRecording()
            reserved = false
        }
    }

    private fun shutDown() {
        if (inForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            inForeground = false
        }
        stopSelf()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        // Leaving for another app keeps recording; explicitly dismissing Scrib ends the take.
        finish()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        discard()
        instance = null
        super.onDestroy()
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
    }

    private fun notification(
        finishing: Boolean, paused: Boolean = false, resuming: Boolean = false
    ): Notification {
        val open = PendingIntent.getActivity(
            this, ID, Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        val builder = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle(getString(when {
                finishing -> R.string.notif_transcribing
                paused -> R.string.recording_paused
                else -> R.string.recording
            }))
            .setContentIntent(open)
            .setVisibility(Notification.VISIBILITY_PRIVATE)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        if (!finishing) {
            if (!resuming) {
                val toggle = PendingIntent.getService(
                    this, ID, Intent(this, RecordingForegroundService::class.java)
                        .setAction(if (paused) RESUME else PAUSE),
                    PendingIntent.FLAG_IMMUTABLE
                )
                val label = if (paused) R.string.action_resume_recording else R.string.action_pause_recording
                builder.addAction(Notification.Action.Builder(null, getString(label), toggle).build())
            }
            val stop = PendingIntent.getService(
                this, ID, Intent(this, RecordingForegroundService::class.java).setAction(STOP),
                PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(Notification.Action.Builder(null, getString(R.string.action_stop), stop).build())
        }
        return builder.build()
    }

    companion object {
        private const val ID = 2
        private const val CHANNEL = "live_recording"
        private const val START = "org.scrib.transcriber.START_RECORDING"
        private const val STOP = "org.scrib.transcriber.STOP_RECORDING"
        private const val PAUSE = "org.scrib.transcriber.PAUSE_RECORDING"
        private const val RESUME = "org.scrib.transcriber.RESUME_RECORDING"
        private val mutableState = MutableStateFlow<RecordingUi?>(null)
        val state: StateFlow<RecordingUi?> = mutableState
        private var instance: RecordingForegroundService? = null

        fun localRecording(context: Context): Boolean =
            BuildConfig.LOCAL_MODELS && EndpointPlugins.plugin?.isActive(context) != true

        fun start(context: Context) {
            try {
                context.startForegroundService(Intent(context, RecordingForegroundService::class.java).setAction(START))
            } catch (e: IllegalStateException) {
                Toast.makeText(context, R.string.record_failed, Toast.LENGTH_SHORT).show()
            } catch (e: SecurityException) {
                Toast.makeText(context, R.string.record_failed, Toast.LENGTH_SHORT).show()
            }
        }

        fun setPaused(paused: Boolean) { instance?.setTakePaused(paused) }
        fun stop() { instance?.finish() }
        fun cancel() { instance?.abort() }
    }
}
