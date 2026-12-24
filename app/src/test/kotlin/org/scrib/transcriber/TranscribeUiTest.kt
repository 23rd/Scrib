package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Test

class TranscribeUiTest {
    private val segments = listOf(
        TranscriptSegment(0, 1000, "This is a test for word spacings."),
        TranscriptSegment(1000, 2000, "Then"),
        TranscriptSegment(2000, 3000, "I don't know.")
    )
    private val canonical = "This is a test for word spacings. Then I don't know."

    @Test
    fun completedRecordingUsesAuthoritativePlainText() {
        val ui = TranscribeUi("recording", canonical, false, null, segments = segments)
        assertEquals(canonical, ui.formatted)
    }

    @Test
    fun timedFormatsStillUseSegments() {
        val ui = TranscribeUi("recording", canonical, false, null, segments = segments)
        for (format in listOf(TranscriptFormat.SRT, TranscriptFormat.VTT, TranscriptFormat.LRC)) {
            assertEquals(segments.format(format), ui.copy(format = format).formatted)
        }
    }

    @Test
    fun progressAndHistoryTextRemainUnchanged() {
        assertEquals(canonical, TranscribeUi("recording", canonical, true, null).formatted)
        assertEquals(canonical, TranscribeUi("recording", canonical, false, null).formatted)
        val chinese = TranscribeUi("recording", "你好世界", false, null,
            segments = listOf(TranscriptSegment(0, 1, "你好"), TranscriptSegment(1, 2, "世界")))
        assertEquals("你好世界", chinese.formatted)
    }
}
