package org.fossify.clock.ui.components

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
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import sh.calvin.reorderable.ReorderableCollectionItemScope
import org.fossify.commons.R as CommonsR

/** Quieter text on a neutral row. An accented row has one readable content colour, so there it stays the same. */
@Composable
internal fun supportingContentColor(): Color = with(MaterialTheme.colorScheme) {
    LocalContentColor.current.let { if (it == onSurface) onSurfaceVariant else it }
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
    val color by animateColorAsState(targetColor, motion.fastEffectsSpec(), label = "Row color")
    val contentColor by animateColorAsState(
        contentColorFor(targetColor), motion.fastEffectsSpec(), label = "Row content color",
    )
    val lifted = pressed || dragging
    val topCorner by rowCorner(large = lifted || index == 0)
    val bottomCorner by rowCorner(large = lifted || index == count - 1)
    Surface(
        modifier = modifier.fillMaxWidth(),
        // The spring may overshoot below zero, which a shape does not accept.
        shape = topCorner.coerceAtLeast(0.dp).let { top ->
            val bottom = bottomCorner.coerceAtLeast(0.dp)
            RoundedCornerShape(top, top, bottom, bottom)
        },
        color = color,
        contentColor = contentColor,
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

/** The rows that connect with [index] when the one at [heroIndex], if any, stands on its own between two groups. */
internal fun connectedGroup(index: Int, count: Int, heroIndex: Int): IntRange = when {
    heroIndex < 0 -> 0 until count
    index < heroIndex -> 0 until heroIndex
    index > heroIndex -> heroIndex + 1 until count
    else -> index..index
}

@Composable
private fun rowCorner(large: Boolean): State<Dp> = animateDpAsState(
    targetValue = if (large) 20.dp else 4.dp,
    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
    label = "Row corner",
)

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
