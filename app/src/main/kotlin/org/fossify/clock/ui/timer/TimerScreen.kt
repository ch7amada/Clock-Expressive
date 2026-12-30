package org.fossify.clock.ui.timer

import android.animation.ValueAnimator
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.fossify.clock.R
import org.fossify.clock.ui.components.CardBounceState
import org.fossify.clock.ui.components.SelectionBar
import org.fossify.clock.ui.theme.ClockCondensedFamily
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyGridState
import org.fossify.commons.R as CommonsR

@Immutable
internal data class TimerListItem(
    val id: Int,
    val label: String,
    val running: Boolean,
    val paused: Boolean,
    val finished: Boolean,
    val canReset: Boolean,
)

/**
 * [timers] stays the same while timers run. [timeText] and [progress] take the id of a timer and change with every
 * tick, so they are only read where they are shown.
 */
@Composable
internal fun TimerScreen(
    timers: List<TimerListItem>?,
    timeText: (Int) -> String,
    progress: (Int) -> Float,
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
    val selecting = selectedIds.isNotEmpty()
    val motion = MaterialTheme.motionScheme
    val gridState = rememberLazyGridState()
    val cardBounce = remember { CardBounceState() }
    val haptics = LocalHapticFeedback.current
    val bottomPadding = if (selecting) 16.dp else 104.dp
    val reorderState = rememberReorderableLazyGridState(
        lazyGridState = gridState,
        scrollThresholdPadding = PaddingValues(bottom = bottomPadding),
    ) { from, to ->
        onMove(from.key as Int, to.key as Int)
        haptics.performHapticFeedback(HapticFeedbackType.SegmentFrequentTick)
    }
    val targetIndex = timers.orEmpty().indexOfFirst { it.id == timerIdToScrollTo }
    LaunchedEffect(timerIdToScrollTo, targetIndex) {
        if (timerIdToScrollTo != null && targetIndex >= 0) {
            gridState.animateScrollToItem(targetIndex)
            onScrollComplete(timerIdToScrollTo)
        }
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints(contentAlignment = Alignment.TopCenter) {
            val gutter = if (maxWidth < 400.dp) 16.dp else 24.dp
            val compactLandscape = maxWidth >= 480.dp && maxHeight < 280.dp
            val columns = if (
                timers.orEmpty().size < 2 || maxWidth < 320.dp || LocalDensity.current.fontScale > 1.3f
            ) 1 else 2
            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxWidth()
                    .fillMaxHeight(),
            ) {
                AnimatedVisibility(
                    visible = selecting,
                    enter = expandVertically(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                    exit = shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                ) {
                    SelectionBar(
                        count = selectedIds.size,
                        onClose = onClearSelection,
                        onDelete = onDelete,
                        modifier = Modifier.padding(horizontal = gutter, vertical = 4.dp),
                    )
                }
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    if (timers?.isEmpty() == true) {
                        EmptyTimers(
                            onAdd = onAdd,
                            modifier = Modifier
                                .align(Alignment.Center)
                                .padding(horizontal = gutter)
                                .padding(bottom = if (compactLandscape) 0.dp else 56.dp),
                        )
                    }
                    val placement = motion.defaultSpatialSpec<IntOffset>()
                        .takeIf { animatePlacement }
                    LazyVerticalGrid(
                        columns = GridCells.Fixed(columns),
                        modifier = Modifier.fillMaxSize(),
                        state = gridState,
                        contentPadding = PaddingValues(
                            start = gutter,
                            top = if (compactLandscape) 4.dp else 12.dp,
                            end = if (compactLandscape && !selecting) gutter + 88.dp else gutter,
                            bottom = if (compactLandscape && !selecting) 12.dp else bottomPadding,
                        ),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        itemsIndexed(timers.orEmpty(), key = { _, timer -> timer.id }) { index, timer ->
                            ReorderableItem(
                                state = reorderState,
                                key = timer.id,
                                animateItemModifier = Modifier.animateItem(
                                    fadeInSpec = null,
                                    placementSpec = placement,
                                    fadeOutSpec = null,
                                ),
                            ) { isDragging ->
                                TimerRow(
                                    timer = timer,
                                    timeText = timeText,
                                    progress = progress,
                                    modifier = cardBounce.modifier(timer.running, index, columns),
                                    compactLandscape = compactLandscape,
                                    selected = timer.id in selectedIds,
                                    selecting = selecting,
                                    isDragging = isDragging,
                                    controlsEnabled = timer.id !in pendingResetIds,
                                    onClick = { onClick(timer.id) },
                                    onLongClick = { onLongClick(timer.id) },
                                    onToggle = { onToggle(timer) },
                                    onReset = { onReset(timer.id) },
                                    dragHandle = {
                                        val actions = buildList {
                                            timers?.firstOrNull()?.id?.takeIf { it != timer.id }?.let { firstId ->
                                                add(
                                                    CustomAccessibilityAction(
                                                        stringResource(CommonsR.string.move_to_top),
                                                    ) {
                                                        onMove(timer.id, firstId)
                                                        true
                                                    },
                                                )
                                            }
                                            timers?.lastOrNull()?.id?.takeIf { it != timer.id }?.let { lastId ->
                                                add(
                                                    CustomAccessibilityAction(
                                                        stringResource(CommonsR.string.move_to_bottom),
                                                    ) {
                                                        onMove(timer.id, lastId)
                                                        true
                                                    },
                                                )
                                            }
                                        }
                                        val description = stringResource(CommonsR.string.reorder_items_by_dragging)
                                        Box(
                                            modifier = Modifier
                                                .size(48.dp)
                                                .draggableHandle()
                                                .semantics {
                                                    contentDescription = description
                                                    customActions = actions
                                                }
                                                .focusable(),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Icon(
                                                painter = painterResource(CommonsR.drawable.ic_drag_handle_vector),
                                                contentDescription = null,
                                            )
                                        }
                                    },
                                )
                            }
                        }
                    }

                    androidx.compose.animation.AnimatedVisibility(
                        visible = !selecting,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = gutter, bottom = 16.dp),
                        enter = scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                        exit = scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                    ) {
                        MediumFloatingActionButton(
                            onClick = onAdd,
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary,
                        ) {
                            Icon(
                                painter = painterResource(CommonsR.drawable.ic_plus_vector),
                                contentDescription = stringResource(R.string.new_timer),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun TimerRow(
    timer: TimerListItem,
    timeText: (Int) -> String,
    progress: (Int) -> Float,
    modifier: Modifier,
    compactLandscape: Boolean,
    selected: Boolean,
    selecting: Boolean,
    isDragging: Boolean,
    controlsEnabled: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onToggle: () -> Unit,
    onReset: () -> Unit,
    dragHandle: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val active = timer.canReset
    val motion = MaterialTheme.motionScheme
    val broadCorner by animateDpAsState(
        targetValue = when {
            selected -> 18.dp
            timer.running -> 44.dp
            active -> 32.dp
            else -> 20.dp
        },
        animationSpec = motion.defaultSpatialSpec(),
        label = "Timer broad corner",
    )
    val tightCorner by animateDpAsState(
        targetValue = when {
            selected -> 18.dp
            active -> 14.dp
            else -> 20.dp
        },
        animationSpec = motion.defaultSpatialSpec(),
        label = "Timer tight corner",
    )
    val stationColor by animateColorAsState(
        targetValue = when {
            selected -> colors.secondaryContainer
            timer.running -> colors.tertiary
            active -> colors.tertiaryContainer
            else -> colors.surfaceContainerHigh
        },
        animationSpec = motion.fastEffectsSpec(),
        label = "Timer station color",
    )
    val stationContent by animateColorAsState(
        targetValue = when {
            selected -> colors.onSecondaryContainer
            timer.running -> colors.onTertiary
            active -> colors.onTertiaryContainer
            else -> colors.onSurfaceVariant
        },
        animationSpec = motion.fastEffectsSpec(),
        label = "Timer station content",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) colors.onSecondaryContainer else Color.Transparent,
        animationSpec = motion.fastEffectsSpec(),
        label = "Timer border color",
    )
    val toggleCorner by animateDpAsState(
        targetValue = if (timer.running) 14.dp else 24.dp,
        animationSpec = motion.fastSpatialSpec(),
        label = "Timer toggle corner",
    )
    val toggleDescription = stringResource(
        when {
            timer.running -> R.string.stopwatch_pause
            timer.paused -> R.string.stopwatch_resume
            else -> R.string.stopwatch_start
        },
    )
    val toggleIcon = if (timer.running) CommonsR.drawable.ic_pause_vector else CommonsR.drawable.ic_play_vector
    val rowModifier = Modifier
        .then(if (selecting) Modifier.semantics { this.selected = selected } else Modifier)
        .combinedClickable(onClick = onClick, onLongClick = onLongClick)

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(
            topStart = broadCorner.coerceAtLeast(0.dp),
            topEnd = tightCorner.coerceAtLeast(0.dp),
            bottomEnd = broadCorner.coerceAtLeast(0.dp),
            bottomStart = tightCorner.coerceAtLeast(0.dp),
        ),
        color = stationColor,
        contentColor = stationContent,
        border = BorderStroke(if (selected) 2.dp else 1.dp, borderColor),
        shadowElevation = if (isDragging) 6.dp else 0.dp,
    ) {
        Column(
            modifier = rowModifier
                .fillMaxWidth()
                .heightIn(min = if (compactLandscape) 136.dp else 236.dp)
                .padding(horizontal = 14.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically),
        ) {
            if (timer.label.isNotEmpty()) {
                Text(
                    text = timer.label,
                    style = MaterialTheme.typography.titleSmallEmphasized,
                    color = stationContent.copy(alpha = 0.92f),
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TimerTime(
                text = { timeText(timer.id) },
                maxFontSize = if (compactLandscape) 46.sp else 64.sp,
                style = MaterialTheme.typography.displayLargeEmphasized.copy(
                    fontFamily = ClockCondensedFamily,
                    fontFeatureSettings = "tnum",
                    fontWeight = if (active) FontWeight.ExtraBold else FontWeight.Normal,
                    lineHeight = TextUnit.Unspecified,
                    letterSpacing = (-0.02).em,
                ),
            )
            if (timer.finished) {
                Text(stringResource(R.string.timer_finished), style = MaterialTheme.typography.labelLarge)
            } else {
                Box(Modifier.fillMaxWidth().padding(horizontal = 4.dp).height(20.dp)) {
                    if (active) TimerProgress({ progress(timer.id) }, timer.running)
                }
            }
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AnimatedVisibility(
                    visible = active,
                    enter = expandHorizontally(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                    exit = shrinkHorizontally(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                ) {
                    TimerControl(
                        icon = CommonsR.drawable.ic_restart_alt_vector,
                        description = stringResource(R.string.stopwatch_reset),
                        enabled = controlsEnabled,
                        color = stationContent.copy(alpha = 0.14f),
                        contentColor = stationContent,
                        shape = RoundedCornerShape(
                            topStart = 24.dp,
                            bottomStart = 24.dp,
                            topEnd = 10.dp,
                            bottomEnd = 10.dp,
                        ),
                        onClick = onReset,
                    )
                }
                TimerControl(
                    icon = toggleIcon,
                    description = toggleDescription,
                    enabled = controlsEnabled,
                    color = if (active) stationContent else colors.primaryContainer,
                    contentColor = if (active) stationColor else colors.onPrimaryContainer,
                    shape = RoundedCornerShape(toggleCorner.coerceAtLeast(0.dp)),
                    width = 68.dp,
                    onClick = onToggle,
                )
            }
            if (selecting) dragHandle()
        }
    }
}

@Composable
private fun TimerTime(text: () -> String, maxFontSize: TextUnit, style: TextStyle) {
    val currentText by rememberUpdatedState(text)
    // Other timers tick at other moments, which must not recompose this one.
    val time by remember { derivedStateOf { currentText() } }
    Text(
        text = time,
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 20.sp, maxFontSize = maxFontSize),
        style = style,
    )
}

@Composable
private fun TimerProgress(progress: () -> Float, running: Boolean) {
    val color = LocalContentColor.current
    val stroke = with(LocalDensity.current) { Stroke(5.dp.toPx(), cap = StrokeCap.Round) }
    val waveAmplitude by animateFloatAsState(
        targetValue = if (running) 0.7f else 0f,
        animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
        label = "Timer wave amplitude",
    )
    LinearWavyProgressIndicator(
        progress = progress,
        modifier = Modifier.fillMaxSize().clearAndSetSemantics { hideFromAccessibility() },
        color = color,
        trackColor = color.copy(alpha = 0.28f),
        stroke = stroke,
        trackStroke = stroke,
        gapSize = 4.dp,
        stopSize = 4.dp,
        amplitude = { waveAmplitude },
        wavelength = 32.dp,
        waveSpeed = if (running && ValueAnimator.areAnimatorsEnabled()) 28.dp else 0.dp,
    )
}

@Composable
private fun TimerControl(
    icon: Int,
    description: String,
    enabled: Boolean,
    color: Color,
    contentColor: Color,
    shape: Shape,
    onClick: () -> Unit,
    width: Dp = 48.dp,
) {
    val disabledColor = LocalContentColor.current
    Button(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(width, 48.dp).semantics { contentDescription = description },
        shapes = ButtonDefaults.shapes(shape = shape, pressedShape = RoundedCornerShape(8.dp)),
        colors = ButtonDefaults.buttonColors(
            containerColor = color,
            contentColor = contentColor,
            disabledContainerColor = disabledColor.copy(alpha = 0.12f),
            disabledContentColor = disabledColor.copy(alpha = 0.38f),
        ),
        contentPadding = PaddingValues(0.dp),
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(24.dp))
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun EmptyTimers(onAdd: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(topStart = 36.dp, topEnd = 20.dp, bottomEnd = 36.dp, bottomStart = 20.dp),
        color = colors.surfaceContainerLow,
        contentColor = colors.onSurface,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Surface(
                shape = MaterialShapes.Cookie6Sided.toShape(),
                color = colors.tertiaryContainer,
                contentColor = colors.onTertiaryContainer,
            ) {
                Box(Modifier.size(56.dp), contentAlignment = Alignment.Center) {
                    Icon(
                        painter = painterResource(R.drawable.ic_hourglass_filled_vector),
                        contentDescription = null,
                        modifier = Modifier.size(28.dp),
                    )
                }
            }
            Text(
                text = stringResource(R.string.no_timers_found),
                style = MaterialTheme.typography.titleMediumEmphasized,
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = onAdd,
                colors = ButtonDefaults.buttonColors(
                    containerColor = colors.tertiary,
                    contentColor = colors.onTertiary,
                ),
            ) {
                Icon(
                    painter = painterResource(CommonsR.drawable.ic_plus_vector),
                    contentDescription = null,
                    modifier = Modifier.padding(end = 8.dp).size(18.dp),
                )
                Text(stringResource(R.string.add_timer))
            }
        }
    }
}
