package org.scrib.transcriber

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.DenoisedAudio
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserGtcrnModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig
import com.k2fsa.sherpa.onnx.OnlineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OnlineSpeechDenoiserConfig

internal class SherpaFileDenoiser(
    assets: AssetManager?,
    model: String = SherpaDenoiseModel.ASSET
) : PcmDenoiser {
    private val denoiser = OnlineSpeechDenoiser(
        assetManager = assets,
        config = OnlineSpeechDenoiserConfig(
            model = OfflineSpeechDenoiserModelConfig(
                gtcrn = OfflineSpeechDenoiserGtcrnModelConfig(model = model),
                numThreads = 1,
                provider = "cpu"
            )
        )
    )

    override fun process(samples: FloatArray): FloatArray =
        denoiser.run(samples, DENOISE_SAMPLE_RATE).checkedSamples()

    override fun finish(): FloatArray = denoiser.flush().checkedSamples()

    override fun close() = denoiser.release()

    private fun DenoisedAudio.checkedSamples(): FloatArray {
        if (samples.isNotEmpty() && sampleRate != DENOISE_SAMPLE_RATE) {
            throw DecodeException("Unexpected denoiser sample rate")
        }
        return samples
    }
}
