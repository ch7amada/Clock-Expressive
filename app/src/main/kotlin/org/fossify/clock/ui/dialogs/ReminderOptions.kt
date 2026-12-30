package org.fossify.clock.ui.dialogs

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.fossify.clock.R
import org.fossify.clock.ui.components.ClockSwitch
import org.fossify.clock.ui.theme.connectedRowShape
import org.fossify.commons.R as CommonsR

@Composable
internal fun ReminderOptions(
    soundTitle: String,
    vibrate: Boolean,
    onSoundClick: () -> Unit,
    onVibrateChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val focus = LocalFocusManager.current
    val colors = MaterialTheme.colorScheme
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(DialogRowGap)) {
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = connectedRowShape(
                first = true,
                last = false,
                outerCorner = DialogRowOuterCorner,
                innerCorner = DialogRowInnerCorner,
            ),
            color = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = enabled, role = Role.Button) {
                        focus.clearFocus()
                        onSoundClick()
                    }
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(CommonsR.drawable.ic_bell_vector),
                    contentDescription = null,
                    tint = colors.primary,
                )
                Text(
                    text = soundTitle,
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                Icon(
                    painter = painterResource(CommonsR.drawable.ic_chevron_right_vector),
                    contentDescription = null,
                    modifier = Modifier
                        .size(20.dp)
                        .graphicsLayer { if (isRtl) scaleX = -1f },
                    tint = colors.onSurfaceVariant,
                )
            }
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = connectedRowShape(
                first = false,
                last = true,
                outerCorner = DialogRowOuterCorner,
                innerCorner = DialogRowInnerCorner,
            ),
            color = colors.surfaceContainerLow,
            contentColor = colors.onSurface,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(
                        value = vibrate,
                        enabled = enabled,
                        role = Role.Switch,
                        onValueChange = onVibrateChange,
                    )
                    .heightIn(min = 56.dp)
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    painter = painterResource(CommonsR.drawable.ic_vibrate_vector),
                    contentDescription = null,
                    tint = colors.primary,
                )
                Text(
                    text = stringResource(R.string.vibrate),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.bodyLarge,
                )
                ClockSwitch(checked = vibrate, onCheckedChange = null, enabled = enabled)
            }
        }
    }
}
