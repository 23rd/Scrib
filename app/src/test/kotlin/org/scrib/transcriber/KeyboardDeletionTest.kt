package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardDeletionTest {
    @Test fun repeatAcceleratesAndHasMinimumDelay() {
        assertTrue(KeyboardDeletion.repeatDelayMs(1) > KeyboardDeletion.repeatDelayMs(8))
        assertEquals(35L, KeyboardDeletion.repeatDelayMs(Int.MAX_VALUE))
    }
}
