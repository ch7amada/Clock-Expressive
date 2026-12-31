package org.fossify.clock.ui.timer

import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.fossify.clock.R
import org.fossify.clock.ui.components.ConnectedRow
import org.fossify.clock.ui.components.DragHandle
import org.fossify.clock.ui.components.EmptyList
import org.fossify.clock.ui.components.ListScreen
import org.fossify.clock.ui.components.PlaybackControls
import org.fossify.clock.ui.components.SelectionControls
import org.fossify.clock.ui.components.SideAction
import org.fossify.clock.ui.components.TimeText
import org.fossify.clock.ui.components.addButtonCovers
import org.fossify.clock.ui.components.attentionPulse
import org.fossify.clock.ui.components.connectedGroup
import org.fossify.clock.ui.components.itemMotion
import org.fossify.clock.ui.components.numerals
import org.fossify.clock.ui.components.rememberRowReorderState
import org.fossify.clock.ui.components.springAsState
import org.fossify.clock.ui.components.supportingContentColor
import sh.calvin.reorderable.ReorderableItem
import org.fossify.commons.R as CommonsR

private val HeroGap = 10.dp
private val HeroControlsMaxWidth = 480.dp

/** Everything about a timer that does not change while it ticks. */
@Immutable
internal data class TimerListItem(
    val id: Int,
    val label: String,
    val running: Boolean,
    val paused: Boolean,
    val finished: Boolean,
) {
    val active get() = running || paused || finished
}

/**
 * [time] and [progress] return the current values for a timer id. They are read only where the text and the
 * progress line are drawn, so a tick never recomposes a row.
 */
@Composable
internal fun TimerScreen(
    timers: List<TimerListItem>?,
    time: (Int) -> String,
    progress: (Int) -> Float?,
    pendingResetIds: Set<Int>,
    selectedIds: Set<Int>,
    timerIdToScrollTo: Int?,
    onAdd: () -> Unit,
    onClick: (Int) -> Unit,
    onLongClick: (Int) -> Unit,
    onToggle: (TimerListItem) -> Unit,
    onReset: (Int) -> Unit,
    onMove: (Int, Int) -> Unit,
    onDelete: () -> Unit,
    onClearSelection: () -> Unit,
    onScrollComplete: (Int) -> Unit,
) {
    val items = timers.orEmpty()
    val selecting = selectedIds.isNotEmpty()
    val listState = rememberLazyListState()
    val reorderState = rememberRowReorderState(listState, selecting, onMove)
    val targetIndex = items.indexOfFirst { it.id == timerIdToScrollTo }
    LaunchedEffect(timerIdToScrollTo, targetIndex) {
        if (timerIdToScrollTo != null && targetIndex >= 0) {
            listState.animateScrollToItem(targetIndex)
            onScrollComplete(timerIdToScrollTo)
        }
    }
    // One active timer is what the screen is about; several share the list as equals.
    val heroIndex = if (items.count { it.active } != 1) -1 else items.indexOfFirst { it.active }
    val density = LocalDensity.current
    val addButtonCoversHero by remember(heroIndex, density) {
        derivedStateOf { listState.addButtonCovers(heroIndex, HeroControlsMaxWidth, density) }
    }

    ListScreen(
        listState = listState,
        selectedCount = selectedIds.size,
        empty = timers?.isEmpty() == true,
        addLabel = stringResource(R.string.add_timer),
        onAdd = onAdd,
        onDelete = onDelete,
        onClearSelection = onClearSelection,
        showAddButton = !addButtonCoversHero,
    ) { contentPadding ->
        if (timers?.isEmpty() == true) {
            EmptyList(
                icon = R.drawable.ic_hourglass_vector,
                text = stringResource(R.string.no_timers_found),
                modifier = Modifier.align(Alignment.Center),
            )
        }
        // Rows that a list already has when it first appears do not fade in, so it waits for them.
        if (timers != null) BoxWithConstraints {
            val compactHeight = maxHeight < 400.dp
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                state = listState,
                contentPadding = contentPadding,
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                itemsIndexed(items, key = { _, timer -> timer.id }) { index, timer ->
                    ReorderableItem(
                        state = reorderState,
                        key = timer.id,
                        animateItemModifier = itemMotion(),
                    ) { isDragging ->
                        val isHero = index == heroIndex
                        val gapAbove = if (isHero && index > 0) HeroGap else 0.dp
                        val gapBelow = if (isHero && index < items.lastIndex) HeroGap else 0.dp
                        val growth = rememberHeroGrowth(isHero, rowHeight = { listState.heightOf(timer.id) })
                        val group = connectedGroup(index, items.size, heroIndex)
                        ConnectedRow(
                            index = index - group.first,
                            count = group.count(),
                            selecting = selecting,
                            selected = timer.id in selectedIds,
                            onClick = { onClick(timer.id) },
                            onLongClick = { onLongClick(timer.id) },
                            modifier = if (growth == null) {
                                Modifier
                            } else {
                                Modifier
                                    .padding(top = gapAbove, bottom = gapBelow)
                                    .graphicsLayer {
                                        if (index > 0) translationY = (HeroGap * growth.progress - gapAbove).toPx()
                                    }
                                    .then(growth.outside)
                            },
                            contentModifier = when {
                                growth == null -> Modifier
                                isHero -> growth.hero
                                else -> growth.row
                            },
                            dragging = isDragging,
                            minHeight = 96.dp,
                            containerColor = containerColor(timer),
                        ) {
                            val controlsEnabled = timer.id !in pendingResetIds
                            // While selecting, these take the place of the playback controls.
                            val selectionControls: @Composable (Dp) -> Unit = { width ->
                                SelectionControls(timer.id in selectedIds, width) {
                                    DragHandle(timer.id, items.first().id, items.last().id, onMove)
                                }
                            }
                            if (isHero && growth != null) {
                                HeroTimer(
                                    timer = timer,
                                    modifier = Modifier.weight(1f).graphicsLayer { arrive(growth.progress) },
                                    time = { time(timer.id) },
                                    progress = { progress(timer.id) },
                                    compactHeight = compactHeight,
                                    controlsEnabled = controlsEnabled,
                                    onToggle = { onToggle(timer) },
                                    onReset = { onReset(timer.id) },
                                    selectionControls = selectionControls.takeIf { selecting },
                                )
                            } else {
                                TimerContent(
                                    timer = timer,
                                    time = { time(timer.id) },
                                    progress = { progress(timer.id) },
                                    modifier = Modifier.weight(1f).then(
                                        if (growth == null) {
                                            Modifier
                                        } else {
                                            Modifier.graphicsLayer { arrive(1f - growth.progress) }
                                        },
                                    ),
                                ) {
                                    if (selecting) {
                                        selectionControls(timer.controlsWidth)
                                    } else {
                                        RowControls(
                                            timer = timer,
                                            enabled = controlsEnabled,
                                            onToggle = { onToggle(timer) },
                                            onReset = { onReset(timer.id) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** As the list showed it last, without a composition for every scrolled frame. */
private fun LazyListState.heightOf(timerId: Int): Int = Snapshot.withoutReadObservation {
    layoutInfo.visibleItemsInfo.find { it.key == timerId }?.size ?: 0
}

@Composable
private fun containerColor(timer: TimerListItem) = with(MaterialTheme.colorScheme) {
    when {
        timer.finished -> tertiaryContainer
        timer.running -> primaryContainer
        timer.paused -> secondaryContainer
        else -> surfaceContainer
    }
}

@Composable
private fun TimerContent(
    timer: TimerListItem,
    time: () -> String,
    progress: () -> Float?,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TimerTime(
                    time = time,
                    timer = timer,
                    style = MaterialTheme.typography.displayMedium
                        .numerals(52.sp, if (timer.active) FontWeight.Medium else FontWeight.Normal),
                )
                TimerLabel(timer)
            }
            trailing()
        }
        if (timer.running || timer.paused) TimerProgress(progress, timer.running)
    }
}

@Composable
private fun HeroTimer(
    timer: TimerListItem,
    time: () -> String,
    progress: () -> Float?,
    compactHeight: Boolean,
    controlsEnabled: Boolean,
    onToggle: () -> Unit,
    onReset: () -> Unit,
    selectionControls: (@Composable (Dp) -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val controlsHeight = if (compactHeight) 56.dp else 96.dp
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = if (compactHeight) 0.dp else 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compactHeight) 12.dp else 20.dp),
    ) {
        TimerLabel(timer)
        TimerTime(
            time = time,
            timer = timer,
            style = MaterialTheme.typography.displayLarge.numerals(if (compactHeight) 88.sp else 128.sp),
        )
        if (!timer.finished) TimerProgress(progress, timer.running)
        if (selectionControls != null) {
            Box(Modifier.height(controlsHeight), contentAlignment = Alignment.Center) { selectionControls(72.dp) }
        } else {
            PlaybackControls(
                running = timer.running,
                paused = timer.paused,
                height = controlsHeight,
                onToggle = onToggle,
                start = resetAction(visible = true, onReset),
                modifier = Modifier.widthIn(max = HeroControlsMaxWidth),
                enabled = controlsEnabled,
                toggleColor = toggleColor(timer),
                sideColor = LocalContentColor.current.copy(alpha = 0.12f),
                sideContentColor = LocalContentColor.current,
            )
        }
    }
}

/** Idle timers stay quiet so that the accent marks the one to look at. */
@Composable
private fun toggleColor(timer: TimerListItem) = with(MaterialTheme.colorScheme) {
    when {
        timer.finished -> tertiary
        timer.active -> primary
        else -> secondaryContainer
    }
}

@Composable
private fun TimerTime(time: () -> String, timer: TimerListItem, style: TextStyle) {
    val text = if (timer.running) {
        // All timers may share one source of ticks; only a new text recomposes.
        remember(time) { derivedStateOf(time) }.value
    } else {
        time()
    }
    TimeText(text, style, Modifier.attentionPulse(timer.finished))
}

@Composable
private fun TimerLabel(timer: TimerListItem) {
    val status = if (timer.finished) stringResource(R.string.timer_finished) else ""
    val text = listOf(timer.label, status).filter { it.isNotEmpty() }.joinToString(" · ")
    if (text.isEmpty()) return
    Text(
        text = text,
        color = if (timer.active) LocalContentColor.current else supportingContentColor(),
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun resetAction(visible: Boolean, onReset: () -> Unit) = SideAction(
    icon = CommonsR.drawable.ic_restart_alt_vector,
    description = R.string.stopwatch_reset,
    visible = visible,
    onClick = onReset,
)

private val TimerListItem.controlsWidth get() = if (active) 144.dp else 72.dp

@Composable
private fun RowControls(timer: TimerListItem, enabled: Boolean, onToggle: () -> Unit, onReset: () -> Unit) {
    val width by springAsState(
        target = timer.controlsWidth,
        converter = Dp.VectorConverter,
        spec = MaterialTheme.motionScheme.fastSpatialSpec(),
    )
    PlaybackControls(
        running = timer.running,
        paused = timer.paused,
        height = 56.dp,
        onToggle = onToggle,
        modifier = Modifier.width(width),
        start = resetAction(timer.active, onReset),
        enabled = enabled,
        toggleColor = toggleColor(timer),
        sideColor = LocalContentColor.current.copy(alpha = 0.12f),
        sideContentColor = LocalContentColor.current,
    )
}

/**
 * The line is wavy while the timer runs, but it stands still and steps once a second with the time: a moving line would
 * draw every frame for as long as the timer takes.
 */
@Composable
private fun TimerProgress(progress: () -> Float?, running: Boolean) {
    val color = LocalContentColor.current
    LinearWavyProgressIndicator(
        progress = { progress() ?: 0f },
        modifier = Modifier.fillMaxWidth().height(12.dp).clearAndSetSemantics { hideFromAccessibility() },
        color = color,
        trackColor = color.copy(alpha = 0.24f),
        amplitude = { if (running) 1f else 0f },
        waveSpeed = 0.dp,
    )
}
