package org.fossify.clock.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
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
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.fossify.clock.ui.theme.connectedRowShape
import sh.calvin.reorderable.ReorderableCollectionItemScope
import org.fossify.commons.R as CommonsR

/** A tappable, selectable row of a connected list. */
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
    minHeight: Dp = 72.dp,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable RowScope.() -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val targetColor = if (selected) MaterialTheme.colorScheme.secondaryContainer else containerColor
    val targetContentColor = contentColorFor(targetColor)
    val color by animateColorAsState(targetColor, motion.fastEffectsSpec(), label = "Row color")
    val contentColor by animateColorAsState(targetContentColor, motion.fastEffectsSpec(), label = "Row content color")
    val innerCorner by animateDpAsState(
        targetValue = if (pressed || dragging) 20.dp else 4.dp,
        animationSpec = motion.fastSpatialSpec(),
        label = "Row inner corner",
    )
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = connectedRowShape(
            first = index == 0,
            last = index == count - 1,
            innerCorner = innerCorner.coerceAtLeast(0.dp),
        ),
        color = color,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier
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
private fun SelectionMark(selected: Boolean, modifier: Modifier = Modifier) {
    if (selected) {
        Icon(
            painter = painterResource(CommonsR.drawable.ic_check_circle_vector),
            contentDescription = null,
            modifier = modifier.size(24.dp),
        )
    } else {
        Box(modifier.size(24.dp).padding(2.dp).border(2.dp, MaterialTheme.colorScheme.outline, CircleShape))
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
