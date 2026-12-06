package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardHeightTest {
    @Test fun unknownPreferencesPreserveStandardHeight() {
        assertEquals(KeyboardHeight.STANDARD, KeyboardHeight.fromStorage(null))
        assertEquals(KeyboardHeight.STANDARD, KeyboardHeight.fromStorage("old"))
        KeyboardHeight.entries.forEach { assertEquals(it, KeyboardHeight.fromStorage(it.storageValue)) }
    }

    @Test fun tallModePreservesSpaceOnShortScreens() {
        assertEquals(KeyboardHeight.STANDARD, KeyboardHeight.TALL.forScreen(400))
        assertEquals(KeyboardHeight.TALL, KeyboardHeight.TALL.forScreen(800))
        assertEquals(KeyboardHeight.COMPACT, KeyboardHeight.COMPACT.forScreen(400))
    }

    @Test fun layoutsHaveDistinctHeightsWithoutChangingKeySizes() {
        val spacing = KeyboardHeight.entries.map { it.topPaddingDp + it.bottomPaddingDp + it.meterDp + 2 * it.rowGapDp }
        assertTrue(spacing.zipWithNext().all { (lower, higher) -> lower < higher })
    }
}
