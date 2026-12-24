package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DictationTakeTextTest {
    @Test fun emptyTakeIsSafe() {
        assertEquals(0, DictationTakeText().rollbackLength(null) { error("unexpected read") })
    }
    @Test fun onlyCurrentTakeIncludingSeparatorAndUtf16() {
        val take = DictationTakeText()
        take.committed(" hello", 6)
        take.committed(" 👋", 12)
        assertEquals(9, take.rollbackLength(15) { n -> " hello 👋".takeLast(n) })
        assertNull(take.rollbackLength(16) { " hello 👋" })
        assertNull(take.rollbackLength(15) { " hello 👌" })
    }
    @Test fun refusesUnknownContextOrManualEdits() {
        val take = DictationTakeText()
        take.committed("hello", null)
        assertNull(take.rollbackLength(5) { "hello" })
        take.clear()
        take.committed("hello", 4)
        take.invalidate()
        assertNull(take.rollbackLength(9) { "hello" })
    }
    @Test fun refusesNoncontiguousAndBoundsContext() {
        val take = DictationTakeText()
        take.committed("first", 0)
        take.committed("second", 1)
        assertNull(take.rollbackLength(11) { "firstsecond" })
        take.clear()
        take.committed("a".repeat(16_385), 0)
        assertNull(take.rollbackLength(16_385) { error("unexpected large read") })
    }
    @Test fun selectsOnlyTheCurrentTakeInAnOfflineEditor() {
        val editor = Editor("prefix|suffix", 7, 7)
        val take = DictationTakeText()
        editor.commit(take, " first")
        editor.commit(take, " 👋")
        assertEquals("prefix| first 👋suffix", editor.text)
        assertEquals(DictationTakeText.Selection(7, 16), editor.select(take))
        assertEquals(" first 👋", editor.selectedText())
        editor.replaceSelection("")
        assertEquals("prefix|suffix", editor.text)
    }

    @Test fun selectingAndDictatingAgainReplacesOnlyThePreviousTake() {
        val editor = Editor("Before After", 6, 6)
        val take = DictationTakeText()
        editor.commit(take, " first")
        assertEquals(DictationTakeText.Selection(6, 12), editor.select(take))
        take.clear()
        editor.commit(take, " second")
        assertEquals(DictationTakeText.Selection(6, 13), editor.select(take))
        assertEquals(" second", editor.selectedText())
        assertEquals("Before second After", editor.text)
    }

    @Test fun canSelectNewTextReplacingAnExistingReverseSelection() {
        val editor = Editor("left wrong right", 10, 5)
        val take = DictationTakeText()
        editor.commit(take, "correct")
        assertEquals(DictationTakeText.Selection(5, 12), editor.select(take))
        assertEquals("correct", editor.selectedText())
        assertEquals("left correct right", editor.text)
    }

    @Test fun noSelectionForEmptyOrChangedContext() {
        val take = DictationTakeText()
        val editor = Editor("before", 6, 6)
        assertNull(editor.select(take))
        editor.commit(take, " hello")
        editor.start = 0
        editor.end = 0
        assertNull(editor.select(take))
        editor.start = editor.text.length
        editor.end = editor.start
        editor.text = "before hallo"
        assertNull(editor.select(take))
        editor.text = "before hello"
        take.invalidate()
        assertNull(editor.select(take))
    }

    @Test fun aNewSelectionBetweenDeltasInvalidatesTheTake() {
        val take = DictationTakeText()
        val editor = Editor("prefix", 6, 6)
        editor.commit(take, " first")
        editor.start = 6
        editor.end = 12
        editor.commit(take, " second")
        assertNull(editor.select(take))
    }

    @Test fun selectionRefusesInvalidOrUnavailableOffsets() {
        val take = DictationTakeText()
        take.committed("hello", null)
        assertNull(take.selection(5) { "hello" })
        take.clear()
        take.committed("hello", 4)
        assertNull(take.selection(9) { null })
        assertNull(take.selection(9) { "ello" })
        assertNull(take.selection(null) { error("unexpected read") })
        take.clear()
        take.committed("hello", Int.MAX_VALUE - 2)
        assertNull(take.selection(Int.MAX_VALUE) { error("unexpected read") })
    }

    private class Editor(var text: String, var start: Int, var end: Int) {
        fun commit(take: DictationTakeText, value: String) {
            val beforeStart = start
            val beforeEnd = end
            replaceSelection(value)
            take.committed(value, beforeStart, beforeEnd)
        }

        fun replaceSelection(value: String) {
            val low = minOf(start, end)
            text = text.replaceRange(low, maxOf(start, end), value)
            start = low + value.length
            end = start
        }

        fun select(take: DictationTakeText): DictationTakeText.Selection? {
            val cursor = start.takeIf { it == end }
            val range = take.selection(cursor) { count ->
                cursor?.let { text.substring((it - count).coerceAtLeast(0), it) }
            } ?: return null
            start = range.start
            end = range.end
            return range
        }

        fun selectedText() = text.substring(minOf(start, end), maxOf(start, end))
    }
}
