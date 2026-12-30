package org.fossify.clock.ui.alarm

import android.animation.ValueAnimator
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toPath
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.Morph
import kotlin.math.roundToInt
import kotlinx.coroutines.launch
import org.fossify.clock.R
import org.fossify.clock.ui.components.RowChevron
import org.fossify.clock.ui.components.TimeText
import org.fossify.clock.ui.components.confirm
import org.fossify.clock.ui.components.controlShape
import org.fossify.clock.ui.components.numerals
import org.fossify.commons.R as CommonsR

private const val BREATH_DURATION_MILLIS = 1_600
private const val DISMISS_SLIDE_THRESHOLD = 0.80f

@Composable
fun RingingAlarmScreen(
    alarmId: Int,
    label: String,
    time: String,
    actionsEnabled: Boolean,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = modifier.fillMaxSize()) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .windowInsetsPadding(WindowInsets.safeDrawing),
            contentAlignment = Alignment.TopCenter,
        ) {
            val sideBySide = maxWidth >= 600.dp && maxWidth > maxHeight
            val gutter = if (maxWidth >= 600.dp) 24.dp else 16.dp
            val viewportHeight = maxHeight

            if (sideBySide) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 880.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = viewportHeight)
                        .padding(horizontal = gutter, vertical = 20.dp),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RingingAlarmHero(
                        time = time,
                        label = label,
                        modifier = Modifier.weight(1.1f),
                    )
                    RingingAlarmActions(
                        alarmId = alarmId,
                        enabled = actionsEnabled,
                        onSnooze = onSnooze,
                        onDismiss = onDismiss,
                        compact = true,
                        modifier = Modifier.weight(0.9f),
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .widthIn(max = 480.dp)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .heightIn(min = viewportHeight)
                        .padding(horizontal = gutter, vertical = 24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.SpaceBetween,
                ) {
                    Spacer(Modifier.height(16.dp))
                    RingingAlarmHero(
                        time = time,
                        label = label,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 24.dp),
                    )
                    RingingAlarmActions(
                        alarmId = alarmId,
                        enabled = actionsEnabled,
                        onSnooze = onSnooze,
                        onDismiss = onDismiss,
                        compact = false,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 16.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RingingAlarmHero(
    time: String,
    label: String,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    // Repeating forever needs a fixed duration, so this is the one motion that is not a spring.
    val breath = rememberInfiniteTransition(label = "Ringing alarm").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(BREATH_DURATION_MILLIS), RepeatMode.Reverse),
        label = "Breath",
    )
    val shapes = remember { Morph(MaterialShapes.Circle, MaterialShapes.Cookie9Sided) }
    val path = remember { Path() }

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            modifier = Modifier.size(80.dp).drawBehind {
                // The shapes fill a unit square.
                val extent = size.minDimension * lerp(0.88f, 1f, breath.value)
                shapes.toPath(breath.value, path)
                path.transform(Matrix().apply { scale(extent, extent) })
                translate((size.width - extent) / 2, (size.height - extent) / 2) {
                    drawPath(path, colors.tertiaryContainer)
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_alarm_filled_vector),
                contentDescription = null,
                modifier = Modifier.size(32.dp),
                tint = colors.onTertiaryContainer,
            )
        }

        TimeText(
            time = time,
            style = MaterialTheme.typography.displayLarge.numerals(104.sp),
            color = colors.onSurface,
            modifier = Modifier.semantics { heading() },
        )

        if (label.isNotBlank()) {
            Text(
                text = label,
                style = MaterialTheme.typography.headlineSmall,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RingingAlarmActions(
    alarmId: Int,
    enabled: Boolean,
    onSnooze: () -> Unit,
    onDismiss: () -> Unit,
    compact: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Button(
            onClick = {
                haptics.confirm()
                onSnooze()
            },
            enabled = enabled,
            shapes = ButtonDefaults.shapes(
                shape = CircleShape,
                pressedShape = MaterialTheme.shapes.large,
            ),
            colors = ButtonDefaults.buttonColors(
                containerColor = colors.primary,
                contentColor = colors.onPrimary,
            ),
            contentPadding = PaddingValues(horizontal = 24.dp, vertical = 18.dp),
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = if (compact) 68.dp else 80.dp),
        ) {
            Icon(
                painter = painterResource(CommonsR.drawable.ic_snooze_vector),
                contentDescription = null,
                modifier = Modifier
                    .padding(end = 12.dp)
                    .size(26.dp),
            )
            Text(
                text = stringResource(CommonsR.string.snooze),
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }

        SlideToDismissBar(
            alarmId = alarmId,
            enabled = enabled,
            compact = compact,
            onDismiss = onDismiss,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/**
 * Deliberate slide-to-dismiss track so a half-asleep tap cannot end an alarm by accident.
 * Exposes a standard click action and keyboard activation for accessibility services and switch access.
 */
@Composable
private fun SlideToDismissBar(
    alarmId: Int,
    enabled: Boolean,
    compact: Boolean,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val scope = rememberCoroutineScope()
    val dismissLabel = stringResource(CommonsR.string.dismiss)

    val trackHeight = if (compact) 64.dp else 72.dp
    val trackPadding = 6.dp
    val thumbSize = trackHeight - trackPadding * 2

    val dragOffset = remember(alarmId) { Animatable(0f) }
    val sliding by remember(dragOffset) { derivedStateOf { dragOffset.value > 0f } }

    LaunchedEffect(alarmId, enabled) {
        if (enabled && dragOffset.value > 0f) {
            dragOffset.snapTo(0f)
        }
    }

    Surface(
        modifier = modifier
            .height(trackHeight)
            .semantics(mergeDescendants = true) {
                contentDescription = dismissLabel
                role = Role.Button
                onClick(label = dismissLabel) {
                    if (enabled) {
                        haptics.confirm()
                        onDismiss()
                        true
                    } else {
                        false
                    }
                }
            }
            .focusable(enabled = enabled)
            .onKeyEvent { keyEvent ->
                val isActivateKey = keyEvent.key == Key.Enter ||
                    keyEvent.key == Key.Spacebar ||
                    keyEvent.key == Key.DirectionCenter
                if (enabled && keyEvent.type == KeyEventType.KeyUp && isActivateKey) {
                    haptics.confirm()
                    onDismiss()
                    true
                } else {
                    false
                }
            },
        shape = CircleShape,
        color = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val trackWidthPx = with(density) { maxWidth.toPx() }
            val thumbSizePx = with(density) { thumbSize.toPx() }
            val paddingPx = with(density) { trackPadding.toPx() }
            val maxDragPx = (trackWidthPx - thumbSizePx - paddingPx * 2f).coerceAtLeast(1f)
            val fillColor = colors.tertiaryContainer
            val springSpec = motion.defaultSpatialSpec<Float>()

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        val current = dragOffset.value
                        if (current > 0f) {
                            val pillWidth = (paddingPx * 2f + thumbSizePx + current).coerceAtMost(size.width)
                            val left = if (isRtl) size.width - pillWidth else 0f
                            val radius = size.height / 2f
                            drawRoundRect(
                                color = fillColor,
                                topLeft = Offset(left, 0f),
                                size = Size(pillWidth, size.height),
                                cornerRadius = CornerRadius(radius, radius),
                            )
                        }
                    }
                    .pointerInput(enabled, maxDragPx, isRtl, alarmId) {
                        if (!enabled) return@pointerInput
                        var dragStartedFromThumb = false
                        var thresholdCrossed = false

                        detectHorizontalDragGestures(
                            onDragStart = { startOffset ->
                                val distanceFromStartEdge = if (isRtl) {
                                    trackWidthPx - startOffset.x
                                } else {
                                    startOffset.x
                                }
                                dragStartedFromThumb = distanceFromStartEdge <= thumbSizePx * 2.2f + paddingPx
                                thresholdCrossed = false
                            },
                            onHorizontalDrag = { change, dragAmount ->
                                if (!dragStartedFromThumb) return@detectHorizontalDragGestures
                                change.consume()
                                val signedDelta = if (isRtl) -dragAmount else dragAmount
                                val next = (dragOffset.value + signedDelta).coerceIn(0f, maxDragPx)
                                val crossedNow = next >= maxDragPx * DISMISS_SLIDE_THRESHOLD
                                if (crossedNow && !thresholdCrossed) {
                                    thresholdCrossed = true
                                    haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                                } else if (!crossedNow) {
                                    thresholdCrossed = false
                                }
                                scope.launch { dragOffset.snapTo(next) }
                            },
                            onDragEnd = {
                                if (!dragStartedFromThumb) return@detectHorizontalDragGestures
                                dragStartedFromThumb = false
                                val committed = dragOffset.value >= maxDragPx * DISMISS_SLIDE_THRESHOLD
                                scope.launch {
                                    if (committed) {
                                        dragOffset.snapTo(maxDragPx)
                                        haptics.confirm()
                                        onDismiss()
                                    } else if (ValueAnimator.areAnimatorsEnabled()) {
                                        dragOffset.animateTo(0f, springSpec)
                                    } else {
                                        dragOffset.snapTo(0f)
                                    }
                                }
                            },
                            onDragCancel = {
                                if (!dragStartedFromThumb) return@detectHorizontalDragGestures
                                dragStartedFromThumb = false
                                scope.launch {
                                    if (ValueAnimator.areAnimatorsEnabled()) {
                                        dragOffset.animateTo(0f, springSpec)
                                    } else {
                                        dragOffset.snapTo(0f)
                                    }
                                }
                            },
                        )
                    },
            ) {
                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = thumbSize + trackPadding * 2)
                        .graphicsLayer {
                            val progress = (dragOffset.value / maxDragPx).coerceIn(0f, 1f)
                            alpha = (1f - progress * 1.8f).coerceIn(0f, 1f)
                        },
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = dismissLabel,
                        style = MaterialTheme.typography.titleMedium,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    RowChevron()
                }

                Surface(
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = trackPadding)
                        .offset { IntOffset(dragOffset.value.roundToInt(), 0) }
                        .size(thumbSize),
                    shape = controlShape(thumbSize, pressed = false, active = sliding),
                    color = colors.tertiary,
                    contentColor = colors.onTertiary,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(R.drawable.ic_alarm_off_vector),
                            contentDescription = null,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
            }
        }
    }
}
