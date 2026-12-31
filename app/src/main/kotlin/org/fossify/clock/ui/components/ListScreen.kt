package org.fossify.clock.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumExtendedFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.animateFloatingActionButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.fossify.commons.R as CommonsR

private val MaxContentWidth = 840.dp

/**
 * The shared frame of the Clock, Alarm and Timer tabs: the list and one add button. While items are selected the
 * button leaves and the header above the tabs turns into a [SelectionBar]. It also makes room while the list is
 * scrolled down, and returns on the way up or as soon as [listState] is at its top.
 * The add button spells out its label while [empty] because it is then the only thing to do.
 */
@Composable
internal fun ListScreen(
    listState: LazyListState,
    selectedCount: Int,
    empty: Boolean,
    addLabel: String,
    onAdd: () -> Unit,
    onDelete: () -> Unit,
    onClearSelection: () -> Unit,
    showAddButton: Boolean = true,
    content: @Composable BoxScope.(contentPadding: PaddingValues) -> Unit,
) {
    val selecting = selectedCount > 0
    val selection = LocalListSelection.current
    SideEffect {
        selection.value = if (selecting) ListSelection(selectedCount, onClearSelection, onDelete) else null
    }
    DisposableEffect(selection) {
        onDispose { selection.value = null }
    }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val gutter = if (maxWidth < 600.dp) 16.dp else 24.dp
            val side = maxOf(gutter, (maxWidth - MaxContentWidth) / 2)
            // On a short window the button would sit on top of most rows, so they make room beside it instead.
            val besideButton = maxHeight < 400.dp && maxWidth >= 480.dp
            content(
                PaddingValues(
                    start = side,
                    top = 8.dp,
                    end = if (besideButton) maxOf(side, gutter + 96.dp) else side,
                    bottom = if (besideButton) 16.dp else 112.dp,
                ),
            )
            AddButton(
                label = addLabel,
                visible = !selecting && showAddButton,
                listState = listState,
                expanded = empty && LocalDensity.current.fontScale < 1.3f,
                onClick = onAdd,
                modifier = Modifier.align(Alignment.BottomEnd).padding(horizontal = gutter, vertical = 16.dp),
            )
        }
    }
}

/** On its own, so that hiding it on scroll recomposes nothing else. */
@Composable
private fun AddButton(
    label: String,
    visible: Boolean,
    listState: LazyListState,
    expanded: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val scrolledAway by remember(listState) {
        derivedStateOf { listState.lastScrolledForward && listState.canScrollBackward }
    }
    MediumExtendedFloatingActionButton(
        text = { Text(label, maxLines = 1) },
        icon = {
            Icon(
                painter = painterResource(CommonsR.drawable.ic_plus_vector),
                contentDescription = null,
                modifier = Modifier.size(FloatingActionButtonDefaults.MediumIconSize),
            )
        },
        onClick = onClick,
        modifier = modifier
            .animateFloatingActionButton(visible && !scrolledAway, Alignment.BottomEnd)
            .semantics { contentDescription = label },
        expanded = expanded,
    )
}

/**
 * Whether controls of [controlsWidth] at the bottom of the item at [index] reach into the space the list keeps free for
 * the add button. Scrolling to the end moves them out of it. On wide screens there is room for the button beside them.
 */
internal fun LazyListState.addButtonCovers(index: Int, controlsWidth: Dp, density: Density): Boolean {
    if (index < 0) return false // Without reading the layout, which changes on every scrolled frame.
    val layout = layoutInfo
    val item = layout.visibleItemsInfo.find { it.index == index } ?: return false
    val besideControls = layout.viewportSize.width - with(density) { controlsWidth.roundToPx() }
    val buttonSpace = layout.afterContentPadding
    return item.offset + item.size > layout.viewportEndOffset - buttonSpace && besideControls < 2 * buttonSpace
}

@Composable
internal fun EmptyList(icon: Int, text: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(48.dp), tint = color)
        Text(text, style = MaterialTheme.typography.titleMedium, color = color, textAlign = TextAlign.Center)
    }
}
