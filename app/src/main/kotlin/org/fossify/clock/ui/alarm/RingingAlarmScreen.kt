package org.fossify.clock.ui.alarm

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.systemGestureExclusion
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.compose.ui.unit.sp
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.Morph
import kotlin.math.max
import kotlin.math.roundToInt
import org.fossify.clock.R
import org.fossify.clock.ui.components.RowChevron
import org.fossify.clock.ui.components.TimeText
import org.fossify.clock.ui.components.confirm
import org.fossify.clock.ui.components.controlShape
import org.fossify.clock.ui.components.numerals
import org.fossify.commons.R as CommonsR

private const val BREATH_DURATION_MILLIS = 1_600
private const val DISMISS_SLIDE_THRESHOLD = 0.80f
private val ActivationKeys = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

/** @param onSnooze null for a finished timer */
@Composable
fun RingingAlarmScreen(
    key: Any,
    label: String,
    time: String,
    actionsEnabled: Boolean,
    onSnooze: (() -> Unit)?,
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
            val gutter = max(if (maxWidth >= 600.dp) 24.dp else 16.dp, backGestureWidth())

            // Only time and label scroll. However long the label or large the font, the controls stay in reach.
            if (sideBySide) {
                Row(
                    modifier = Modifier
                        .widthIn(max = 880.dp)
                        .fillMaxSize()
                        .padding(horizontal = gutter),
                    horizontalArrangement = Arrangement.spacedBy(28.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RingingAlarmHero(
                        time = time,
                        label = label,
                        breathing = actionsEnabled,
                        isTimer = onSnooze == null,
                        modifier = Modifier
                            .weight(1.1f)
                            .verticalScroll(rememberScrollState())
                            .padding(vertical = 20.dp),
                    )
                    RingingAlarmActions(
                        key = key,
                        enabled = actionsEnabled,
                        onSnooze = onSnooze,
                        onDismiss = onDismiss,
                        compact = true,
                        modifier = Modifier.weight(0.9f),
                    )
                }
            } else {
                val compact = maxHeight < 400.dp
                Column(
                    modifier = Modifier
                        .widthIn(max = 480.dp)
                        .fillMaxSize()
                        .padding(horizontal = gutter),
                ) {
                    Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.Center) {
                        RingingAlarmHero(
                            time = time,
                            label = label,
                            breathing = actionsEnabled,
                            isTimer = onSnooze == null,
                            modifier = Modifier
                                .fillMaxWidth()
                                .verticalScroll(rememberScrollState())
                                .padding(vertical = 24.dp),
                        )
                    }
                    RingingAlarmActions(
                        key = key,
                        enabled = actionsEnabled,
                        onSnooze = onSnooze,
                        onDismiss = onDismiss,
                        compact = compact,
                        modifier = Modifier.padding(top = 16.dp, bottom = 24.dp),
                    )
                }
            }
        }
    }
}

/** How far from the edges a swipe goes back, 0 with navigation buttons. No slide should have to start there. */
@Composable
private fun backGestureWidth(): Dp {
    val insets = WindowInsets.systemGestures
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    return with(density) { max(insets.getLeft(this, direction), insets.getRight(this, direction)).toDp() }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun RingingAlarmHero(
    time: String,
    label: String,
    breathing: Boolean,
    isTimer: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    // Repeating forever needs a fixed duration, so this is the one motion that is not a spring.
    val breath = remember { Animatable(0f) }
    LaunchedEffect(breathing) {
        if (!breathing) return@LaunchedEffect
        breath.animateTo(0f)
        breath.animateTo(1f, infiniteRepeatable(tween(BREATH_DURATION_MILLIS), RepeatMode.Reverse))
    }
    val shapes = remember { Morph(MaterialShapes.Circle, MaterialShapes.Cookie9Sided) }
    val path = remember { Path() }
    val matrix = remember { Matrix() }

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
                matrix.reset()
                matrix.scale(extent, extent)
                path.transform(matrix)
                translate((size.width - extent) / 2, (size.height - extent) / 2) {
                    drawPath(path, colors.tertiaryContainer)
                }
            },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(
                    if (isTimer) R.drawable.ic_hourglass_filled_vector else R.drawable.ic_alarm_filled_vector,
                ),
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
    key: Any,
    enabled: Boolean,
    onSnooze: (() -> Unit)?,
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
        if (onSnooze != null) {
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
        }

        SlideToDismissBar(
            key = key,
            enabled = enabled,
            compact = compact,
            icon = if (onSnooze == null) CommonsR.drawable.ic_cross_vector else R.drawable.ic_alarm_off_vector,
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
    key: Any,
    enabled: Boolean,
    compact: Boolean,
    @DrawableRes icon: Int,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = MaterialTheme.colorScheme
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val dismissLabel = stringResource(CommonsR.string.dismiss)
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()

    val trackHeight = if (compact) 64.dp else 72.dp
    val trackPadding = 6.dp
    val thumbSize = trackHeight - trackPadding * 2

    fun dismiss(): Boolean {
        if (!enabled) return false
        haptics.confirm()
        onDismiss()
        return true
    }

    Surface(
        modifier = modifier
            .height(trackHeight)
            .systemGestureExclusion()
            .focusable(enabled = enabled, interactionSource = interactionSource)
            .onKeyEvent { it.type == KeyEventType.KeyUp && it.key in ActivationKeys && dismiss() }
            // One named button. Merging instead would leave it nameless next to a copy of its label.
            .clearAndSetSemantics {
                contentDescription = dismissLabel
                role = Role.Button
                onClick(label = dismissLabel) { dismiss() }
            },
        shape = CircleShape,
        color = colors.surfaceContainerHigh,
        contentColor = colors.onSurface,
        border = if (focused) BorderStroke(3.dp, colors.secondary) else null,
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val travel = with(density) { (maxWidth - trackHeight).toPx() }.coerceAtLeast(1f)
            val threshold = travel * DISMISS_SLIDE_THRESHOLD
            val fillColor = colors.tertiaryContainer
            val springSpec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
            var offset by remember(key) { mutableFloatStateOf(0f) }
            val sliding by remember(key) { derivedStateOf { offset > 0f } }
            val dragState = rememberDraggableState { delta ->
                val previous = offset
                offset = (previous + delta).coerceIn(0f, travel)
                if (previous < threshold && offset >= threshold) {
                    haptics.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
                }
            }

            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .drawBehind {
                        if (offset > 0f) {
                            val width = size.height + offset
                            drawRoundRect(
                                color = fillColor,
                                topLeft = Offset(if (isRtl) size.width - width else 0f, 0f),
                                size = Size(width, size.height),
                                cornerRadius = CornerRadius(size.height / 2f),
                            )
                        }
                    }
                    .draggable(
                        state = dragState,
                        orientation = Orientation.Horizontal,
                        enabled = enabled,
                        reverseDirection = isRtl,
                        onDragStopped = {
                            if (offset >= threshold) dismiss()
                            // Springs back even then: if the alarm still rings, the control has to be usable.
                            dragState.drag {
                                animate(offset, 0f, animationSpec = springSpec) { value, _ -> dragBy(value - offset) }
                            }
                        },
                    ),
            ) {
                Row(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = thumbSize + trackPadding * 2)
                        .graphicsLayer {
                            alpha = (1f - offset / threshold).coerceIn(0f, 1f)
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
                        .offset { IntOffset(offset.roundToInt(), 0) }
                        .size(thumbSize),
                    shape = controlShape(thumbSize, pressed = false, active = sliding),
                    color = colors.tertiary,
                    contentColor = colors.onTertiary,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            painter = painterResource(icon),
                            contentDescription = null,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                }
            }
        }
    }
}
