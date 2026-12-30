package org.fossify.clock.ui.timer

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.fossify.clock.R
import org.fossify.clock.ui.components.ConnectedRow
import org.fossify.clock.ui.components.DragHandle
import org.fossify.clock.ui.components.EmptyList
import org.fossify.clock.ui.components.ListScreen
import org.fossify.clock.ui.components.PlayPauseButton
import org.fossify.clock.ui.components.PlaybackControls
import org.fossify.clock.ui.components.SideAction
import org.fossify.clock.ui.components.SideActionButton
import org.fossify.clock.ui.components.TimeText
import org.fossify.clock.ui.components.numerals
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import org.fossify.commons.R as CommonsR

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
    animatePlacement: Boolean,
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
    val motion = MaterialTheme.motionScheme
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val placement = motion.defaultSpatialSpec<IntOffset>().takeIf { animatePlacement }
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        onMove(from.key as Int, to.key as Int)
        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }
    val targetIndex = items.indexOfFirst { it.id == timerIdToScrollTo }
    LaunchedEffect(timerIdToScrollTo, targetIndex) {
        if (timerIdToScrollTo != null && targetIndex >= 0) {
            listState.animateScrollToItem(targetIndex)
            onScrollComplete(timerIdToScrollTo)
        }
    }
    // One active timer is what the screen is about; several share the list as equals.
    val heroId = items.singleOrNull { it.active }?.id.takeIf { !selecting }

    ListScreen(
        selectedCount = selectedIds.size,
        empty = timers?.isEmpty() == true,
        addLabel = stringResource(R.string.add_timer),
        onAdd = onAdd,
        onDelete = onDelete,
        onClearSelection = onClearSelection,
    ) { contentPadding ->
        if (timers?.isEmpty() == true) {
            EmptyList(
                icon = R.drawable.ic_hourglass_vector,
                text = stringResource(R.string.no_timers_found),
                modifier = Modifier.align(Alignment.Center),
            )
        }
        BoxWithConstraints {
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
                        animateItemModifier = Modifier.animateItem(
                            fadeInSpec = null,
                            placementSpec = placement,
                            fadeOutSpec = null,
                        ),
                    ) { isDragging ->
                        ConnectedRow(
                            index = index,
                            count = items.size,
                            selecting = selecting,
                            selected = timer.id in selectedIds,
                            onClick = { onClick(timer.id) },
                            onLongClick = { onLongClick(timer.id) },
                            modifier = Modifier.animateContentSize(motion.defaultSpatialSpec()),
                            dragging = isDragging,
                            minHeight = 96.dp,
                            containerColor = with(MaterialTheme.colorScheme) {
                                when {
                                    timer.finished -> tertiaryContainer
                                    timer.running -> primaryContainer
                                    timer.paused -> secondaryContainer
                                    else -> surfaceContainer
                                }
                            },
                        ) {
                            val readout = TimerReadout({ time(timer.id) }, { progress(timer.id) })
                            val controlsEnabled = timer.id !in pendingResetIds
                            if (timer.id == heroId) {
                                HeroTimer(
                                    timer = timer,
                                    readout = readout,
                                    compactHeight = compactHeight,
                                    controlsEnabled = controlsEnabled,
                                    onToggle = { onToggle(timer) },
                                    onReset = { onReset(timer.id) },
                                )
                            } else {
                                TimerContent(
                                    timer = timer,
                                    readout = readout,
                                    modifier = Modifier.weight(1f),
                                    trailing = {
                                        if (selecting) {
                                            DragHandle(timer.id, items.first().id, items.last().id, onMove)
                                        } else {
                                            RowControls(
                                                timer = timer,
                                                enabled = controlsEnabled,
                                                onToggle = { onToggle(timer) },
                                                onReset = { onReset(timer.id) },
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

private class TimerReadout(val time: () -> String, val progress: () -> Float?)

@Composable
private fun TimerContent(
    timer: TimerListItem,
    readout: TimerReadout,
    modifier: Modifier = Modifier,
    trailing: @Composable () -> Unit,
) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f).padding(end = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TimerTime(
                    time = readout.time,
                    style = MaterialTheme.typography.displayMedium
                        .numerals(52.sp, if (timer.active) FontWeight.Medium else FontWeight.Normal),
                )
                TimerLabel(timer)
            }
            trailing()
        }
        if (timer.running || timer.paused) TimerProgress(readout.progress, timer.running)
    }
}

@Composable
private fun HeroTimer(
    timer: TimerListItem,
    readout: TimerReadout,
    compactHeight: Boolean,
    controlsEnabled: Boolean,
    onToggle: () -> Unit,
    onReset: () -> Unit,
) {
    Column(
        modifier = Modifier.fillMaxWidth().padding(vertical = if (compactHeight) 0.dp else 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compactHeight) 12.dp else 20.dp),
    ) {
        TimerLabel(timer)
        TimerTime(
            time = readout.time,
            style = MaterialTheme.typography.displayLarge.numerals(if (compactHeight) 88.sp else 128.sp),
        )
        if (!timer.finished) TimerProgress(readout.progress, timer.running)
        PlaybackControls(
            running = timer.running,
            paused = timer.paused,
            height = if (compactHeight) 56.dp else 96.dp,
            onToggle = onToggle,
            start = SideAction(
                icon = CommonsR.drawable.ic_restart_alt_vector,
                description = stringResource(R.string.stopwatch_reset),
                onClick = onReset,
            ),
            modifier = Modifier.widthIn(max = 480.dp),
            enabled = controlsEnabled,
            toggleColor = toggleColor(timer),
            sideColor = LocalContentColor.current.copy(alpha = 0.12f),
            sideContentColor = LocalContentColor.current,
        )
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
private fun TimerTime(time: () -> String, style: TextStyle) {
    TimeText(time(), style)
}

@Composable
private fun TimerLabel(timer: TimerListItem) {
    val status = if (timer.finished) stringResource(R.string.timer_finished) else ""
    val text = listOf(timer.label, status).filter { it.isNotEmpty() }.joinToString(" · ")
    if (text.isEmpty()) return
    Text(
        text = text,
        color = if (timer.active) LocalContentColor.current else MaterialTheme.colorScheme.onSurfaceVariant,
        style = MaterialTheme.typography.bodyLarge,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis,
    )
}

@Composable
private fun RowControls(timer: TimerListItem, enabled: Boolean, onToggle: () -> Unit, onReset: () -> Unit) {
    val motion = MaterialTheme.motionScheme
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AnimatedVisibility(
            visible = timer.active,
            enter = expandHorizontally(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
            exit = shrinkHorizontally(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
        ) {
            SideActionButton(
                icon = CommonsR.drawable.ic_restart_alt_vector,
                description = stringResource(R.string.stopwatch_reset),
                height = 56.dp,
                onClick = onReset,
                modifier = Modifier.size(56.dp),
                enabled = enabled,
                containerColor = LocalContentColor.current.copy(alpha = 0.12f),
                contentColor = LocalContentColor.current,
            )
        }
        PlayPauseButton(
            running = timer.running,
            paused = timer.paused,
            height = 56.dp,
            onClick = onToggle,
            modifier = Modifier.size(72.dp, 56.dp),
            enabled = enabled,
            containerColor = toggleColor(timer),
        )
    }
}

@Composable
private fun TimerProgress(progress: () -> Float?, running: Boolean) {
    val color = LocalContentColor.current
    val amplitude by animateFloatAsState(
        targetValue = if (running) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "Timer wave amplitude",
    )
    LinearWavyProgressIndicator(
        progress = { progress() ?: 0f },
        modifier = Modifier.fillMaxWidth().height(12.dp).clearAndSetSemantics { hideFromAccessibility() },
        color = color,
        trackColor = color.copy(alpha = 0.24f),
        amplitude = { amplitude },
        waveSpeed = if (running && ValueAnimator.areAnimatorsEnabled()) 24.dp else 0.dp,
    )
}
