package org.fossify.clock.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.fossify.commons.R as CommonsR

/** What a list hands to the header above the tabs while some of its items are selected. */
@Immutable
internal data class ListSelection(
    val count: Int,
    val onClear: () -> Unit,
    val onDelete: () -> Unit,
)

/** Written by the [ListScreen] of a tab and read by the header, which then shows a [SelectionBar] as its only bar. */
internal val LocalListSelection = staticCompositionLocalOf { mutableStateOf<ListSelection?>(null) }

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
