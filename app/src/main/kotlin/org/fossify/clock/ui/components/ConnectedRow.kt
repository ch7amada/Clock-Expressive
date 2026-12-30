package org.fossify.clock.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateOffsetAsState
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
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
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
private const val ConnectedRowOuterCorner = 20f
private const val ConnectedRowInnerCorner = 4f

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

/**
 * The surface of one row in a connected list: large corners outside the group, small ones where rows meet, and large
 * ones all around while the row is pressed or dragged. Colour and corners spring while drawing.
 */
@Composable
internal fun ConnectedRowSurface(
    first: Boolean,
    last: Boolean,
    color: Color,
    modifier: Modifier = Modifier,
    dragging: Boolean = false,
    contentColor: Color = contentColorFor(color),
    content: @Composable (interactionSource: MutableInteractionSource) -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val lifted = pressed || dragging
    // One spring for both corners, because lists scroll through many rows: x is the top radius in dp, y the bottom one.
    val corners = animateOffsetAsState(
        targetValue = Offset(
            x = if (lifted || first) ConnectedRowOuterCorner else ConnectedRowInnerCorner,
            y = if (lifted || last) ConnectedRowOuterCorner else ConnectedRowInnerCorner,
        ),
        animationSpec = motion.fastSpatialSpec(),
        label = "Row corners",
    )
    val drawnColor = animateColorAsState(color, motion.defaultEffectsSpec(), label = "Row color")
    CompositionLocalProvider(LocalContentColor provides contentColor) {
        Box(
            modifier = modifier
                .fillMaxWidth()
                .graphicsLayer {
                    // A spring may overshoot to values that a corner cannot have.
                    val top = corners.value.x.coerceAtLeast(0f).dp
                    val bottom = corners.value.y.coerceAtLeast(0f).dp
                    shape = RoundedCornerShape(top, top, bottom, bottom)
                    clip = true
                }
                .drawBehind { drawRect(drawnColor.value) },
            propagateMinConstraints = true,
        ) {
            content(interactionSource)
        }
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
    contentModifier: Modifier = Modifier,
    dragging: Boolean = false,
    minHeight: Dp = 72.dp,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable RowScope.() -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val targetColor = when {
        selected -> colors.primaryContainer
        selecting -> colors.surfaceContainer
        else -> containerColor
    }
    ConnectedRowSurface(
        first = index == 0,
        last = index == count - 1,
        color = targetColor,
        // Rows can be dragged only while selecting, so scrolling through a list does not pay for this.
        modifier = if (selecting) modifier.lift(dragging) else modifier,
        dragging = dragging,
    ) { interactionSource ->
        Row(
            modifier = contentModifier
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
            content = content,
        )
    }
}

@Composable
private fun Modifier.lift(dragging: Boolean): Modifier {
    val scale = animateFloatAsState(
        targetValue = if (dragging) 1.03f else 1f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Row lift",
    )
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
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
    val indication = LocalIndication.current
    fun interactionModifier(interactionSource: MutableInteractionSource) = if (onLongClick != null) {
        Modifier
            .combinedClickable(
                interactionSource = interactionSource,
                indication = indication,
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
            indication = indication,
            role = Role.RadioButton,
            onClick = onClick,
        )
    }

    ConnectedRowSurface(
        first = first,
        last = last,
        color = if (selected) colors.primaryContainer else colors.surfaceContainerLow,
        modifier = modifier,
    ) { interactionSource ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .then(interactionModifier(interactionSource))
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
    val haptics = LocalHapticFeedback.current

    ConnectedRowSurface(
        first = first,
        last = last,
        color = if (checked) colors.primaryContainer else colors.surfaceContainerLow,
        modifier = modifier,
    ) { interactionSource ->
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp)
                .toggleable(
                    value = checked,
                    interactionSource = interactionSource,
                    indication = LocalIndication.current,
                    role = Role.Checkbox,
                    onValueChange = {
                        haptics.toggle(it)
                        onCheckedChange(it)
                    },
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

/**
 * Takes the place of a row's own control while selecting, in exactly the [width] of that control, so that nothing else
 * in the row moves. What does not fit reaches into the space around: the icon of the [handle] still ends where the
 * control did.
 */
@Composable
internal fun SelectionControls(selected: Boolean, width: Dp, handle: @Composable () -> Unit) {
    Row(
        modifier = Modifier.width(width).wrapContentWidth(Alignment.End, unbounded = true).offset(x = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SelectionMark(selected)
        handle()
    }
}

/** An empty ring in which the check mark pops up. */
@Composable
internal fun SelectionMark(selected: Boolean, modifier: Modifier = Modifier) {
    val check = animateFloatAsState(
        targetValue = if (selected) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Check mark",
    )
    Box(modifier.size(24.dp)) {
        Box(
            Modifier
                .matchParentSize()
                .graphicsLayer { alpha = 1f - check.value.coerceIn(0f, 1f) }
                .padding(2.dp)
                .border(2.dp, supportingContentColor(), CircleShape),
        )
        Icon(
            painter = painterResource(CommonsR.drawable.ic_check_circle_vector),
            contentDescription = null,
            modifier = Modifier.matchParentSize().graphicsLayer {
                scaleX = check.value
                scaleY = check.value
            },
        )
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
    val haptics = LocalHapticFeedback.current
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
            .draggableHandle(
                onDragStarted = { haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate) },
                onDragStopped = { haptics.performHapticFeedback(HapticFeedbackType.GestureEnd) },
            )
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
