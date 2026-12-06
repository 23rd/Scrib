package org.scrib.transcriber

import android.view.HapticFeedbackConstants
import androidx.compose.foundation.layout.RowScope
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView

@Composable
internal fun tapFeedback(): () -> Unit {
    val view = LocalView.current
    return { view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY) }
}

@Composable
internal fun withTapFeedback(action: () -> Unit): () -> Unit {
    val tap = tapFeedback()
    return { tap(); action() }
}

@Composable
internal fun TactileButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit,
) = Button(onClick = withTapFeedback(onClick), modifier = modifier, enabled = enabled, content = content)

@Composable
internal fun TactileTextButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit,
) = TextButton(onClick = withTapFeedback(onClick), modifier = modifier, enabled = enabled, content = content)

@Composable
internal fun TactileOutlinedButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable RowScope.() -> Unit,
) = OutlinedButton(onClick = withTapFeedback(onClick), modifier = modifier, enabled = enabled, content = content)

@Composable
internal fun TactileIconButton(
    onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true, content: @Composable () -> Unit,
) = IconButton(onClick = withTapFeedback(onClick), modifier = modifier, enabled = enabled, content = content)

@Composable
internal fun TactileSwitch(
    checked: Boolean, onCheckedChange: ((Boolean) -> Unit)?, modifier: Modifier = Modifier, enabled: Boolean = true,
) {
    val tap = tapFeedback()
    Switch(checked = checked, modifier = modifier, enabled = enabled, onCheckedChange = onCheckedChange?.let { change ->
        { value -> tap(); change(value) }
    })
}
