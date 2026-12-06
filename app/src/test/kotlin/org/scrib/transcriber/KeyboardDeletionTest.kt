package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardDeletionTest {
    @Test fun removesPreviousWordAndTrailingWhitespace() {
        assertEquals(7, KeyboardDeletion.previousUnitLength("one hello  "))
        assertEquals(3, KeyboardDeletion.previousUnitLength("  мир"))
        assertEquals(2, KeyboardDeletion.previousUnitLength("  "))
        assertEquals(0, KeyboardDeletion.previousUnitLength(null))
    }

    @Test fun punctuationAndSurrogatePairStayWhole() {
        assertEquals(1, KeyboardDeletion.previousUnitLength("hello!"))
        assertEquals(2, KeyboardDeletion.previousUnitLength("hello 🙂"))
    }

    @Test fun truncatedContextFallsBackToOneKeypress() {
        assertEquals(0, KeyboardDeletion.previousUnitLength("a".repeat(KeyboardDeletion.CONTEXT_LIMIT)))
    }

    @Test fun repeatAcceleratesAndHasMinimumDelay() {
        assertTrue(KeyboardDeletion.repeatDelayMs(1) > KeyboardDeletion.repeatDelayMs(8))
        assertEquals(35L, KeyboardDeletion.repeatDelayMs(Int.MAX_VALUE))
    }
}
