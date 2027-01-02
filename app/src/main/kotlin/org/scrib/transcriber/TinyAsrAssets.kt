package org.scrib.transcriber

import android.content.Context
import java.io.File
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import java.security.MessageDigest

/** Model-specific restriction. Auto preserves language hints from existing callers. */
enum class TinyAsrLanguage(val code: String?) {
    Auto(null), English("en"), Russian("ru"), Ukrainian("uk"),
    Hindi("hi"), Marathi("mr"), Urdu("ur"), Invalid(null);

    fun resolve(hint: String?): String? = code ?: hint

    fun recognitionHint(hint: String?): String? {
        check(this != Invalid) { "Invalid TinyASR language setting" }
        return resolve(hint)
    }

    companion object {
        val choices = entries.filter { it != Invalid }

        fun choicesFor(codes: Set<String>) = choices.filter { it.code == null || it.code in codes }

        fun fromStored(code: String?, codes: Set<String>): TinyAsrLanguage =
            choicesFor(codes).firstOrNull { it.code == code } ?: Invalid
    }
}

/** Immutable recognizer/VAD pairs; the legacy pack keeps its original on-disk files. */
internal object TinyAsrAssets {
    private const val LEGACY_REV = "5a2c07675873c822163529cd90cdb9afadfebd7f"
    private const val RUNTIME_REV = "82df8aaa266baacd80f54f80459028dd24e55b31"

    data class Asset(
        val name: String, val bytes: Long, val unpackedBytes: Int, val sha256: String,
        val revision: String = LEGACY_REV, val storageName: String = name
    ) {
        val url: String get() = "https://raw.githubusercontent.com/dkaraush/tinyasr/$revision/models/$name"
    }

    data class Pack(
        val modelName: String, val displayName: String, val weights: Asset, val vad: Asset,
        val languages: Set<String>, val sampleName: String, val sampleLanguage: String,
        val defaultLanguage: TinyAsrLanguage = TinyAsrLanguage.Auto
    ) {
        val catalogEntry = WhisperModel(
            modelName.removeSuffix(".tzf.gz"), displayName, modelName, weights.url,
            weights.bytes + vad.bytes, languages.size > 1, 1
        )
        val allowsAuto get() = defaultLanguage == TinyAsrLanguage.Auto
        val languageChoices get() = TinyAsrLanguage.choicesFor(languages).filter { allowsAuto || it != TinyAsrLanguage.Auto }

        fun fromStored(code: String?): TinyAsrLanguage =
            if (code == null) defaultLanguage
            else languageChoices.firstOrNull { it.code == code } ?: TinyAsrLanguage.Invalid
        fun nativeCode(language: String?): String? =
            language?.lowercase()?.substringBefore('-')?.takeIf { it in languages }?.let {
                when (it) {
                    "hi" -> "hi-Deva"
                    "mr" -> "mr-Deva"
                    else -> it
                }
            }

        val nativeCandidates get() = languages.joinToString(",") { checkNotNull(nativeCode(it)) }

    }

    val weights = Asset("en-ru-uk.tzf.gz", 33_400_935L, 38_257_705,
        "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53")
    val vad = Asset("silero_vad.onnx.gz", 1_945_092L, 2_327_524,
        "cf8770c9376f65ffb8c6667bbca0edb993d9768902b3a0200b1041bcb16adaa4")
    const val MODEL_NAME = "tinyasr-en-ru-uk.tzf.gz"
    const val INDIC_MODEL_NAME = "tinyasr-hi-mr-ur.tzf.gz"
    val legacy = Pack(MODEL_NAME, "tinyasr (EN · RU · UA)", weights, vad,
        setOf("en", "ru", "uk"), "jfk.wav", "en")
    val indic = Pack(INDIC_MODEL_NAME, "tinyasr (HI · MR · UR)",
        Asset("hi-mr-ur.tzf.gz", 31_845_599L, 42_916_681,
            "5f537351717b1770462a9d5b5c073e02a8f861b7610afcf517f7b7127cff3840",
            RUNTIME_REV, "hi-mr-ur/hi-mr-ur.tzf.gz"),
        Asset("silero_vad.onnx.gz", 1_936_861L, 2_204_103,
            "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
            RUNTIME_REV, "hi-mr-ur/silero_vad.onnx.gz"),
        setOf("hi", "mr", "ur"), "tinyasr-hi.wav", "hi", TinyAsrLanguage.Hindi)
    val packs = listOf(legacy, indic)

    fun pack(name: String?): Pack? = packs.firstOrNull { it.modelName == name }
    fun selectedPack(name: String?): Pack? = if (BuildConfig.TINY_ASR) pack(name) else null
    fun isSelectedName(name: String?): Boolean = selectedPack(name) != null

    // Auto requires TinyLID in API 10. Bundle only in TinyASR-enabled local builds so
    // an existing offline language pack remains usable immediately after updating.
    fun loadLid(context: Context): ByteArray {
        val packed = context.assets.open("tinylid.binpack").use { input ->
            readExact(input, 3_878_012)
        }
        check(packed.size == 3_878_012 && sha256(packed) ==
            "3c5a84e8ef21c8245f07a9fe1f3ea2c0bf1366b2a2db7ecc26668d491ecf8e79") {
            "Invalid TinyLID archive"
        }
        val raw = GZIPInputStream(ByteArrayInputStream(packed)).use { input ->
            readExact(input, 4_443_098)
        }
        check(raw.size == 4_443_098 && sha256(raw) ==
            "fd4535843d26625a3267b5ca269e145007c62188da718672930bb409653e64bc") {
            "Invalid TinyLID model"
        }
        return raw
    }

    private fun readExact(input: InputStream, size: Int): ByteArray {
        val data = ByteArray(size)
        var offset = 0
        while (offset < size) {
            val count = input.read(data, offset, size - offset)
            check(count > 0) { "Truncated TinyLID model" }
            offset += count
        }
        check(input.read() == -1) { "Oversized TinyLID model" }
        return data
    }

    private fun sha256(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256")
        .digest(bytes).joinToString("") { "%02x".format(it) }

    // Always private, including Android versions where external app files can be modified
    // by other apps. Downloaded archives are never treated as executable code.
    private fun dir(context: Context) = File(context.filesDir, "tinyasr")
    fun file(context: Context, asset: Asset): File = File(dir(context), asset.storageName)

    fun ready(context: Context, pack: Pack): Boolean = BuildConfig.TINY_ASR && listOf(pack.weights, pack.vad).all {
        val f = file(context, it)
        f.isFile && f.length() == it.bytes
    }

    fun verify(path: File, asset: Asset, isCancelled: () -> Boolean): Boolean {
        if (!path.isFile || path.length() != asset.bytes) return false
        val digest = MessageDigest.getInstance("SHA-256")
        path.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                if (isCancelled()) throw ModelManager.CancelledDownloadException()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) } == asset.sha256
    }

    fun download(context: Context, pack: Pack, progress: (Long, Long) -> Unit, isCancelled: () -> Boolean): File {
        check(BuildConfig.TINY_ASR)
        val total = pack.weights.bytes + pack.vad.bytes
        var completed = 0L
        // Download the small prerequisite first. Only the complete pair counts as installed.
        for (asset in listOf(pack.vad, pack.weights)) {
            if (isCancelled()) throw ModelManager.CancelledDownloadException()
            val destination = file(context, asset)
            if (!verify(destination, asset, isCancelled)) {
                destination.delete()
                destination.parentFile?.mkdirs()
                ResumableModelDownload.download(
                    asset.url, destination, asset.bytes - 1,
                    onProgress = { done, _ -> progress(completed + done, total) },
                    isCancelled = isCancelled,
                    expectedSize = asset.bytes,
                    expectedSha256 = asset.sha256
                )
            }
            completed += asset.bytes
            progress(completed, total)
        }
        return file(context, pack.weights)
    }

    fun delete(context: Context, pack: Pack) {
        for (asset in listOf(pack.vad, pack.weights)) {
            val file = file(context, asset)
            file.delete()
            File(file.path + ".download-meta").delete()
            File(file.path + ".download-part").delete()
        }
    }
}
