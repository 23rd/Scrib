package org.scrib.transcriber

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import java.util.concurrent.atomic.AtomicBoolean

// Each microphone capture owns its own temporary focus request. Never send transport keys or
// resume another player ourselves: Android returns focus and the player decides what to do.
internal class RecordingAudioFocus(private val release: () -> Unit) : AutoCloseable {
    private val held = AtomicBoolean(true)

    override fun close() {
        if (held.compareAndSet(true, false)) runCatching(release)
    }

    companion object {
        // Keep the grant decision independent of Android so denied and throwing requests can be
        // tested without opening the microphone.
        internal fun lease(grant: () -> Boolean, release: () -> Unit): RecordingAudioFocus? =
            if (runCatching(grant).getOrDefault(false)) RecordingAudioFocus(release) else null

        fun acquire(context: Context): RecordingAudioFocus? {
            // API 26 is Scrib's minimum. A transient request (not MAY_DUCK) asks players to pause.
            // Focus denial, e.g. an IME on Android 15, must not stop microphone capture.
            return runCatching {
                if (!ModelManager.pauseMediaOnRecording(context)) return null
                val manager = context.getSystemService(AudioManager::class.java) ?: return null
                val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener { }
                    .build()
                lease(
                    { manager.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED },
                    { manager.abandonAudioFocusRequest(request) }
                )
            }.getOrNull()
        }
    }
}
