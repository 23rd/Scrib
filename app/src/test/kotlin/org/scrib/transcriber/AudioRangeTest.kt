package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRangeTest {
    @Test
    fun overlapPredicateKeepsOnlySegmentsTouchingTheHalfOpenRange() {
        val range = AudioRange(10_000, 20_000)
        assertTrue(TranscriptSegment(9_000, 10_500, "x").overlapsRange(range))
        assertTrue(TranscriptSegment(19_500, 21_000, "x").overlapsRange(range))
        assertTrue(TranscriptSegment(5_000, 25_000, "x").overlapsRange(range))
        assertTrue(TranscriptSegment(12_000, 15_000, "x").overlapsRange(range))
        // Touching exactly the half-open bounds is not overlapping.
        assertFalse(TranscriptSegment(0, 10_000, "x").overlapsRange(range))
        assertFalse(TranscriptSegment(20_000, 25_000, "x").overlapsRange(range))
        assertFalse(TranscriptSegment(0, 5_000, "x").overlapsRange(range))
        assertFalse(TranscriptSegment(25_000, 30_000, "x").overlapsRange(range))
    }

    @Test
    fun rebasingShiftsSegmentsAndWordsByTheRangeStartOnce() {
        val segments = listOf(
            TranscriptSegment(
                1_000, 2_000, "hi",
                words = listOf(TranscriptWord(1_000, 1_500, "hi"))
            )
        )
        val rebased = segments.rebasedToOriginal(AudioRange(30_000, 40_000))

        assertEquals(31_000L, rebased[0].startMs)
        assertEquals(32_000L, rebased[0].endMs)
        assertEquals(31_000L, rebased[0].words[0].startMs)
        assertEquals(31_500L, rebased[0].words[0].endMs)
    }

    @Test
    fun rebasingWithoutARangeOrWithAZeroStartChangesNothing() {
        val segments = listOf(TranscriptSegment(1_000, 2_000, "hi"))
        assertTrue(segments.rebasedToOriginal(null) === segments)
        assertTrue(segments.rebasedToOriginal(AudioRange(0, 40_000)) === segments)
    }
}
