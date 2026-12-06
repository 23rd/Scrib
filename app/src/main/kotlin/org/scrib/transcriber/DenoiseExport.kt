package org.scrib.transcriber

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.roundToInt

internal object DenoiseExport {
    fun save(
        context: Context,
        source: Uri,
        destination: Uri,
        range: AudioRange?,
        cancellation: CancellationToken
    ) {
        require(source.scheme == "content" && destination.scheme == "content" && source != destination)
        val resolver = context.contentResolver
        val temp = File.createTempFile("clean-audio-", ".wav", context.cacheDir)
        try {
            val input = resolver.openFileDescriptor(source, "r") ?: throw DecodeException("Cannot read input")
            input.use {
                AudioDecoder.decodeToPcm16kMono(it, cancellation, context.cacheDir, range).use { decoded ->
                    require(decoded.sampleCount > 0)
                    denoiseDecodedAudio(context, decoded, cancellation)
                    temp.outputStream().buffered().use { output ->
                        writeWave(
                            output, decoded.samples.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer(),
                            decoded.sampleCount, cancellation
                        )
                    }
                }
            }
            if (cancellation.isCancelled) throw CancelledException()
            // Publish only a complete WAV. Let the final copy finish once it has begun.
            val output = resolver.openOutputStream(destination, "wt") ?: throw DecodeException("Cannot write output")
            output.use { stream -> temp.inputStream().use { it.copyTo(stream, 65_536) } }
        } finally {
            temp.delete()
        }
    }

    fun writeWave(output: OutputStream, pcm: FloatBuffer, count: Int, cancellation: CancellationToken) {
        require(count in 1..pcm.limit() && count <= (Int.MAX_VALUE - 36) / 2)
        val audioBytes = count * 2
        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        header.put("RIFF".toByteArray(Charsets.US_ASCII)).putInt(36 + audioBytes)
        header.put("WAVEfmt ".toByteArray(Charsets.US_ASCII)).putInt(16)
        header.putShort(1).putShort(1).putInt(DENOISE_SAMPLE_RATE).putInt(DENOISE_SAMPLE_RATE * 2)
        header.putShort(2).putShort(16)
        header.put("data".toByteArray(Charsets.US_ASCII)).putInt(audioBytes)
        output.write(header.array())
        val buffer = ByteBuffer.allocate(16_384).order(ByteOrder.LITTLE_ENDIAN)
        val samples = pcm.duplicate().apply { position(0) }
        var remaining = count
        while (remaining > 0) {
            if (cancellation.isCancelled) throw CancelledException()
            buffer.clear()
            val n = minOf(remaining, buffer.capacity() / 2)
            repeat(n) {
                val value = samples.get()
                require(value.isFinite())
                val normalized = value.coerceIn(-1f, 1f)
                buffer.putShort((normalized * if (normalized < 0) 32_768 else 32_767).roundToInt().toShort())
            }
            output.write(buffer.array(), 0, buffer.position())
            remaining -= n
        }
    }
}
