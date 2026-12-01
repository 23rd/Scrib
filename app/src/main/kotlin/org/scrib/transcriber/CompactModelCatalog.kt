package org.scrib.transcriber

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

internal enum class ModelCatalogFilter(val labelRes: Int) {
    All(R.string.catalog_all),
    Installed(R.string.catalog_installed),
    Recommended(R.string.catalog_recommended);

    fun matches(row: ModelRow): Boolean = when (this) {
        All -> true
        Installed -> row.state == RowState.Installed || row.state == RowState.Active
        Recommended -> row.recommended
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ModelCatalogFilters(selected: ModelCatalogFilter, onSelect: (ModelCatalogFilter) -> Unit) {
    FlowRow(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        ModelCatalogFilter.entries.forEach { filter ->
            FilterChip(
                selected = filter == selected,
                onClick = { onSelect(filter) },
                label = { Text(stringResource(filter.labelRes)) },
                modifier = Modifier.testTag("scrib/catalog/filter/${filter.name.lowercase()}")
            )
        }
    }
}

@Composable
internal fun CompactModelRow(row: ModelRow, actions: Actions, onRequestDelete: (String) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val active = row.state == RowState.Active
    val downloading = row.state == RowState.Downloading
    val metadata = listOfNotNull(
        row.badge.takeIf { it.isNotBlank() },
        if (row.custom) stringResource(R.string.badge_custom)
        else stringResource(R.string.size_mb, row.sizeMb),
        if (downloading && row.progress >= 0) stringResource(R.string.downloading_pct, row.progress) else null
    ).distinct().joinToString(" · ")
    val ink = if (active) cs.onPrimaryContainer else cs.onSurface
    val secondary = if (active) cs.onPrimaryContainer.copy(alpha = .8f) else cs.onSurfaceVariant
    val label = when (row.state) {
        RowState.NotDownloaded -> R.string.action_download
        RowState.Failed -> R.string.action_retry
        RowState.Downloading -> R.string.action_cancel
        RowState.Installed -> R.string.action_use
        RowState.Active -> R.string.active_pill
    }
    val icon = when (row.state) {
        RowState.NotDownloaded, RowState.Failed -> R.drawable.ic_catalog_download
        RowState.Downloading -> R.drawable.ic_close
        RowState.Installed -> R.drawable.ic_catalog_use
        RowState.Active -> R.drawable.ic_check
    }

    Column(Modifier.fillMaxWidth().testTag("scrib/catalog/model/${row.id}")) {
        Surface(
            color = if (active) cs.primaryContainer else cs.surface,
            shape = RoundedCornerShape(if (active) 12.dp else 0.dp)
        ) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(start = 12.dp, end = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    Text(
                        row.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = ink,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(metadata, style = MaterialTheme.typography.bodySmall, color = secondary)
                    if (row.state == RowState.Failed) {
                        Text(
                            stringResource(R.string.row_download_failed),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.error
                        )
                    }
                    if (downloading) {
                        val progress = Modifier.fillMaxWidth().padding(top = 4.dp).height(3.dp)
                        if (row.progress < 0) LinearProgressIndicator(modifier = progress)
                        else LinearProgressIndicator(
                            progress = { row.progress.coerceIn(0, 100) / 100f },
                            modifier = progress,
                            drawStopIndicator = {}
                        )
                    }
                }
                if (active) {
                    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                        Icon(painterResource(icon), stringResource(label), tint = cs.primary)
                    }
                } else {
                    IconButton(onClick = {
                        when (row.state) {
                            RowState.NotDownloaded, RowState.Failed -> actions.onDownload(row.id)
                            RowState.Downloading -> actions.onCancel(row.id)
                            RowState.Installed -> actions.onUse(row.id)
                            RowState.Active -> Unit
                        }
                    }) {
                        Icon(
                            painterResource(icon), stringResource(label),
                            tint = if (row.state == RowState.Failed) cs.error else cs.primary
                        )
                    }
                }
                if (row.state == RowState.Installed || active) {
                    ModelRowMenu(row, { actions.onTogglePinned(row.id) }, { onRequestDelete(row.id) })
                }
            }
        }
        if (!active) HorizontalDivider(Modifier.padding(horizontal = 10.dp), color = cs.outlineVariant)
    }
}

@Composable
private fun ModelRowMenu(row: ModelRow, onPin: () -> Unit, onDelete: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val pinLabel = if (row.pinned) R.string.quick_access_remove else R.string.quick_access_add
    Box {
        IconButton(onClick = { expanded = true }) {
            Icon(
                painterResource(R.drawable.ic_catalog_more),
                stringResource(R.string.catalog_model_actions, row.name)
            )
        }
        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(pinLabel)) },
                leadingIcon = {
                    Icon(painterResource(if (row.pinned) R.drawable.ic_star_filled else R.drawable.ic_star_outline), null)
                },
                onClick = { expanded = false; onPin() }
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.action_delete), color = MaterialTheme.colorScheme.error) },
                onClick = { expanded = false; onDelete() }
            )
        }
    }
}
