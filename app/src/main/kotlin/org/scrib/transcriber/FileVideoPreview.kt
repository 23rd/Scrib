package org.scrib.transcriber

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private const val PREVIEW_LONG_EDGE = 640
private const val LEGACY_PIXEL_LIMIT = 2_500_000L

internal fun videoPreviewDimensions(width: Int, height: Int): Pair<Int, Int>? {
    if (width <= 0 || height <= 0) return null
    val scale = (PREVIEW_LONG_EDGE.toDouble() / maxOf(width, height)).coerceAtMost(1.0)
    return (width * scale).toInt().coerceAtLeast(1) to (height * scale).toInt().coerceAtLeast(1)
}

@Composable
internal fun FileVideoPreview(uri: Uri, positionMs: Long) {
    val context = LocalContext.current
    val decodeLock = remember(uri) { Mutex() }
    var hasVideo by remember(uri) { mutableStateOf<Boolean?>(null) }
    var frame by remember(uri) { mutableStateOf<Bitmap?>(null) }
    // Bucket pointer updates and debounce before doing any native decode. A slow decoder can
    // finish its current request but never runs concurrently with a newer one in this dialog.
    val bucket = (positionMs.coerceAtLeast(0L) / 200) * 200
    LaunchedEffect(uri, bucket, hasVideo) {
        if (hasVideo == false || uri.scheme != "content") return@LaunchedEffect
        delay(if (frame == null) 80 else 140)
        val (detected, result) = withContext(Dispatchers.IO) {
            decodeLock.withLock { readPreviewFrame(context, uri, bucket) }
        }
        if (!detected) {
            hasVideo = false
        } else if (result != null) {
            frame = result
        }
    }
    frame?.let {
        Image(
            bitmap = it.asImageBitmap(),
            contentDescription = stringResource(R.string.preview_video_frame),
            contentScale = ContentScale.Fit,
            modifier = Modifier.fillMaxWidth().heightIn(max = 142.dp)
                .clip(RoundedCornerShape(8.dp)).testTag("scrib/preview/video_frame")
        )
    }
}

private fun readPreviewFrame(context: Context, uri: Uri, ms: Long): Pair<Boolean, Bitmap?> {
    return runCatching {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { file ->
            val retriever = MediaMetadataRetriever()
            try {
                if (file.declaredLength >= 0) {
                    retriever.setDataSource(file.fileDescriptor, file.startOffset, file.declaredLength)
                } else if (file.startOffset == 0L) {
                    retriever.setDataSource(file.fileDescriptor)
                } else {
                    return@use false to null
                }
                if (retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") {
                    return@use false to null
                }
                val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
                    ?.toIntOrNull() ?: 0
                val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
                    ?.toIntOrNull() ?: 0
                val size = videoPreviewDimensions(width, height) ?: return@use true to null
                val time = ms.coerceAtMost(Long.MAX_VALUE / 1_000) * 1_000
                val mode = MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                val frame = if (Build.VERSION.SDK_INT >= 27) {
                    retriever.getScaledFrameAtTime(time, mode, size.first, size.second)
                } else if (width.toLong() * height <= LEGACY_PIXEL_LIMIT) {
                    retriever.getFrameAtTime(time, mode)?.let { full ->
                        val (w, h) = videoPreviewDimensions(full.width, full.height) ?: size
                        Bitmap.createScaledBitmap(full, w, h, true).also {
                            if (it !== full) full.recycle()
                        }
                    }
                } else {
                    null
                }
                true to frame
            } finally {
                retriever.release()
            }
        }
    }.getOrNull() ?: (false to null)
}
