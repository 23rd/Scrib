package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RecognitionProgressTest {
    private fun progress(
        audioMs: Long = 450_000,
        inferenceMs: Long = 60_000,
        running: Boolean = false,
        percent: Int = 100,
        stable: Boolean = true,
        selectedRange: Boolean = false,
        endpoint: Boolean = false
    ) = recognitionProgress(audioMs, inferenceMs, running, percent, stable, selectedRange, endpoint)

    @Test fun completedSpeedUsesRawTimings() {
        assertEquals(RecognitionProgress(7.5), progress())
        assertEquals(RecognitionProgress(0.5), progress(audioMs = 30_000))
    }

    @Test fun pendingAudioIsNotCountedAsProcessed() {
        assertEquals(RecognitionProgress(4.5, 270_000L), progress(running = true, percent = 60))
    }

    @Test fun unknownAndUnsettledProgressStayHidden() {
        assertNull(progress(audioMs = 0))
        assertNull(progress(inferenceMs = 0))
        assertNull(progress(inferenceMs = -1))
        assertNull(progress(running = true, percent = -1))
        assertNull(progress(running = true, percent = 0))
        assertNull(progress(running = true, percent = 100))
        assertNull(progress(running = true, percent = 101))
        assertNull(progress(running = true, percent = 60, stable = false))
    }

    @Test fun rangeEstimatesAndEndpointSpeedStayHidden() {
        assertNull(progress(running = true, percent = 60, selectedRange = true))
        assertEquals(RecognitionProgress(7.5), progress(selectedRange = true))
        assertNull(progress(endpoint = true))
        assertNull(progress(running = true, percent = 60, endpoint = true))
    }
}
