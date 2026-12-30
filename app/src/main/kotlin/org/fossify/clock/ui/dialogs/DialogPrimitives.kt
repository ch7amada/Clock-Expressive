package org.fossify.clock.ui.dialogs

import android.animation.ValueAnimator
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import org.fossify.clock.ui.theme.connectedRowShape
import java.util.Locale
import org.fossify.commons.R as CommonsR

internal val DialogRowGap = 2.dp
internal val DialogRowOuterCorner = 20.dp
internal val DialogRowInnerCorner = 4.dp

internal fun formatHeroTime(time: String, locale: Locale): AnnotatedString = buildAnnotatedString {
    append(time.substringBefore(' '))
    val period = time.substringAfter(' ', missingDelimiterValue = "")
    if (period.isNotEmpty()) {
        withStyle(SpanStyle(fontSize = 0.45.em, letterSpacing = 0.em)) {
            append(" ${period.uppercase(locale)}")
        }
    }
}

@Composable
internal fun DialogSurface(
    modifier: Modifier = Modifier,
    paneTitleText: String? = null,
    maxWidth: Dp = 440.dp,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier
            .widthIn(max = maxWidth)
            .fillMaxWidth()
            .semantics { paneTitleText?.let { paneTitle = it } },
        shape = MaterialTheme.shapes.extraLarge,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        content = content,
    )
}

@Composable
internal fun DialogTitle(
    title: String,
    modifier: Modifier = Modifier,
) {
    Text(
        text = title,
        style = MaterialTheme.typography.titleLarge,
        color = MaterialTheme.colorScheme.onSurface,
        modifier = modifier.semantics { heading() },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun DialogActionRow(
    confirmLabel: String,
    onConfirm: () -> Unit,
    modifier: Modifier = Modifier,
    onCancel: (() -> Unit)? = null,
    confirmEnabled: Boolean = true,
    cancelEnabled: Boolean = true,
    leadingContent: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        leadingContent?.invoke()
        FlowRow(
            modifier = Modifier.weight(1f),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (onCancel != null) {
                TextButton(
                    onClick = onCancel,
                    enabled = cancelEnabled,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(CommonsR.string.cancel))
                }
            }
            Button(
                onClick = onConfirm,
                enabled = confirmEnabled,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.defaultMinSize(minWidth = 72.dp, minHeight = 48.dp),
            ) {
                Text(confirmLabel)
            }
        }
    }
}

@Composable
internal fun ConnectedRadioRow(
    label: String,
    selected: Boolean,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    supportingText: String? = null,
    tabularLabel: Boolean = false,
    onLongClick: (() -> Unit)? = null,
    onLongClickLabel: String? = null,
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val animatorsEnabled = ValueAnimator.areAnimatorsEnabled()
    val innerCorner = if (animatorsEnabled) {
        val animated by animateDpAsState(
            targetValue = if (pressed) DialogRowOuterCorner else DialogRowInnerCorner,
            animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
            label = "Radio row inner corner",
        )
        animated.coerceAtLeast(0.dp)
    } else {
        DialogRowInnerCorner
    }
    val shape = connectedRowShape(
        first = first,
        last = last,
        outerCorner = DialogRowOuterCorner,
        innerCorner = innerCorner,
    )
    val targetContainer = if (selected) colors.primaryContainer else colors.surfaceContainerLow
    val targetContent = if (selected) colors.onPrimaryContainer else colors.onSurface
    val containerColor = if (animatorsEnabled) {
        val animated by animateColorAsState(
            targetValue = targetContainer,
            animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
            label = "Radio row color",
        )
        animated
    } else {
        targetContainer
    }
    val contentColor = if (animatorsEnabled) {
        val animated by animateColorAsState(
            targetValue = targetContent,
            animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
            label = "Radio row content",
        )
        animated
    } else {
        targetContent
    }
    val interactionModifier = if (onLongClick != null) {
        Modifier
            .combinedClickable(
                interactionSource = interactionSource,
                indication = LocalIndication.current,
                role = Role.RadioButton,
                onClick = onClick,
                onLongClick = onLongClick,
                onLongClickLabel = onLongClickLabel,
            )
            .semantics { this.selected = selected }
    } else {
        Modifier.selectable(
            selected = selected,
            interactionSource = interactionSource,
            indication = LocalIndication.current,
            role = Role.RadioButton,
            onClick = onClick,
        )
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(shape)
                .then(interactionModifier)
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RadioButton(selected = selected, onClick = null)
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                val baseStyle = if (supportingText != null) {
                    MaterialTheme.typography.titleMedium
                } else {
                    MaterialTheme.typography.bodyLarge
                }
                Text(
                    text = label,
                    style = if (tabularLabel) baseStyle.copy(fontFeatureSettings = "tnum") else baseStyle,
                )
                supportingText?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    )
                }
            }
            trailingContent?.invoke()
        }
    }
}

@Composable
internal fun ConnectedCheckboxRow(
    label: String,
    checked: Boolean,
    first: Boolean,
    last: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    tabularLabel: Boolean = false,
) {
    val colors = MaterialTheme.colorScheme
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val animatorsEnabled = ValueAnimator.areAnimatorsEnabled()
    val innerCorner = if (animatorsEnabled) {
        val animated by animateDpAsState(
            targetValue = if (pressed) DialogRowOuterCorner else DialogRowInnerCorner,
            animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
            label = "Checkbox row inner corner",
        )
        animated.coerceAtLeast(0.dp)
    } else {
        DialogRowInnerCorner
    }
    val shape = connectedRowShape(
        first = first,
        last = last,
        outerCorner = DialogRowOuterCorner,
        innerCorner = innerCorner,
    )
    val targetContainer = if (checked) colors.primaryContainer else colors.surfaceContainerLow
    val targetContent = if (checked) colors.onPrimaryContainer else colors.onSurface
    val containerColor = if (animatorsEnabled) {
        val animated by animateColorAsState(
            targetValue = targetContainer,
            animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
            label = "Checkbox row color",
        )
        animated
    } else {
        targetContainer
    }
    val contentColor = if (animatorsEnabled) {
        val animated by animateColorAsState(
            targetValue = targetContent,
            animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
            label = "Checkbox row content",
        )
        animated
    } else {
        targetContent
    }

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .clip(shape)
                .toggleable(
                    value = checked,
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Checkbox,
                    onValueChange = onCheckedChange,
                )
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val baseStyle = MaterialTheme.typography.bodyLarge
            Text(
                text = label,
                style = if (tabularLabel) baseStyle.copy(fontFeatureSettings = "tnum") else baseStyle,
                modifier = Modifier.weight(1f),
            )
            Checkbox(checked = checked, onCheckedChange = null)
        }
    }
}
