package org.scrib.transcriber

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GtcrnWeightImportTest {
    private fun len(field: Int, payload: ByteArray) =
        byteArrayOf((field * 8 + 2).toByte(), payload.size.toByte()) + payload

    private fun model(type: Int = 1, weights: ByteArray = byteArrayOf(0, 0, 0, 63)) =
        len(7, len(5, byteArrayOf(16, type.toByte()) + len(9, weights)) + len(1, byteArrayOf(8, 1)))

    @Test fun acceptsFiniteReplacementWeights() {
        val original = model()
        assertTrue(GtcrnWeightImport.isCompatible(original, original))
        assertTrue(GtcrnWeightImport.isCompatible(original, model(weights = byteArrayOf(0, 0, 64, 63))))
    }

    @Test fun rejectsNonFiniteWeights() {
        val original = model()
        assertFalse(GtcrnWeightImport.isCompatible(original, model(weights = byteArrayOf(0, 0, -128, 127))))
        assertFalse(GtcrnWeightImport.isCompatible(original, model(weights = byteArrayOf(0, 0, -64, -1))))
    }

    @Test fun rejectsChangesOutsideFloatWeightBytes() {
        val original = model()
        assertFalse(GtcrnWeightImport.isCompatible(original, model(type = 6)))
        assertFalse(GtcrnWeightImport.isCompatible(original, original.copyOf().apply { this[lastIndex] = 2 }))
        assertFalse(GtcrnWeightImport.isCompatible(original, original + byteArrayOf(0)))
        assertFalse(GtcrnWeightImport.isCompatible(original, original.copyOf().apply {
            this[1] = 100
        }))
    }

    @Test fun rejectsMalformedTemplatesAndModelsWithoutRawFloatWeights() {
        val truncated = model().dropLast(1).toByteArray()
        assertFalse(GtcrnWeightImport.isCompatible(truncated, truncated))
        val noFloatWeights = model(type = 6)
        assertFalse(GtcrnWeightImport.isCompatible(noFloatWeights, noFloatWeights))
    }
}
