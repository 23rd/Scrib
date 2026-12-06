package org.scrib.transcriber

import android.content.Context
import android.net.Uri
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal object SherpaDenoiseModel {
    const val ASSET = "gtcrn_simple.onnx"
    private val imports = Mutex()
    private val modelLock = Any()

    private fun active(context: Context) = File(context.filesDir, "gtcrn-custom.onnx")

    fun isCustom(context: Context): Boolean = active(context).isFile

    fun reset(context: Context): Boolean = synchronized(modelLock) {
        val previous = active(context)
        !previous.exists() || previous.delete()
    }

    fun open(context: Context): PcmDenoiser = synchronized(modelLock) {
        val model = active(context)
        if (model.isFile) SherpaFileDenoiser(null, model.absolutePath)
        else SherpaFileDenoiser(context.assets)
    }

    suspend fun import(context: Context, uri: Uri) = imports.withLock {
        val app = context.applicationContext
        withContext(Dispatchers.IO) {
            val incoming = File.createTempFile("gtcrn-check-", ".onnx", app.cacheDir)
            val pending = File.createTempFile("gtcrn-pending-", ".onnx", app.filesDir)
            try {
                val cap = GtcrnWeightImport.MAX_BYTES
                val source = requireNotNull(app.contentResolver.openInputStream(uri))
                source.use { input ->
                    incoming.outputStream().use { output ->
                        val buffer = ByteArray(16 * 1024)
                        var total = 0
                        while (true) {
                            ensureActive()
                            val count = input.read(buffer)
                            if (count == -1) break
                            total += count
                            require(total <= cap)
                            output.write(buffer, 0, count)
                        }
                    }
                }
                val reference = app.assets.open(ASSET).use { it.readBytes() }
                require(GtcrnWeightImport.isCompatible(reference, incoming.readBytes()))
                SherpaModel.validateDenoiser(app, incoming)
                incoming.copyTo(pending, overwrite = true)
                ensureActive()
                synchronized(modelLock) {
                    check(pending.renameTo(active(app)))
                }
            } finally {
                incoming.delete()
                pending.delete()
            }
        }
    }

    // Called in the separate native probe process.
    fun test(file: File) {
        SherpaFileDenoiser(null, file.absolutePath).use { model ->
            var count = 0
            listOf(997, 1601, 8192).forEach { length ->
                val result = model.process(FloatArray(length) { i -> (i % 31 - 15) * .001f })
                check(result.all(Float::isFinite))
                count += result.size
            }
            val last = model.finish()
            check(last.all(Float::isFinite) && count + last.size == 10790)
        }
    }
}
