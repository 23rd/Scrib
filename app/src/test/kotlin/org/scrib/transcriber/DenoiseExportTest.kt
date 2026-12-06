package org.scrib.transcriber

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import org.junit.Assert.assertEquals
import org.junit.Test

class DenoiseExportTest {
    @Test fun writesMonoPcmWithExactFrameCountAndClips() {
        val out = ByteArrayOutputStream()
        val input = FloatBuffer.wrap(floatArrayOf(-2f, 0f, 2f, .5f))
        input.position(1)
        DenoiseExport.writeWave(out, input, 3, CancellationToken())
        val wav = out.toByteArray()
        val bytes = ByteBuffer.wrap(wav).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVEfmt ", String(wav, 8, 8, Charsets.US_ASCII))
        assertEquals("data", String(wav, 36, 4, Charsets.US_ASCII))
        assertEquals(42, bytes.getInt(4))
        assertEquals(1, bytes.getShort(22).toInt())
        assertEquals(16_000, bytes.getInt(24))
        assertEquals(6, bytes.getInt(40))
        assertEquals(50, wav.size)
        assertEquals(-32_768, bytes.getShort(44).toInt())
        assertEquals(0, bytes.getShort(46).toInt())
        assertEquals(32_767, bytes.getShort(48).toInt())
        assertEquals(1, input.position())
    }

    @Test(expected = CancelledException::class)
    fun honoursCancellation() {
        val token = CancellationToken().apply { cancel() }
        DenoiseExport.writeWave(ByteArrayOutputStream(), FloatBuffer.wrap(floatArrayOf(0f)), 1, token)
    }
}
