package org.scrib.transcriber

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

class DictionaryActivity : ComponentActivity() {
    @OptIn(ExperimentalComposeUiApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ScribTheme {
                var enabled by rememberSaveable { mutableStateOf(Dictionary.isEnabled(this)) }
                var formatNumbers by rememberSaveable { mutableStateOf(Dictionary.numberNormalizationEnabled(this)) }
                var text by rememberSaveable { mutableStateOf(Dictionary.getRules(this)) }
                var showAll by rememberSaveable { mutableStateOf(false) }
                var expanded by rememberSaveable { mutableStateOf(-1) }
                var addGroup by rememberSaveable { mutableStateOf(false) }
                var revealGroup by remember { mutableStateOf(-1) }
                val groups = remember(text) { DictionaryGroup.parse(text) }
                val listState = rememberLazyListState()
                val focus = LocalFocusManager.current
                val keyboard = LocalSoftwareKeyboardController.current
                fun closeEditor() {
                    focus.clearFocus()
                    keyboard?.hide()
                }
                fun updateGroup(index: Int, group: DictionaryGroup) {
                    text = DictionaryGroup.format(groups.toMutableList().apply { set(index, group) })
                }
                val shown = groups.indices.filter {
                    groups.size == 1 || groups[it].header != null ||
                        groups[it].ruleCount > 0 || it == expanded
                }
                LaunchedEffect(revealGroup, shown.size) {
                    val position = shown.indexOf(revealGroup)
                    if (position >= 0) {
                        listState.scrollToItem(position)
                        revealGroup = -1
                    }
                }
                val importLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri != null) {
                        try {
                            text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                                ?: throw RuntimeException("empty file")
                            expanded = -1
                        } catch (e: Exception) {
                            toast(getString(R.string.dict_import_failed))
                        }
                    }
                }
                val exportLauncher = rememberLauncherForActivityResult(
                    ActivityResultContracts.CreateDocument("text/plain")
                ) { uri ->
                    if (uri != null) {
                        try {
                            contentResolver.openOutputStream(uri)?.bufferedWriter()?.use { it.write(text) }
                                ?: throw RuntimeException("cannot write")
                        } catch (e: Exception) {
                            toast(getString(R.string.dict_import_failed))
                        }
                    }
                }
                Surface(
                    Modifier.fillMaxSize().semantics { testTagsAsResourceId = true },
                    color = MaterialTheme.colorScheme.background,
                ) {
                    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding().padding(20.dp)) {
                        val dictionaryLabel = stringResource(R.string.dict_dialog_title)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                dictionaryLabel,
                                fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                                color = MaterialTheme.colorScheme.onBackground,
                                modifier = Modifier.weight(1f)
                            )
                            TactileSwitch(
                                checked = enabled,
                                onCheckedChange = { enabled = it },
                                modifier = Modifier.testTag("scrib/dictionary/enabled")
                                    .semantics { contentDescription = dictionaryLabel }
                            )
                        }
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.dict_dialog_body),
                            fontSize = 13.sp, lineHeight = 18.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(Modifier.height(8.dp))
                        val numbersLabel = stringResource(R.string.dict_numbers_title)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(numbersLabel, fontWeight = FontWeight.SemiBold)
                                Text(
                                    stringResource(R.string.dict_numbers_body),
                                    fontSize = 13.sp, lineHeight = 18.sp,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TactileSwitch(
                                checked = formatNumbers,
                                onCheckedChange = { formatNumbers = it },
                                modifier = Modifier.testTag("scrib/dictionary/numbers")
                                    .semantics { contentDescription = numbersLabel }
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TactileTextButton(
                                onClick = {
                                    closeEditor()
                                    showAll = !showAll
                                },
                                modifier = Modifier.testTag("scrib/dictionary/mode"),
                            ) {
                                Text(stringResource(if (showAll) R.string.dict_groups else R.string.dict_all_rules))
                            }
                            if (!showAll) {
                                Spacer(Modifier.weight(1f))
                                TactileTextButton(
                                    onClick = {
                                        closeEditor()
                                        addGroup = true
                                    },
                                    modifier = Modifier.testTag("scrib/dictionary/add"),
                                ) {
                                    Text(stringResource(R.string.dict_add_group))
                                }
                            }
                        }
                        if (showAll) {
                            OutlinedTextField(
                                value = text,
                                onValueChange = { text = it; expanded = -1 },
                                label = { Text(stringResource(R.string.dict_all_rules)) },
                                modifier = Modifier.fillMaxWidth().weight(1f)
                                    .testTag("scrib/dictionary/raw")
                            )
                        } else {
                            LazyColumn(
                                state = listState,
                                modifier = Modifier.fillMaxWidth().weight(1f),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                items(shown, key = { it }) { index ->
                                    val group = groups[index]
                                    DictionaryGroupCard(
                                        group = group,
                                        index = index,
                                        expanded = expanded == index,
                                        onExpand = {
                                            closeEditor()
                                            expanded = if (expanded == index) -1 else index
                                        },
                                        onToggle = { updateGroup(index, group.copy(enabled = it)) },
                                        onEdit = { updateGroup(index, group.copy(lines = it.lines())) },
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            TactileTextButton(onClick = { importLauncher.launch(arrayOf("text/plain")) }) {
                                Text(stringResource(R.string.dict_import))
                            }
                            Spacer(Modifier.width(4.dp))
                            TactileTextButton(onClick = { exportLauncher.launch(DICT_FILE_NAME) }) {
                                Text(stringResource(R.string.dict_export))
                            }
                            Spacer(Modifier.weight(1f))
                            TactileButton(
                                onClick = {
                                    Dictionary.save(this@DictionaryActivity, enabled, text)
                                    Dictionary.setNumberNormalizationEnabled(this@DictionaryActivity, formatNumbers)
                                    toast(getString(R.string.dict_saved))
                                },
                                modifier = Modifier.testTag("scrib/dictionary/save"),
                            ) {
                                Text(stringResource(R.string.action_save))
                            }
                        }
                    }
                }
                if (addGroup) {
                    NewDictionaryGroupDialog(
                        onDismiss = { addGroup = false },
                        onAdd = { title ->
                            text = DictionaryGroup.format(groups + DictionaryGroup.named(title))
                            expanded = groups.size
                            revealGroup = expanded
                            addGroup = false
                        },
                    )
                }
            }
        }
    }

    private fun toast(message: String) =
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show()

    private companion object {
        const val DICT_FILE_NAME = "scrib-dictionary.txt"
    }
}

@Composable
private fun DictionaryGroupCard(
    group: DictionaryGroup,
    index: Int,
    expanded: Boolean,
    onExpand: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onEdit: (String) -> Unit,
) {
    val title = group.title ?: stringResource(R.string.dict_ungrouped)
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (expanded) MaterialTheme.colorScheme.surfaceContainerHigh
            else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            Row(
                modifier = Modifier.padding(end = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier.weight(1f).heightIn(min = 60.dp)
                        .testTag("scrib/dictionary/group/$index")
                        .clickable(role = Role.Button, onClick = onExpand)
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Filled.KeyboardArrowUp
                            else Icons.Filled.KeyboardArrowDown,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text(
                        text = title,
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    ) {
                        Text(
                            text = group.ruleCount.toString(),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                TactileSwitch(
                    checked = group.enabled,
                    onCheckedChange = onToggle,
                    modifier = Modifier.testTag("scrib/dictionary/switch/$index")
                        .semantics { contentDescription = title },
                )
            }
            if (expanded) {
                OutlinedTextField(
                    value = group.lines.joinToString("\n"),
                    onValueChange = onEdit,
                    minLines = 3,
                    maxLines = 8,
                    modifier = Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 14.dp)
                        .testTag("scrib/dictionary/rules/$index"),
                )
            }
        }
    }
}

@Composable
private fun NewDictionaryGroupDialog(onDismiss: () -> Unit, onAdd: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dict_add_group)) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { if (it.length <= 80 && it.none { c -> c == '\n' || c == '\r' }) name = it },
                label = { Text(stringResource(R.string.dict_group_name)) },
                singleLine = true,
            )
        },
        confirmButton = {
            TactileTextButton(onClick = { onAdd(name) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.ime_custom_keys_add))
            }
        },
        dismissButton = {
            TactileTextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) }
        },
    )
}
