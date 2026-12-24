package org.scrib.transcriber

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun TranscriptReviewDialog(
    source: TranscriptReviewSource,
    onClose: () -> Unit,
    onSaveCopy: suspend (TranscriptReviewSource, String) -> Boolean
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var draft by remember(source) { mutableStateOf(source.text) }
    var original by remember(source) { mutableStateOf(false) }
    var busy by remember(source) { mutableStateOf(false) }
    var lastPreview by remember(source) { mutableStateOf<String?>(null) }
    var noReplacements by remember(source) { mutableStateOf(false) }
    var saveFailed by remember(source) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!busy && draft == source.text) onClose() },
        title = { Text(stringResource(R.string.transcript_review)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    stringResource(R.string.transcript_review_hint),
                    style = MaterialTheme.typography.bodySmall
                )
                TactileTextButton(onClick = { original = !original }, enabled = !busy) {
                    Text(stringResource(
                        if (original) R.string.transcript_review_show_draft
                        else R.string.transcript_review_show_original
                    ))
                }
                OutlinedTextField(
                    value = if (original) source.text else draft,
                    onValueChange = {
                        if (!original && !busy) {
                            draft = it
                            lastPreview = null
                            noReplacements = false
                            saveFailed = false
                        }
                    },
                    label = { Text(stringResource(
                        if (original) R.string.transcript_review_original
                        else R.string.transcript_review_draft
                    )) },
                    readOnly = original || busy,
                    minLines = 3,
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
                    modifier = Modifier.fillMaxWidth().heightIn(max = 240.dp)
                        .testTag("scrib/transcript-review/text")
                )
                TactileTextButton(
                    onClick = {
                        val input = draft
                        busy = true
                        scope.launch {
                            try {
                                val preview = withContext(Dispatchers.Default) {
                                    // Explicit request: use active groups without changing the
                                    // automatic replacement preference or the original.
                                    Dictionary.applyRules(input, Dictionary.getRules(context))
                                }
                                draft = preview
                                lastPreview = preview
                                noReplacements = preview == input
                                saveFailed = false
                                original = false
                            } finally {
                                busy = false
                            }
                        }
                    },
                    enabled = !busy && !original && draft.isNotBlank() && draft != lastPreview
                ) { Text(stringResource(R.string.transcript_review_preview_rules)) }
                if (noReplacements) {
                    Text(
                        stringResource(R.string.transcript_review_no_replacements),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                TactileTextButton(
                    onClick = {
                        draft = source.text
                        lastPreview = null
                        original = false
                        noReplacements = false
                        saveFailed = false
                    },
                    enabled = !busy && draft != source.text
                ) { Text(stringResource(R.string.transcript_review_reset)) }
                if (saveFailed) {
                    Text(
                        stringResource(R.string.transcript_save_failed),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        },
        confirmButton = {
            TactileTextButton(
                onClick = {
                    val reviewed = draft
                    busy = true
                    scope.launch {
                        try {
                            if (onSaveCopy(source, reviewed)) onClose() else saveFailed = true
                        } finally {
                            busy = false
                        }
                    }
                },
                enabled = !busy && !original && source.hasEdits(draft)
            ) { Text(stringResource(R.string.transcript_review_save_copy)) }
        },
        dismissButton = {
            TactileTextButton(onClick = onClose, enabled = !busy) {
                Text(stringResource(R.string.action_cancel))
            }
        }
    )
}
