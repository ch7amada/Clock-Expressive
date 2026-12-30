package org.fossify.clock.ui.components

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import org.fossify.clock.ui.theme.tabular
import sh.calvin.reorderable.ReorderableCollectionItemScope
import org.fossify.commons.R as CommonsR

internal val ConnectedRowGap = 2.dp
private val ConnectedRowOuterCorner = 20.dp
private val ConnectedRowInnerCorner = 4.dp

/** Quieter text on a neutral row. An accented row has one readable content colour, so there it stays the same. */
@Composable
internal fun supportingContentColor(): Color = with(MaterialTheme.colorScheme) {
    LocalContentColor.current.let { if (it == onSurface) onSurfaceVariant else it }
}

/** Trailing forward chevron mirrored automatically in RTL layouts. */
@Composable
internal fun RowChevron(modifier: Modifier = Modifier) {
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    Icon(
        painter = painterResource(CommonsR.drawable.ic_chevron_right_vector),
        contentDescription = null,
        modifier = modifier
            .size(20.dp)
            .graphicsLayer { if (isRtl) scaleX = -1f },
        tint = supportingContentColor(),
    )
}

@Composable
private fun ConnectedRowSurface(
    first: Boolean,
    last: Boolean,
    lifted: Boolean,
    targetColor: Color,
    modifier: Modifier = Modifier,
    content: @Composable (shape: Shape) -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val animatorsEnabled = ValueAnimator.areAnimatorsEnabled()
    val targetContentColor = contentColorFor(targetColor)
    val color = if (animatorsEnabled) {
        val animated by animateColorAsState(targetColor, motion.fastEffectsSpec(), label = "Row color")
        animated
    } else {
        targetColor
    }
    val contentColor = if (animatorsEnabled) {
        val animated by animateColorAsState(
            targetContentColor,
            motion.fastEffectsSpec(),
            label = "Row content color",
        )
        animated
    } else {
        targetContentColor
    }
    val topCorner by rowCorner(large = lifted || first, animate = animatorsEnabled)
    val bottomCorner by rowCorner(large = lifted || last, animate = animatorsEnabled)
    // The spring may overshoot below zero, which a shape does not accept.
    val shape = topCorner.coerceAtLeast(0.dp).let { top ->
        val bottom = bottomCorner.coerceAtLeast(0.dp)
        RoundedCornerShape(top, top, bottom, bottom)
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = shape,
        color = color,
        contentColor = contentColor,
    ) {
        content(shape)
    }
}

/**
 * A tappable, selectable row of a connected list. While [selecting], [containerColor] steps back so that the
 * selected rows are the only coloured ones.
 */
@Composable
internal fun ConnectedRow(
    index: Int,
    count: Int,
    selecting: Boolean,
    selected: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    modifier: Modifier = Modifier,
    dragging: Boolean = false,
    animateHeight: Boolean = false,
    minHeight: Dp = 72.dp,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable RowScope.() -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val colors = MaterialTheme.colorScheme
    val targetColor = when {
        selected -> colors.primaryContainer
        selecting -> colors.surfaceContainer
        else -> containerColor
    }
    ConnectedRowSurface(
        first = index == 0,
        last = index == count - 1,
        lifted = pressed || dragging,
        targetColor = targetColor,
        modifier = modifier,
    ) {
        Row(
            modifier = Modifier
                .then(if (animateHeight) Modifier.animateContentSize(motion.defaultSpatialSpec()) else Modifier)
                .then(if (selecting) Modifier.semantics { this.selected = selected } else Modifier)
                .combinedClickable(
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    onClick = onClick,
                    onLongClick = onLongClick,
                )
                .heightIn(min = minHeight)
                .padding(horizontal = 16.dp, vertical = minHeight / 6),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AnimatedVisibility(
                visible = selecting,
                enter = expandHorizontally(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                exit = shrinkHorizontally(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
            ) {
                SelectionMark(selected, Modifier.padding(end = 16.dp))
            }
            content()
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
    val targetColor = if (selected) colors.primaryContainer else colors.surfaceContainerLow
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

    ConnectedRowSurface(
        first = first,
        last = last,
        lifted = pressed,
        targetColor = targetColor,
        modifier = modifier,
    ) { shape ->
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
                    style = if (tabularLabel) baseStyle.tabular() else baseStyle,
                )
                supportingText?.let {
                    Text(
                        text = it,
                        style = MaterialTheme.typography.bodyMedium,
                        color = supportingContentColor(),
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
    val targetColor = if (checked) colors.primaryContainer else colors.surfaceContainerLow

    ConnectedRowSurface(
        first = first,
        last = last,
        lifted = pressed,
        targetColor = targetColor,
        modifier = modifier,
    ) { shape ->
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
                style = if (tabularLabel) baseStyle.tabular() else baseStyle,
                modifier = Modifier.weight(1f),
            )
            Checkbox(checked = checked, onCheckedChange = null)
        }
    }
}

/** The rows that connect with [index] when the one at [heroIndex], if any, stands on its own between two groups. */
internal fun connectedGroup(index: Int, count: Int, heroIndex: Int): IntRange = when {
    heroIndex < 0 -> 0 until count
    index < heroIndex -> 0 until heroIndex
    index > heroIndex -> heroIndex + 1 until count
    else -> index..index
}

@Composable
private fun rowCorner(large: Boolean, animate: Boolean): State<Dp> {
    val target = if (large) ConnectedRowOuterCorner else ConnectedRowInnerCorner
    if (!animate) return remember(target) { mutableStateOf(target) }
    return animateDpAsState(
        targetValue = target,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Row corner",
    )
}

@Composable
private fun SelectionMark(selected: Boolean, modifier: Modifier = Modifier) {
    if (selected) {
        Icon(
            painter = painterResource(CommonsR.drawable.ic_check_circle_vector),
            contentDescription = null,
            modifier = modifier.size(24.dp),
        )
    } else {
        Box(modifier.size(24.dp).padding(2.dp).border(2.dp, supportingContentColor(), CircleShape))
    }
}

/** Reorders a row by dragging, or through "move to top / bottom" accessibility actions. */
@Composable
internal fun ReorderableCollectionItemScope.DragHandle(
    id: Int,
    firstId: Int?,
    lastId: Int?,
    onMove: (Int, Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val description = stringResource(CommonsR.string.reorder_items_by_dragging)
    val moves = listOf(
        stringResource(CommonsR.string.move_to_top) to firstId,
        stringResource(CommonsR.string.move_to_bottom) to lastId,
    )
    val actions = moves.mapNotNull { (label, target) ->
        target?.takeIf { it != id }?.let {
            CustomAccessibilityAction(label) {
                onMove(id, it)
                true
            }
        }
    }
    Box(
        modifier = modifier
            .size(48.dp)
            .draggableHandle()
            // Holding or tapping the handle must not reach the row, which would drop it from the selection.
            .pointerInput(Unit) { detectTapGestures {} }
            .semantics {
                contentDescription = description
                customActions = actions
            }
            .focusable(),
        contentAlignment = Alignment.Center,
    ) {
        Icon(painterResource(CommonsR.drawable.ic_drag_handle_vector), contentDescription = null)
    }
}
