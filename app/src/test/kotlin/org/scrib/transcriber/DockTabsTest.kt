package org.scrib.transcriber

import org.junit.Assert.assertEquals
import org.junit.Test

class DockTabsTest {
    @Test fun defaultShowsAllTabs() =
        assertEquals(ScribTab.entries.toSet(), DockTabs.fromStorage(null))

    @Test fun hiddenAndUnknownTabsCannotBlockNavigation() {
        assertEquals(DockTabs.required, DockTabs.fromStorage(setOf("unknown")))
        assertEquals(DockTabs.required, DockTabs.setVisible(DockTabs.required, ScribTab.Settings, false))
    }

    @Test fun optionalTabCanBeRestored() =
        assertEquals(DockTabs.required + ScribTab.Record, DockTabs.setVisible(DockTabs.required, ScribTab.Record, true))
}
