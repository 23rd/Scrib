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
}
