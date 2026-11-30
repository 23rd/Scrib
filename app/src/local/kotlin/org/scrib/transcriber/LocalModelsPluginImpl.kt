package org.scrib.transcriber

import android.content.Context

class LocalModelsPluginImpl : LocalModelsPlugin {

    @Volatile
    private var engine: TranscriptionEngine? = null

    @Volatile
    private var tinyAsr: TinyAsrTranscriptionEngine? = null

    @Synchronized
    override fun engine(context: Context): TranscriptionEngine {
        if (TinyAsrAssets.isSelectedName(ModelManager.activeFileName(context))) {
            return tinyAsrEngine(context)
        }
        return engine ?: GgmlTranscriptionEngine(context.applicationContext).also { engine = it }
    }

    @Synchronized
    private fun tinyAsrEngine(context: Context): TinyAsrTranscriptionEngine =
        tinyAsr ?: TinyAsrTranscriptionEngine(context.applicationContext).also { tinyAsr = it }

    override fun releaseModels() {
        engine?.releaseModel()
        tinyAsr?.releaseModel()
    }

    override fun usesVadModel(modelPath: String): Boolean =
        !(BuildConfig.TINY_ASR && modelPath.endsWith("/tinyasr/" + TinyAsrAssets.weights.name)) &&
            TranscribeModel.usesVad(modelPath)

    override fun selfTest(context: Context): SelfTestResult {
        val active = ModelManager.openActiveModel(context)
            ?: return SelfTestResult(context.getString(R.string.status_selftest_needs_model), true)
        return try {
            if (TinyAsrAssets.isSelectedName(ModelManager.activeFileName(context))) {
                val text = tinyAsrEngine(context).verifySample()
                check(text.isNotBlank()) { "No speech recognized" }
                return SelfTestResult(context.getString(R.string.status_selftest_ok, text), false)
            }
            val model = TranscribeModel.load(active.path)
            try {
                val session = model.openSession(CpuConfig.preferredThreadCount)
                try {
                    val samples = context.assets.open("jfk.wav").use { WavDecoder.decode(it) }
                    val pcm = pcmBuffer(samples)
                    session.run(pcm, samples.size, "en", null, false, null)
                    val text = session.fullText.orEmpty()
                    SelfTestResult(context.getString(R.string.status_selftest_ok, text.trim()), false)
                } finally {
                    session.release()
                }
            } finally {
                model.release()
            }
        } catch (e: Throwable) {
            SelfTestResult(context.getString(R.string.status_selftest_failed, e.message ?: ""), true)
        }
    }
}
