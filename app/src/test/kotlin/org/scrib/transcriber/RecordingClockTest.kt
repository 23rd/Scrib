package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingClockTest {
    @Test fun pauseFreezesDurationAndResumeExcludesGap() {
        val clock = RecordingClock(1000)
        assertEquals(1500L, clock.elapsed(2500))
        clock.pause(2500)
        assertTrue(clock.paused)
        assertEquals(1500L, clock.elapsed(12000))
        clock.resume(12000)
        assertFalse(clock.paused)
        assertEquals(2200L, clock.elapsed(12700))
    }

    @Test fun repeatedPauseAndResumeAreIdempotent() {
        val clock = RecordingClock(100)
        clock.pause(200)
        clock.pause(800)
        assertEquals(100L, clock.elapsed(2000))
        clock.resume(2000)
        clock.resume(2500)
        assertEquals(1100L, clock.elapsed(3000))
        clock.pause(3000)
        assertEquals(1100L, clock.elapsed(9900))
    }

    @Test fun stopWhilePausedOrWithoutAudioKeepsRecordedTime() {
        val clock = RecordingClock(100)
        clock.pause(100)
        assertEquals(0L, clock.elapsed(1200))
        clock.resume(1200)
        clock.pause(1300)
        assertEquals(100L, clock.elapsed(3000))
    }
}
