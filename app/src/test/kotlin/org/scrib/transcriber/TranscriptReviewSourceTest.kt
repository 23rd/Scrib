package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TranscriptReviewSourceTest {
    private val source = TranscriptReviewSource("clip.wav", "model", "Clip", "Original text.")

    @Test
    fun unchangedAndBlankDraftsDoNotCreateHistoryEntries() {
        for (draft in listOf(source.text, "", " \n")) {
            assertNull(source.newEntry(draft, "copy", 12L, "Reviewed Clip"))
        }
    }

    @Test
    fun reviewedCopyPreservesTheEditedTextWithoutInventingTimestamps() {
        val edited = " New line.\nSecond paragraph. "
        val copy = source.newEntry(edited, "copy", 12L, "Reviewed Clip")!!
        assertEquals("copy", copy.id)
        assertEquals(12L, copy.savedAtMs)
        assertEquals("Reviewed Clip", copy.title)
        assertEquals(source.fileName, copy.fileName)
        assertEquals(source.modelName, copy.modelName)
        assertEquals(edited, copy.text)
        assertTrue(copy.segments.isEmpty())
        assertEquals("Original text.", source.text)
    }
}
