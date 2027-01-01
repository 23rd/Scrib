package org.scrib.transcriber

import android.content.Context
import java.io.File
import java.security.MessageDigest

/** Model-specific restriction. Auto preserves language hints from existing callers. */
enum class TinyAsrLanguage(val code: String?) {
    Auto(null), English("en"), Russian("ru"), Ukrainian("uk"), Invalid(null);

    fun resolve(hint: String?): String? = code ?: hint

    fun recognitionHint(hint: String?): String? {
        check(this != Invalid) { "Invalid TinyASR language setting" }
        return resolve(hint)
    }

    companion object {
        val choices = entries.filter { it != Invalid }

        fun fromStored(code: String?): TinyAsrLanguage =
            choices.firstOrNull { it.code == code } ?: Invalid
    }
}

/** Recognition and VAD weights from the same immutable upstream revision as the native engine. */
internal object TinyAsrAssets {
    private const val BASE = "https://raw.githubusercontent.com/dkaraush/tinyasr/" +
        "5a2c07675873c822163529cd90cdb9afadfebd7f/models/"

    data class Asset(val name: String, val bytes: Long, val unpackedBytes: Int, val sha256: String) {
        val url: String get() = BASE + name
    }

    val weights = Asset("en-ru-uk.tzf.gz", 33_400_935L, 38_257_705,
        "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53")
    val vad = Asset("silero_vad.onnx.gz", 1_945_092L, 2_327_524,
        "cf8770c9376f65ffb8c6667bbca0edb993d9768902b3a0200b1041bcb16adaa4")
    val languages = listOf("en", "ru", "uk")
    const val MODEL_NAME = "tinyasr-en-ru-uk.tzf.gz"
    val catalogEntry = WhisperModel(
        "tinyasr-en-ru-uk", "tinyasr (EN · RU · UA)", MODEL_NAME,
        weights.url, weights.bytes + vad.bytes, true, 1
    )

    fun isSelectedName(name: String?): Boolean = BuildConfig.TINY_ASR && name == MODEL_NAME

    // Always private, including Android versions where external app files can be modified
    // by other apps. Downloaded archives are never treated as executable code.
    private fun dir(context: Context) = File(context.filesDir, "tinyasr")
    fun file(context: Context, asset: Asset): File = File(dir(context), asset.name)

    fun ready(context: Context): Boolean = BuildConfig.TINY_ASR && listOf(weights, vad).all {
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

    fun download(context: Context, progress: (Long, Long) -> Unit, isCancelled: () -> Boolean): File {
        check(BuildConfig.TINY_ASR)
        val total = weights.bytes + vad.bytes
        var completed = 0L
        // Download the small prerequisite first. Only the complete pair counts as installed.
        for (asset in listOf(vad, weights)) {
            if (isCancelled()) throw ModelManager.CancelledDownloadException()
            val destination = file(context, asset)
            if (!verify(destination, asset, isCancelled)) {
                destination.delete()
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
        return file(context, weights)
    }

    fun delete(context: Context) {
        for (asset in listOf(vad, weights)) {
            val file = file(context, asset)
            file.delete()
            File(file.path + ".download-meta").delete()
            File(file.path + ".download-part").delete()
        }
    }
}
