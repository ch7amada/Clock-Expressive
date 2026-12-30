package org.fossify.clock.ui.components

import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.text.NumberFormat
import org.fossify.commons.R as CommonsR

@Composable
internal fun SelectionBar(selection: ListSelection, horizontalPadding: Dp = 0.dp) {
    val locale = LocalConfiguration.current.locales[0]
    val count = remember(selection.count, locale) { NumberFormat.getIntegerInstance(locale).format(selection.count) }
    val description = "${stringResource(CommonsR.string.items_selected)}: $count"
    PlainTopBar(
        title = {
            Text(
                text = count,
                modifier = Modifier.semantics {
                    contentDescription = description
                    liveRegion = LiveRegionMode.Polite
                },
            )
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        horizontalPadding = horizontalPadding,
        navigationIcon = {
            IconButton(onClick = selection.onClear) {
                Icon(
                    painter = painterResource(CommonsR.drawable.ic_cross_vector),
                    contentDescription = stringResource(CommonsR.string.close),
                )
            }
        },
        actions = {
            IconButton(onClick = selection.onDelete) {
                Icon(
                    painter = painterResource(CommonsR.drawable.ic_delete_vector),
                    contentDescription = stringResource(CommonsR.string.delete),
                )
            }
        },
    )
}
