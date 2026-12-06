package org.scrib.transcriber

import java.nio.FloatBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class AudioDenoiseTest {
    @Test
    fun delayedChunksNeverOverwriteUnreadInputAndFlushKeepsDuration() {
        val buffer = FloatBuffer.wrap(floatArrayOf(1f, 2f, 3f, 4f, 5f))
        var queued = floatArrayOf()
        val model = object : PcmDenoiser {
            override fun process(samples: FloatArray) = queued.also {
                queued = samples.map { it / 2 }.toFloatArray()
            }
            override fun finish() = queued
            override fun close() = Unit
        }
        denoisePcmInPlace(buffer, 5, model, CancellationToken(), chunkSize = 2)
        assertArrayEquals(floatArrayOf(0.5f, 1f, 1.5f, 2f, 2.5f), buffer.array(), 0f)
    }

    @Test
    fun refusesMisalignedOrNonFiniteOutput() {
        for (invalid in listOf(floatArrayOf(), floatArrayOf(Float.NaN), floatArrayOf(0f, 0f))) {
            val model = object : PcmDenoiser {
                override fun process(samples: FloatArray) = invalid
                override fun finish() = floatArrayOf()
                override fun close() = Unit
            }
            assertThrows(DecodeException::class.java) {
                denoisePcmInPlace(FloatBuffer.wrap(floatArrayOf(1f)), 1, model, CancellationToken())
            }
        }
    }

    @Test
    fun honorsCancellationBeforeCallingModel() {
        val token = CancellationToken().also { it.cancel() }
        val model = object : PcmDenoiser {
            override fun process(samples: FloatArray): FloatArray = error("Called after cancellation")
            override fun finish(): FloatArray = error("Called after cancellation")
            override fun close() = Unit
        }
        assertThrows(CancelledException::class.java) {
            denoisePcmInPlace(FloatBuffer.wrap(floatArrayOf(0f)), 1, model, token)
        }
    }
}
