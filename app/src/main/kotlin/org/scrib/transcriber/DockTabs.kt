package org.scrib.transcriber

@ConsistentCopyVisibility
internal data class DockTabs private constructor(
    val order: List<ScribTab>,
    val visible: Set<ScribTab>,
) {
    val displayed: List<ScribTab> get() = order.filter { it in visible }

    fun setVisible(tab: ScribTab, show: Boolean): DockTabs =
        copy(visible = (if (show) visible + tab else visible - tab) + required)

    fun move(tab: ScribTab, offset: Int): DockTabs {
        if (offset != -1 && offset != 1) return this
        val from = order.indexOf(tab)
        val to = from + offset
        if (from !in order.indices || to !in order.indices) return this
        return copy(order = order.toMutableList().apply { add(to, removeAt(from)) })
    }

    fun storeOrder(): String = order.joinToString(",") { it.name }

    companion object {
        val required = setOf(ScribTab.Home, ScribTab.Settings)

        fun fromStorage(values: Set<String>?, storedOrder: String? = null): DockTabs {
            val defaults = ScribTab.entries
            val names = defaults.associateBy { it.name }
            val order = storedOrder.orEmpty().split(',').mapNotNull(names::get).distinct()
            val visible = if (values == null) defaults.toSet() else values.mapNotNull(names::get).toSet() + required
            return DockTabs(order + defaults.filterNot { it in order }, visible)
        }
    }
}
