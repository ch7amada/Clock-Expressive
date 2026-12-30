package org.fossify.clock.ui.dialogs

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import org.fossify.clock.ui.components.ConnectedRadioRow
import org.fossify.clock.ui.components.ConnectedRowGap
import org.fossify.commons.R as CommonsR

internal data class SettingsChoice(val value: Int, @StringRes val label: Int)

@Composable
internal fun SettingsChoiceDialog(
    title: String,
    options: List<SettingsChoice>,
    selectedValue: Int,
    onDismiss: () -> Unit,
    onSelect: (Int) -> Unit,
    trailingContent: (@Composable (Int) -> Unit)? = null,
) {
    Dialog(onDismissRequest = onDismiss) {
        DialogSurface(paneTitleText = title) {
            Column(
                modifier = Modifier.padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                DialogTitle(title = title)
                Column(
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .verticalScroll(rememberScrollState())
                        .selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(ConnectedRowGap),
                ) {
                    options.forEachIndexed { index, option ->
                        ConnectedRadioRow(
                            label = stringResource(option.label),
                            selected = option.value == selectedValue,
                            first = index == 0,
                            last = index == options.lastIndex,
                            onClick = {
                                onDismiss()
                                onSelect(option.value)
                            },
                            trailingContent = trailingContent?.let { content -> { content(option.value) } },
                        )
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(
                        onClick = onDismiss,
                        shapes = ButtonDefaults.shapes(),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(CommonsR.string.cancel))
                    }
                }
            }
        }
    }
}
