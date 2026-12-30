package org.fossify.clock.ui.timer

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProgressIndicatorDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState
import kotlinx.coroutines.flow.collectLatest
import org.fossify.clock.R
import org.fossify.clock.ui.components.ConnectedRow
import org.fossify.clock.ui.components.DragHandle
import org.fossify.clock.ui.components.EmptyList
import org.fossify.clock.ui.components.ListScreen
import org.fossify.clock.ui.components.PlaybackControls
import org.fossify.clock.ui.components.SideAction
import org.fossify.clock.ui.components.TimeText
import org.fossify.clock.ui.components.attentionPulse
import org.fossify.clock.ui.components.connectedGroup
import org.fossify.clock.ui.components.itemMotion
import org.fossify.clock.ui.components.noHeightOnExit
import org.fossify.clock.ui.components.numerals
import org.fossify.clock.ui.components.springState
import org.fossify.clock.ui.components.step
import org.fossify.clock.ui.components.supportingContentColor
import org.fossify.clock.ui.components.swap
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import org.fossify.commons.R as CommonsR

private val HeroGap = 10.dp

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
    val motion = MaterialTheme.motionScheme
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        onMove(from.key as Int, to.key as Int)
        haptics.step()
    }
    val targetIndex = items.indexOfFirst { it.id == timerIdToScrollTo }
    LaunchedEffect(timerIdToScrollTo, targetIndex) {
        if (timerIdToScrollTo != null && targetIndex >= 0) {
            listState.animateScrollToItem(targetIndex)
            onScrollComplete(timerIdToScrollTo)
        }
    }
    // One active timer is what the screen is about; several share the list as equals.
    val heroIndex = if (selecting || items.count { it.active } != 1) -1 else items.indexOfFirst { it.active }
    var heroControlsOverlapFab by remember { mutableStateOf(false) }
    LaunchedEffect(heroIndex) {
        if (heroIndex < 0) heroControlsOverlapFab = false
    }

    ListScreen(
        listState = listState,
        selectedCount = selectedIds.size,
        empty = timers?.isEmpty() == true,
        addLabel = stringResource(R.string.add_timer),
        onAdd = onAdd,
        onDelete = onDelete,
        onClearSelection = onClearSelection,
        showAddButton = heroIndex < 0 || !heroControlsOverlapFab,
    ) { contentPadding ->
        if (timers?.isEmpty() == true) {
            EmptyList(
                icon = R.drawable.ic_hourglass_vector,
                text = stringResource(R.string.no_timers_found),
                modifier = Modifier.align(Alignment.Center),
            )
        }
        val density = LocalDensity.current
        val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
        var viewportBounds by remember { mutableStateOf<Rect?>(null) }
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .onGloballyPositioned { viewportBounds = it.boundsInWindow() },
        ) {
            val compactHeight = maxHeight < 400.dp
            val gutterPx = with(density) { (if (maxWidth < 600.dp) 16.dp else 24.dp).toPx() }
            val fabReservePx = with(density) { 88.dp.toPx() }
            val fabMarginBottomPx = with(density) { 16.dp.toPx() }
            val fabZone = viewportBounds?.let { vp ->
                val left = if (isRtl) vp.left + gutterPx else vp.right - gutterPx - fabReservePx
                val right = if (isRtl) vp.left + gutterPx + fabReservePx else vp.right - gutterPx
                Rect(
                    left = left,
                    top = vp.bottom - fabMarginBottomPx - fabReservePx,
                    right = right,
                    bottom = vp.bottom,
                )
            }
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
                        val drawnGap = springState(gapAbove, Dp.VectorConverter, motion.defaultSpatialSpec())
                        val group = connectedGroup(index, items.size, heroIndex)
                        ConnectedRow(
                            index = index - group.first,
                            count = group.count(),
                            selecting = selecting,
                            selected = timer.id in selectedIds,
                            onClick = { onClick(timer.id) },
                            onLongClick = { onLongClick(timer.id) },
                            modifier = Modifier
                                .padding(top = gapAbove, bottom = gapBelow)
                                .graphicsLayer { translationY = (drawnGap.value - gapAbove).toPx() },
                            dragging = isDragging,
                            minHeight = 96.dp,
                            containerColor = containerColor(timer),
                        ) {
                            val controlsEnabled = timer.id !in pendingResetIds
                            // The row takes its new height at once and springs to it on screen, as do its neighbours.
                            AnimatedContent(
                                targetState = isHero,
                                modifier = Modifier.weight(1f),
                                transitionSpec = {
                                    motion.swap(scaleIn(motion.defaultSpatialSpec(), initialScale = 0.9f)) using null
                                },
                                contentAlignment = Alignment.TopCenter,
                                label = "Hero timer",
                            ) { hero ->
                                if (hero) {
                                    HeroTimer(
                                        timer = timer,
                                        modifier = noHeightOnExit(),
                                        time = { time(timer.id) },
                                        progress = { progress(timer.id) },
                                        compactHeight = compactHeight,
                                        controlsEnabled = controlsEnabled,
                                        fabZone = fabZone,
                                        onControlsOverlapFabChange = { heroControlsOverlapFab = it },
                                        onToggle = { onToggle(timer) },
                                        onReset = { onReset(timer.id) },
                                    )
                                } else {
                                    TimerContent(
                                        timer = timer,
                                        time = { time(timer.id) },
                                        progress = { progress(timer.id) },
                                        modifier = noHeightOnExit(),
                                    ) {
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
                    finished = timer.finished,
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
    fabZone: Rect?,
    onControlsOverlapFabChange: (Boolean) -> Unit,
    onToggle: () -> Unit,
    onReset: () -> Unit,
    modifier: Modifier = Modifier,
) {
    DisposableEffect(Unit) {
        onDispose { onControlsOverlapFabChange(false) }
    }
    Column(
        modifier = modifier.fillMaxWidth().padding(vertical = if (compactHeight) 0.dp else 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (compactHeight) 12.dp else 20.dp),
    ) {
        TimerLabel(timer)
        TimerTime(
            time = time,
            finished = timer.finished,
            style = MaterialTheme.typography.displayLarge.numerals(if (compactHeight) 88.sp else 128.sp),
        )
        if (!timer.finished) TimerProgress(progress, timer.running)
        PlaybackControls(
            running = timer.running,
            paused = timer.paused,
            height = if (compactHeight) 56.dp else 96.dp,
            onToggle = onToggle,
            start = resetAction(visible = true, onReset),
            modifier = Modifier
                .widthIn(max = 480.dp)
                .onGloballyPositioned { coords ->
                    val overlaps = fabZone?.overlaps(coords.boundsInWindow()) == true
                    onControlsOverlapFabChange(overlaps)
                },
            enabled = controlsEnabled,
            // Also after a reset, while this is still fading out.
            toggleColor = with(MaterialTheme.colorScheme) { if (timer.finished) tertiary else primary },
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
private fun TimerTime(time: () -> String, finished: Boolean, style: TextStyle) {
    // All timers may share one source of ticks; only a new text recomposes.
    val text by remember(time) { derivedStateOf(time) }
    TimeText(text, style, Modifier.attentionPulse(finished))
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

@Composable
private fun resetAction(visible: Boolean, onReset: () -> Unit) = SideAction(
    icon = CommonsR.drawable.ic_restart_alt_vector,
    description = stringResource(R.string.stopwatch_reset),
    visible = visible,
    onClick = onReset,
)

@Composable
private fun RowControls(timer: TimerListItem, enabled: Boolean, onToggle: () -> Unit, onReset: () -> Unit) {
    val width by animateDpAsState(
        targetValue = if (timer.active) 144.dp else 72.dp,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Row controls",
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

@Composable
private fun TimerProgress(progress: () -> Float?, running: Boolean) {
    val color = LocalContentColor.current
    // The pages beside the selected tab stay composed, but nobody sees what moves there.
    val visible = LocalLifecycleOwner.current.lifecycle.currentStateAsState().value == Lifecycle.State.RESUMED
    val amplitude by animateFloatAsState(
        targetValue = if (running) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "Timer wave amplitude",
    )
    // Each tick moves the target once and the spring glides there, without recomposing anything.
    val currentProgress by rememberUpdatedState(progress)
    val fraction = remember { Animatable(progress() ?: 0f) }
    LaunchedEffect(fraction, visible) {
        snapshotFlow { currentProgress() ?: 0f }.collectLatest {
            fraction.animateTo(it, if (visible) ProgressIndicatorDefaults.ProgressAnimationSpec else snap())
        }
    }
    LinearWavyProgressIndicator(
        progress = { fraction.value },
        modifier = Modifier.fillMaxWidth().height(12.dp).clearAndSetSemantics { hideFromAccessibility() },
        color = color,
        trackColor = color.copy(alpha = 0.24f),
        amplitude = { amplitude },
        waveSpeed = if (running && visible && ValueAnimator.areAnimatorsEnabled()) 24.dp else 0.dp,
    )
}
