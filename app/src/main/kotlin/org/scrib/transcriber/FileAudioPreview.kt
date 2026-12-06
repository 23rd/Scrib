package org.scrib.transcriber

import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

internal data class PreviewSpan(val start: Int, val end: Int) {
    fun clamp(position: Int) = position.coerceIn(start, end)
    fun startFrom(position: Int) = if (position in start until end) position else start
}

internal fun previewSpan(duration: Int, bounds: Pair<Long, Long>, useBounds: Boolean): PreviewSpan {
    val limit = duration.coerceAtLeast(0)
    if (!useBounds) return PreviewSpan(0, limit)
    val start = bounds.first.coerceIn(0L, limit.toLong()).toInt()
    return PreviewSpan(start, bounds.second.coerceIn(start.toLong(), limit.toLong()).toInt())
}

@Composable
internal fun FileAudioPreview(
    uri: Uri,
    bounds: Pair<Long, Long>,
    useBounds: Boolean,
    onStillPosition: (Long?) -> Unit
) {
    val context = LocalContext.current
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val preview = remember(uri) { PreviewPlayback() }
    val span = previewSpan(preview.duration, bounds, useBounds)
    var scrubbing by remember(uri, span) { mutableStateOf<Int?>(null) }
    DisposableEffect(preview, lifecycle) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) preview.pause()
        }
        lifecycle.addObserver(observer)
        onDispose {
            lifecycle.removeObserver(observer)
            preview.close()
        }
    }
    LaunchedEffect(preview) {
        if (uri.scheme != "content") {
            preview.unavailable()
            return@LaunchedEffect
        }
        val media = preview.open()
        if (media == null) {
            preview.unavailable()
            return@LaunchedEffect
        }
        val prepared = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openAssetFileDescriptor(uri, "r")?.use {
                    // This operation is serialized with release; asynchronous preparation happens on main.
                    preview.setSource(media, it.fileDescriptor, it.startOffset, it.declaredLength)
                } == true
            }.getOrDefault(false)
        }
        if (prepared) preview.prepare(media) else preview.unavailable()
    }
    LaunchedEffect(preview, span, preview.playing, preview.seeking) {
        while (preview.playing && !preview.seeking) {
            preview.tick(span)
            delay(75)
        }
    }
    val stillPosition = if (preview.duration > 0 && !preview.playing) {
        span.clamp(scrubbing ?: preview.position).toLong()
    } else {
        null
    }
    LaunchedEffect(preview, stillPosition, preview.playing) {
        // Freeze the still frame during audio playback instead of repeatedly decoding video.
        if (!preview.playing) onStillPosition(stillPosition)
    }
    val seekDescription = stringResource(R.string.preview_seek)
    Column {
        if (preview.failed) {
            Text(
                stringResource(R.string.preview_unavailable),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else if (preview.duration > 0 && span.end > span.start) {
            val position = span.clamp(scrubbing ?: preview.position)
            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                TactileTextButton(
                    modifier = Modifier.testTag("scrib/preview/toggle"),
                    enabled = scrubbing == null && !preview.seeking,
                    onClick = {
                        if (preview.playing) preview.pause()
                        else preview.play(span, lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
                    }
                ) {
                    Text(stringResource(if (preview.playing) R.string.preview_pause else R.string.preview_play))
                }
                Text(previewTime(position), style = MaterialTheme.typography.bodySmall)
            }
            Slider(
                value = position.toFloat(),
                valueRange = span.start.toFloat()..span.end.toFloat(),
                enabled = !preview.seeking,
                onValueChange = {
                    if (scrubbing == null) preview.pause()
                    scrubbing = span.clamp(it.toInt())
                },
                onValueChangeFinished = {
                    scrubbing?.let { preview.seek(it) }
                    scrubbing = null
                },
                modifier = Modifier.fillMaxWidth().testTag("scrib/preview/seek")
                    .semantics { contentDescription = seekDescription }
            )
        }
    }
}

private fun previewTime(position: Int): String {
    val seconds = position / 1_000
    return String.format(Locale.ROOT, "%d:%02d", seconds / 60, seconds % 60)
}

private class PreviewPlayback {
    @Volatile private var player: MediaPlayer? = null
    private var startAfterSeek = false
    var position by mutableStateOf(0)
        private set
    var duration by mutableStateOf(0)
        private set
    var playing by mutableStateOf(false)
        private set
    var seeking by mutableStateOf(false)
        private set
    var failed by mutableStateOf(false)
        private set

    fun open(): MediaPlayer? = runCatching {
        MediaPlayer().also { media ->
            player = media
            media.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build())
            media.setOnPreparedListener {
                if (player === it) {
                    duration = runCatching { it.duration }.getOrDefault(0)
                    if (duration <= 0) unavailable()
                }
            }
            media.setOnErrorListener { instance, _, _ ->
                if (player === instance) unavailable()
                true
            }
            media.setOnCompletionListener {
                if (player === it) {
                    playing = false
                    position = duration
                }
            }
            media.setOnSeekCompleteListener { instance ->
                if (player === instance) {
                    seeking = false
                    if (startAfterSeek) start()
                    startAfterSeek = false
                }
            }
        }
    }.getOrNull()

    @Synchronized
    fun setSource(media: MediaPlayer, fd: java.io.FileDescriptor, offset: Long, length: Long): Boolean {
        if (player !== media) return false
        if (length >= 0) media.setDataSource(fd, offset, length)
        else if (offset == 0L) media.setDataSource(fd)
        else return false
        return true
    }

    fun prepare(media: MediaPlayer) {
        if (player === media) runCatching { media.prepareAsync() }.onFailure { unavailable() }
    }

    fun play(span: PreviewSpan, resumed: Boolean) {
        if (!resumed || player == null || seeking) return
        val from = span.startFrom(position)
        if (from == position) start() else seek(from, playAfter = true)
    }

    private fun start() {
        val media = player ?: return
        runCatching { media.start() }
            .onSuccess { playing = true }
            .onFailure { unavailable() }
    }

    fun pause() {
        startAfterSeek = false
        val media = player ?: return
        if (playing) {
            playing = false
            runCatching { media.pause(); position = media.currentPosition }.onFailure { unavailable() }
        }
    }

    fun seek(to: Int, playAfter: Boolean = false) {
        val media = player ?: return
        if (seeking) return
        position = to
        startAfterSeek = playAfter
        seeking = true
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) media.seekTo(to.toLong(), MediaPlayer.SEEK_CLOSEST)
            else media.seekTo(to)
        }.onFailure { unavailable() }
    }

    fun tick(span: PreviewSpan) {
        val media = player ?: return
        val at = runCatching { media.currentPosition }.getOrElse { unavailable(); return }
        if (at >= span.end || at < span.start - 100) {
            pause()
            position = if (at >= span.end) span.end else span.start
        } else {
            position = span.clamp(at)
        }
    }

    fun unavailable() {
        failed = true
        duration = 0
        close()
    }

    @Synchronized
    fun close() {
        val media = player
        player = null
        playing = false
        seeking = false
        startAfterSeek = false
        runCatching { media?.release() }
    }
}
