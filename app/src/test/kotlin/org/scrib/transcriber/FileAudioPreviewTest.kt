package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Test

class FileAudioPreviewTest {
    @Test
    fun boundsDoNotExceedPlayerDuration() {
        assertEquals(PreviewSpan(0, 1_000), previewSpan(1_000, -100L to Long.MAX_VALUE, true))
        assertEquals(PreviewSpan(900, 900), previewSpan(1_000, 900L to 200L, true))
    }

    @Test
    fun missingDecodedDurationUsesWholePlayerRange() {
        assertEquals(PreviewSpan(0, 800), previewSpan(800, 0L to 0L, false))
    }

    @Test
    fun startingPreviewAtRangeEndRestartsFromRangeStart() {
        val span = PreviewSpan(100, 500)
        assertEquals(100, span.startFrom(500))
        assertEquals(100, span.startFrom(20))
        assertEquals(200, span.startFrom(200))
        assertEquals(500, span.clamp(800))
    }
}
