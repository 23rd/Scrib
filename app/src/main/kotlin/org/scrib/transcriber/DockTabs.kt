package org.scrib.transcriber

internal object DockTabs {
    val required = setOf(ScribTab.Home, ScribTab.Settings)

    fun fromStorage(values: Set<String>?): Set<ScribTab> =
        if (values == null) ScribTab.entries.toSet()
        else ScribTab.entries.filter { it.name in values }.toSet() + required

    fun setVisible(tabs: Set<ScribTab>, tab: ScribTab, visible: Boolean): Set<ScribTab> =
        (if (visible) tabs + tab else tabs - tab) + required
}
