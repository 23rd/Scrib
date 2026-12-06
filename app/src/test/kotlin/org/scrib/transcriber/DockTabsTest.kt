package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Test

class DockTabsTest {
    @Test fun defaultShowsAllTabs() {
        assertEquals(ScribTab.entries.toList(), DockTabs.fromStorage(null).displayed)
    }

    @Test fun hiddenAndUnknownTabsCannotBlockNavigation() {
        val input = DockTabs.fromStorage(setOf("unknown"))
        assertEquals(DockTabs.required, input.visible)
        assertEquals(DockTabs.required, input.setVisible(ScribTab.Settings, false).visible)
    }

    @Test fun optionalTabCanBeRestoredInItsCustomPosition() {
        val input = DockTabs.fromStorage(setOf("Home", "File"), "Record,File,Home,Settings")
        val shown = input.setVisible(ScribTab.Record, true)
        assertEquals(listOf(ScribTab.Record, ScribTab.File, ScribTab.Home, ScribTab.Settings), shown.displayed)
        assertEquals(input.order, shown.order)
    }

    @Test fun persistedOrderKeepsKnownTabsOnceAndAddsMissingOnes() {
        val input = DockTabs.fromStorage(null, "Settings,unknown,Record,Settings,Home")
        assertEquals(
            listOf(ScribTab.Settings, ScribTab.Record, ScribTab.Home, ScribTab.File, ScribTab.Keyboard),
            input.order
        )
        assertEquals(input, DockTabs.fromStorage(input.visible.map { it.name }.toSet(), input.storeOrder()))
    }

    @Test fun arrowsMoveOnePlaceWithoutChangingVisibility() {
        val input = DockTabs.fromStorage(setOf("Record"))
        val moved = input.move(ScribTab.Settings, -1).move(ScribTab.Home, 1)
        assertEquals(
            listOf(ScribTab.Record, ScribTab.Home, ScribTab.File, ScribTab.Settings, ScribTab.Keyboard),
            moved.order
        )
        assertEquals(input.visible, moved.visible)
        assertEquals(listOf(ScribTab.Record, ScribTab.Home, ScribTab.Settings), moved.displayed)
        assertEquals(moved, moved.move(ScribTab.Record, -1))
        assertEquals(moved, moved.move(ScribTab.Keyboard, 1))
    }
}
