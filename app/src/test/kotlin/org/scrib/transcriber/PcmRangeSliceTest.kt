package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PcmRangeSliceTest {
    @Test
    fun retainsOnlyOverlappingPcmFramesAtBothBoundaries() {
        val frameBytes = 2
        val samples = 16_000
        val startUs = 10_000_000L
        val endUs = 50_000_000L
        val head = AudioDecoder.pcmRangeSlice(
            samples * frameBytes, 9_960_000L, samples, frameBytes, startUs, endUs
        )
        assertEquals(640 * frameBytes, head.offset)
        assertEquals(15_360 * frameBytes, head.size)
        val tail = AudioDecoder.pcmRangeSlice(
            samples * frameBytes, 49_960_000L, samples, frameBytes, startUs, endUs
        )
        assertEquals(0, tail.offset)
        assertEquals(640 * frameBytes, tail.size)
        // Old PTS-only filtering accepted the whole last second: at 16kHz that leaked 15,360
        // extra frames (960ms), exactly enough to expose words outside the requested range.
        assertEquals(samples * frameBytes, head.size + tail.size)
    }

    @Test
    fun contiguousBuffersYieldExactRequestedNumberOfFrames() {
        val rate = 16_000
        val frameBytes = 2
        var collected = 0L
        // 1.024s buffers are not aligned to the millisecond trim positions.
        val framesPerChunk = 16_384
        for (i in 0 until 60) {
            val ptsUs = i * framesPerChunk * 1_000_000L / rate
            val slice = AudioDecoder.pcmRangeSlice(
                framesPerChunk * frameBytes, ptsUs, rate, frameBytes, 10_000_000L, 50_000_000L
            )
            assertTrue(slice.offset + slice.size <= framesPerChunk * frameBytes)
            collected += slice.size / frameBytes
        }
        assertEquals(40L * rate, collected)
    }

    @Test
    fun fractionalFrameBoundariesKeepWholeInterleavedFramesOnly() {
        val slice = AudioDecoder.pcmRangeSlice(
            441 * 8, 0L, 44_100, 8, 1_000L, 2_000L
        )
        assertEquals(45 * 8, slice.offset)
        assertEquals(44 * 8, slice.size)
    }

    @Test
    fun buffersOutsideRangeAreEmptyAndInteriorBufferIsUntouched() {
        fun clip(pts: Long) = AudioDecoder.pcmRangeSlice(
            32_000, pts, 16_000, 2, 1_000_000L, 3_000_000L
        )
        assertEquals(0, clip(0L).size)
        assertEquals(0, clip(3_000_000L).size)
        assertEquals(AudioDecoder.PcmSlice(0, 32_000), clip(1_000_000L))
    }

    @Test
    fun distantRangeBoundsCannotOverflow() {
        assertEquals(
            AudioDecoder.PcmSlice(0, 32_000),
            AudioDecoder.pcmRangeSlice(32_000, -1L, 16_000, 2, -1L, Long.MAX_VALUE)
        )
        assertEquals(
            0, AudioDecoder.pcmRangeSlice(32_000, -1L, 16_000, 2, Long.MAX_VALUE, Long.MAX_VALUE).size
        )
    }

    @Test(expected = DecodeException::class)
    fun incompleteFramesFailExplicitlyRatherThanCorruptingRange() {
        AudioDecoder.pcmRangeSlice(32769, 0L, 16_000, 2, 10L, 100L)
    }
}
