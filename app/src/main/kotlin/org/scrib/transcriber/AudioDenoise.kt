package org.scrib.transcriber

import android.content.Context
import java.nio.ByteOrder
import java.nio.FloatBuffer

interface PcmDenoiser : AutoCloseable {
    fun process(samples: FloatArray): FloatArray
    fun finish(): FloatArray
}

internal const val DENOISE_SAMPLE_RATE = 16_000

// Input and output overlap only where input has already been read. This keeps extra RAM bounded
// even when the decoder has mapped a recording that cannot fit in anonymous memory.
internal fun denoisePcmInPlace(
    pcm: FloatBuffer,
    sampleCount: Int,
    denoiser: PcmDenoiser,
    cancellation: CancellationToken,
    chunkSize: Int = 8_192
) {
    require(sampleCount in 0..pcm.limit() && chunkSize > 0)
    var consumed = 0
    var written = 0
    val input = pcm.duplicate()
    val output = pcm.duplicate()
    fun checkCancellation() {
        if (cancellation.isCancelled) throw CancelledException()
    }
    fun append(values: FloatArray) {
        if (values.size > consumed - written || values.any { !it.isFinite() }) {
            throw DecodeException("Denoiser produced invalid audio")
        }
        output.position(written)
        output.put(values)
        written += values.size
    }
    while (consumed < sampleCount) {
        checkCancellation()
        val samples = FloatArray(minOf(chunkSize, sampleCount - consumed))
        input.position(consumed)
        input.get(samples)
        consumed += samples.size
        append(denoiser.process(samples))
    }
    checkCancellation()
    append(denoiser.finish())
    checkCancellation()
    if (written != sampleCount) throw DecodeException("Denoiser changed the audio length")
}

internal fun denoiseDecodedAudio(context: Context, pcm: DecodedAudio, cancellation: CancellationToken) {
    if (cancellation.isCancelled) throw CancelledException()
    if (pcm.sampleCount == 0) return
    val denoiser = SherpaPlugins.plugin?.openDenoiser(context)
        ?: throw DecodeException("Local denoising requires Scrib Max")
    denoiser.use {
        denoisePcmInPlace(
            pcm.samples.duplicate().order(ByteOrder.nativeOrder()).asFloatBuffer(),
            pcm.sampleCount, it, cancellation
        )
    }
}
