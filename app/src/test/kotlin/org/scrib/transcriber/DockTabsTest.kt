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

    @Test fun dragShiftsNeighborsOnlyAfterCrossingHalfARow() {
        val start = DockTabDrag(ScribTab.Keyboard, 3)
        assertEquals(3, start.shifted(-24f, 50f, 4).target)
        val up = start.shifted(-90f, 50f, 4)
        assertEquals(1, up.target)
        assertEquals(50f, up.neighborShift(1, 50f))
        assertEquals(50f, up.neighborShift(2, 50f))
        assertEquals(0f, up.neighborShift(0, 50f))
    }

    @Test fun dragCanCrossSeveralRowsAndClampsAtTheEnds() {
        val tabs = DockTabs.fromStorage(null)
        val down = DockTabDrag(ScribTab.Home, 0).shifted(400f, 50f, 4)
        assertEquals(200f, down.offset)
        assertEquals(4, down.target)
        assertEquals(-50f, down.neighborShift(4, 50f))
        assertEquals(ScribTab.Home, tabs.moveTo(down.tab, down.target).displayed.last())
    }
}
