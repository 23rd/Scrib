package org.scrib.transcriber

import kotlin.math.roundToInt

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
        return moveTo(tab, order.indexOf(tab) + offset)
    }

    fun moveTo(tab: ScribTab, index: Int): DockTabs {
        val from = order.indexOf(tab)
        if (from !in order.indices || index !in order.indices || from == index) return this
        return copy(order = order.toMutableList().apply { add(index, removeAt(from)) })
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

internal data class DockTabDrag(
    val tab: ScribTab,
    val from: Int,
    val offset: Float = 0f,
    val target: Int = from,
) {
    fun shifted(delta: Float, rowPx: Float, lastIndex: Int): DockTabDrag {
        val next = (offset + delta).coerceIn(-from * rowPx, (lastIndex - from) * rowPx)
        val index = (from + next / rowPx).roundToInt().coerceIn(0, lastIndex)
        return copy(offset = next, target = index)
    }

    fun neighborShift(index: Int, rowPx: Float): Float = when {
        target > from && index in (from + 1)..target -> -rowPx
        target < from && index in target until from -> rowPx
        else -> 0f
    }
}
