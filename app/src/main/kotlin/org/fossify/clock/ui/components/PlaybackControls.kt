package org.fossify.clock.ui.components

import androidx.compose.animation.VectorConverter
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.fossify.clock.R

private const val ICON_FRACTION = 0.45f
private const val SIDE_WEIGHT = 0.6f
private const val MIN_WEIGHT = 0.02f

/** A pill that settles into a rounded square while running. */
@Composable
private fun PlayPauseButton(
    running: Boolean,
    paused: Boolean,
    height: Dp,
    enabled: Boolean,
    containerColor: Color,
    interactionSource: PressSource,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val colorSpec = MaterialTheme.motionScheme.fastEffectsSpec<Color>()
    val drawnColor by springAsState(containerColor, Color.VectorConverter(containerColor.colorSpace), colorSpec)
    val contentColor = contentColorFor(containerColor)
    val iconColor by springAsState(contentColor, Color.VectorConverter(contentColor.colorSpace), colorSpec)
    val description = stringResource(
        when {
            running -> R.string.stopwatch_pause
            paused -> R.string.stopwatch_resume
            else -> R.string.stopwatch_start
        },
    )
    Button(
        onClick = {
            if (running) haptics.tap() else haptics.confirm()
            onClick()
        },
        shape = controlShape(height, interactionSource.pressed, active = running),
        modifier = modifier.semantics { contentDescription = description },
        enabled = enabled,
        colors = steadyColors(drawnColor, iconColor),
        elevation = null, // Flat in every state, so nothing has to wait for a change of it.
        contentPadding = PaddingValues(0.dp),
        interactionSource = interactionSource,
    ) {
        PlayPauseIcon(running, controlIconSize(height))
    }
}

/** A quieter icon action beside [PlayPauseButton]. */
@Composable
private fun SideActionButton(
    icon: Int,
    description: Int,
    height: Dp,
    enabled: Boolean,
    containerColor: Color,
    contentColor: Color,
    interactionSource: MutableInteractionSource,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val text = stringResource(description)
    Button(
        onClick = {
            haptics.tap()
            onClick()
        },
        shapes = ButtonDefaults.shapes(CircleShape, pressedShape = RoundedCornerShape(percent = 18)),
        modifier = modifier.semantics { contentDescription = text },
        enabled = enabled,
        colors = steadyColors(containerColor, contentColor),
        elevation = null,
        contentPadding = PaddingValues(0.dp),
        interactionSource = interactionSource,
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(controlIconSize(height)))
    }
}

/** Controls are disabled only for the moment an action or a transition takes, which must not flash as a grey button. */
@Composable
private fun steadyColors(container: Color, content: Color) =
    ButtonDefaults.buttonColors(container, content, disabledContainerColor = container, disabledContentColor = content)

/** An action next to the play button; it takes no space while not [visible]. */
@Immutable
internal data class SideAction(
    val icon: Int,
    val description: Int,
    val visible: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * The button group shared by the stopwatch and every timer. The play button gives up width as its neighbours appear,
 * and a pressed button takes some from the others. Without neighbours it needs no group, which every idle timer in a
 * list would pay for. The button keeps its state while it moves into the group or out of it.
 */
@Composable
internal fun PlaybackControls(
    running: Boolean,
    paused: Boolean,
    height: Dp,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
    start: SideAction? = null,
    end: SideAction? = null,
    enabled: Boolean = true,
    toggleColor: Color = MaterialTheme.colorScheme.primary,
    sideColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    sideContentColor: Color = contentColorFor(sideColor),
) {
    val startWeight = if (start == null) 0f else sideWeight(start.visible)
    val endWeight = if (end == null) 0f else sideWeight(end.visible)
    val playInteraction = remember { PressSource() }
    val currentPlayButton = rememberUpdatedState<@Composable (Modifier) -> Unit> {
        PlayPauseButton(
            running = running,
            paused = paused,
            height = height,
            onClick = onToggle,
            modifier = it.fillMaxHeight(),
            enabled = enabled,
            containerColor = toggleColor,
            interactionSource = playInteraction,
        )
    }
    val playButton = remember { movableContentOf<Modifier> { currentPlayButton.value(it) } }
    if (startWeight < MIN_WEIGHT && endWeight < MIN_WEIGHT) {
        Box(modifier.height(height), propagateMinConstraints = true) { playButton(Modifier.fillMaxWidth()) }
        return
    }
    val sideInteractions = remember { List(2) { MutableInteractionSource() } }
    ButtonGroup(
        overflowIndicator = {},
        modifier = modifier.height(height),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        fun side(action: SideAction?, weight: Float, interaction: MutableInteractionSource) {
            if (action == null || weight < MIN_WEIGHT) return
            customItem(
                buttonGroupContent = {
                    SideActionButton(
                        icon = action.icon,
                        description = action.description,
                        height = height,
                        onClick = action.onClick,
                        modifier = Modifier
                            .weight(weight)
                            .fillMaxHeight()
                            .animateWidth(interaction)
                            .graphicsLayer { alpha = (weight / SIDE_WEIGHT).coerceIn(0f, 1f) },
                        enabled = enabled && action.visible,
                        containerColor = sideColor,
                        contentColor = sideContentColor,
                        interactionSource = interaction,
                    )
                },
                menuContent = {},
            )
        }
        side(start, startWeight, sideInteractions[0])
        customItem(
            buttonGroupContent = {
                playButton(Modifier.weight(1f).animateWidth(playInteraction))
            },
            menuContent = {},
        )
        side(end, endWeight, sideInteractions[1])
    }
}

@Composable
private fun sideWeight(visible: Boolean): Float = springAsState(
    target = if (visible) SIDE_WEIGHT else 0f,
    converter = Float.VectorConverter,
    spec = MaterialTheme.motionScheme.fastSpatialSpec(),
).value

private fun controlIconSize(height: Dp): Dp = height * ICON_FRACTION
