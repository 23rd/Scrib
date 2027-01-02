package org.scrib.transcriber

data class WhisperModel(
    val id: String,
    val displayName: String,
    val fileName: String,
    val url: String,
    val approxBytes: Long,
    val multilingual: Boolean,
    val tier: Int,
    val recommended: Boolean = false,
    val custom: Boolean = false,
    val license: String? = null,
    val sha256: String? = null
)

object ModelCatalog {

    private const val BASE = "https://huggingface.co/ggerganov/whisper.cpp/resolve/main/"

    // The ggml weights every family but whisper is published in, one file per model and quant.
    private const val GGUF = "https://huggingface.co/handy-computer/"

    // Silero VAD, which finds the speech in a recording. It transcribes nothing on its own and is
    // never the active model — it is a small companion to whichever whisper model is chosen.
    const val VAD_FILE = "ggml-silero-v5.1.2.bin"
    const val VAD_URL = "https://huggingface.co/ggml-org/whisper-vad/resolve/main/$VAD_FILE"
    const val SHERPA_VAD_FILE = "silero_vad.onnx"
    const val SHERPA_VAD_URL = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/$SHERPA_VAD_FILE"

    private fun standard(
        id: String,
        displayName: String,
        fileName: String,
        approxBytes: Long,
        multilingual: Boolean,
        tier: Int,
        recommended: Boolean = false
    ) = WhisperModel(id, displayName, fileName, BASE + fileName, approxBytes, multilingual, tier, recommended)

    private fun gguf(
        id: String,
        displayName: String,
        fileName: String,
        approxBytes: Long,
        multilingual: Boolean,
        tier: Int,
        recommended: Boolean = false
    ) = WhisperModel(id, displayName, fileName, GGUF + id + "/resolve/main/" + fileName, approxBytes, multilingual, tier, recommended)

    private const val FRITTER_FILE = "Fritter-Q4_K_M.gguf"
    private const val FRITTER_REV = "e47de97f5fe10dcd9d9b340cc00df6491d4f2c05"
    private val fritter = WhisperModel(
        id = "fritter-0.6b-v1.6",
        displayName = "Fritter",
        fileName = FRITTER_FILE,
        url = "https://huggingface.co/Fritter-ASR/Fritter/resolve/$FRITTER_REV/gguf/$FRITTER_FILE",
        approxBytes = 475_491_872,
        multilingual = false,
        tier = 4,
        license = "CC BY-NC 4.0",
        sha256 = "042a7e238527cc5aba7bebecea18a02fb7691d2cba290e938a2c3aaa269911d5"
    )

    val MODELS: List<WhisperModel> = listOf(
        standard("tiny-q8_0", "Tiny", "ggml-tiny-q8_0.bin", 43_500_000, true, 1),
        standard("base-q8_0", "Base", "ggml-base-q8_0.bin", 81_800_000, true, 2, recommended = true),
        standard("small-q8_0", "Small", "ggml-small-q8_0.bin", 264_500_000, true, 3),
        standard("medium-q8_0", "Medium", "ggml-medium-q8_0.bin", 823_400_000, true, 4),
        standard("large-v3-turbo-q8_0", "Large v3 Turbo", "ggml-large-v3-turbo-q8_0.bin", 874_200_000, true, 5),
        standard("tiny.en-q8_0", "Tiny (English)", "ggml-tiny.en-q8_0.bin", 43_500_000, false, 1),
        standard("base.en-q8_0", "Base (English)", "ggml-base.en-q8_0.bin", 81_800_000, false, 2),
        standard("small.en-q8_0", "Small (English)", "ggml-small.en-q8_0.bin", 264_500_000, false, 3),
        // The families below are not whisper at all: one ggml library reads them all, one file is
        // the whole model, and the quant is part of the file name. Ordered by what a phone can
        // still run at a sensible pace, cheapest first.
        gguf("moonshine-tiny-gguf", "Moonshine Tiny", "moonshine-tiny-Q8_0.gguf", 35_500_000, false, 1),
        gguf("moonshine-streaming-tiny-gguf", "Moonshine Tiny Live", "moonshine-streaming-tiny-Q8_0.gguf", 50_500_000, false, 2),
        gguf("parakeet-tdt_ctc-110m-gguf", "Parakeet English", "parakeet-tdt_ctc-110m-Q4_K_M.gguf", 90_000_000, false, 2, recommended = true),
        gguf("canary-180m-flash-gguf", "Canary Flash", "canary-180m-flash-Q4_K_M.gguf", 139_200_000, true, 3),
        WhisperModel(
            id = "gigaam-v4-e2e-rnnt-gguf",
            displayName = "GigaAM v4",
            fileName = "gigaam-v4-e2e-rnnt-Q4_K_M.gguf",
            url = GGUF + "gigaam-v4-e2e-rnnt-gguf/resolve/442d9ac7b0e71f6db48ad8021600a51bf48509c8/" +
                "gigaam-v4-e2e-rnnt-Q4_K_M.gguf",
            approxBytes = 143_673_344L, multilingual = true, tier = 3,
            license = "MIT",
            sha256 = "69720d3f4f3b9e92babc29afb4c556569095b31c4581a696804dd236d4d26fbc"
        ),
        gguf("SenseVoiceSmall-gguf", "SenseVoice Small", "SenseVoiceSmall-Q4_K_M.gguf", 145_700_000, true, 3),
        gguf("gigaam-v3-ctc-gguf", "GigaAM v3", "gigaam-v3-ctc-Q4_K_M.gguf", 182_200_000, false, 4),
        WhisperModel(
            id = "cohere-transcribe-2.0-nano-gguf",
            displayName = "Cohere Transcribe 2 Nano",
            fileName = "cohere-transcribe-2.0-nano-Q4_K_M.gguf",
            url = GGUF + "cohere-transcribe-2.0-nano-gguf/resolve/e964315c3683c5c767418452ccce0819f455ac11/" +
                "cohere-transcribe-2.0-nano-Q4_K_M.gguf",
            approxBytes = 334_728_224L, multilingual = true, tier = 4,
            license = "Apache 2.0",
            sha256 = "96685bb54510d43e6cd7c729d02931a232466721cc4de3cec5d5d4f3438bcf81"
        ),
        gguf("parakeet-tdt-0.6b-v3-gguf", "Parakeet Multilingual", "parakeet-tdt-0.6b-v3-Q4_K_M.gguf", 485_400_000, true, 4),
        gguf("nemotron-3.5-asr-streaming-0.6b-gguf", "Nemotron Streaming", "nemotron-3.5-asr-streaming-0.6b-Q4_K_M.gguf", 495_800_000, true, 5)
    ) + listOfNotNull(
        fritter.takeIf { BuildConfig.COMMUNITY_MODELS }
    ) + if (BuildConfig.TINY_ASR) TinyAsrAssets.packs.map { it.catalogEntry } else emptyList()

    val PARAKEET_LANGUAGES: List<String> = listOf(
        "bg", "cs", "da", "de", "el", "en", "es", "et", "fi", "fr", "hr", "hu", "it",
        "lt", "lv", "mt", "nl", "pl", "pt", "ro", "ru", "sk", "sl", "sv", "uk"
    )

    fun byFileName(fileName: String): WhisperModel? = MODELS.firstOrNull { it.fileName == fileName }

    fun isEnglishOnly(fileName: String): Boolean {
        val name = fileName.lowercase()
        if (name.contains(".en-") || name.contains(".en.") || name.endsWith(".en.bin")) {
            return true
        }
        if (name.contains("gigaam-v4")) return false
        // A gguf file carries the quant in its name rather than a language marker, so the families
        // that only ever transcribe English are recognised by what they are called.
        return name.contains("moonshine") || name.contains("gigaam") || name.contains("110m") ||
            name.startsWith("fritter-")
    }

    fun customModel(fileName: String, url: String): WhisperModel = WhisperModel(
        id = "custom:$fileName",
        displayName = fileName.removePrefix("ggml-").removeSuffix(".bin").removeSuffix(".gguf"),
        fileName = fileName,
        url = url,
        approxBytes = 0,
        multilingual = !isEnglishOnly(fileName),
        tier = 3,
        custom = true
    )
}
