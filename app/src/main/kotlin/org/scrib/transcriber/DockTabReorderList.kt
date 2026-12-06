package org.scrib.transcriber

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChangeIgnoreConsumed
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import kotlinx.coroutines.launch

@Composable
internal fun DockTabReorderList(tabs: DockTabs, onChange: (DockTabs) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val density = LocalDensity.current
    val rowHeight = with(density) { maxOf(52.dp, 20.sp.toDp() + 20.dp) }
    val rowPx = with(density) { rowHeight.toPx() }
    val edgePx = with(density) { 42.dp.toPx() }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val tap = tapFeedback()
    val latestTabs by rememberUpdatedState(tabs)
    val change by rememberUpdatedState(onChange)
    var viewportPx by remember { mutableIntStateOf(0) }
    var drag by remember { mutableStateOf<DockTabDrag?>(null) }
    var settling by remember { mutableStateOf(false) }

    LaunchedEffect(drag?.tab, settling) {
        if (settling) return@LaunchedEffect
        while (true) {
            val active = drag ?: break
            withFrameNanos { }
            val center = (active.from + 0.5f) * rowPx + active.offset - scroll.value
            val pressure = when {
                center < edgePx && scroll.canScrollBackward -> (center - edgePx) / edgePx
                center > viewportPx - edgePx && scroll.canScrollForward ->
                    (center - viewportPx + edgePx) / edgePx
                else -> 0f
            }
            if (pressure != 0f && viewportPx > 2 * edgePx) {
                val moved = scroll.scrollBy(rowPx * 0.11f * pressure.coerceIn(-1f, 1f))
                if (drag?.tab == active.tab && !settling) {
                    drag = drag?.shifted(moved, rowPx, latestTabs.order.lastIndex)
                }
            }
        }
    }

    Text(
        stringResource(R.string.dock_tab_drag_hint),
        color = cs.onSurfaceVariant,
        style = MaterialTheme.typography.bodySmall,
        modifier = Modifier.padding(bottom = 8.dp)
    )
    Column(
        Modifier.fillMaxWidth().onSizeChanged { viewportPx = it.height }.verticalScroll(scroll)
    ) {
        tabs.order.forEachIndexed { index, tab ->
            // Reset offsets when the underlying list takes on the settled order.
            key(tab, tabs.order) {
                val active = drag
                val picked = active?.tab == tab
                val shift by animateFloatAsState(
                    targetValue = if (picked) 0f else (active?.neighborShift(index, rowPx) ?: 0f),
                    animationSpec = tween(160),
                    label = "tab placement"
                )
                val name = stringResource(tab.labelRes)
                val handle = stringResource(R.string.dock_tab_reorder, name)
                val moveUp = stringResource(R.string.dock_tab_move_up, name)
                val moveDown = stringResource(R.string.dock_tab_move_down, name)
                val canHide = tab !in DockTabs.required
                val checked = tab in tabs.visible
                Surface(
                    color = if (picked) cs.primaryContainer else cs.surfaceContainer,
                    shape = RoundedCornerShape(14.dp),
                    shadowElevation = if (picked) 5.dp else 0.dp,
                    modifier = Modifier.fillMaxWidth().height(rowHeight)
                        .zIndex(if (picked) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (picked) active?.offset ?: 0f else shift
                            scaleX = if (picked) 0.985f else 1f
                        }
                        .padding(vertical = 2.dp)
                ) {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        val gripColor = if (picked) cs.onPrimaryContainer else cs.onSurfaceVariant
                        Box(
                            Modifier.size(48.dp).testTag("scrib/dock/handle/${tab.name}")
                                .semantics {
                                    contentDescription = handle
                                    customActions = buildList {
                                        if (index > 0) add(CustomAccessibilityAction(moveUp) {
                                            change(latestTabs.move(tab, -1)); true
                                        })
                                        if (index < tabs.order.lastIndex) add(CustomAccessibilityAction(moveDown) {
                                            change(latestTabs.move(tab, 1)); true
                                        })
                                    }
                                }
                                .pointerInput(tab, rowPx) {
                                    awaitEachGesture {
                                        val down = awaitFirstDown(pass = PointerEventPass.Initial)
                                        if (drag != null || settling) return@awaitEachGesture
                                        val from = latestTabs.order.indexOf(tab)
                                        if (from < 0) return@awaitEachGesture
                                        down.consume()
                                        drag = DockTabDrag(tab, from)
                                        try {
                                            while (true) {
                                                val event = awaitPointerEvent(PointerEventPass.Initial)
                                                val pointer = event.changes.firstOrNull { it.id == down.id } ?: break
                                                val dy = pointer.positionChangeIgnoreConsumed().y
                                                pointer.consume()
                                                drag = drag?.shifted(dy, rowPx, latestTabs.order.lastIndex)
                                                if (!pointer.pressed) {
                                                    val released = drag ?: break
                                                    settling = true
                                                    scope.launch {
                                                        try {
                                                            Animatable(released.offset).animateTo(
                                                                targetValue = (released.target - released.from) * rowPx,
                                                                animationSpec = tween(135)
                                                            ) { drag = released.copy(offset = value) }
                                                            if (released.target != released.from) {
                                                                change(latestTabs.moveTo(tab, released.target))
                                                            }
                                                        } finally {
                                                            drag = null
                                                            settling = false
                                                        }
                                                    }
                                                    break
                                                }
                                            }
                                        } finally {
                                            if (!settling) drag = null
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Canvas(Modifier.size(18.dp)) {
                                val radius = 1.55.dp.toPx()
                                for (x in listOf(0.33f, 0.67f)) {
                                    for (y in listOf(0.18f, 0.50f, 0.82f)) {
                                        drawCircle(gripColor, radius, Offset(size.width * x, size.height * y))
                                    }
                                }
                            }
                        }
                        Row(
                            Modifier.weight(1f).height(rowHeight).padding(end = 10.dp)
                                .toggleable(
                                    value = checked,
                                    enabled = canHide && active == null,
                                    role = Role.Switch
                                ) {
                                    tap()
                                    change(latestTabs.setVisible(tab, it))
                                },
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                name, modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1, overflow = TextOverflow.Ellipsis
                            )
                            TactileSwitch(checked = checked, enabled = canHide, onCheckedChange = null)
                        }
                    }
                }
            }
        }
    }
}
