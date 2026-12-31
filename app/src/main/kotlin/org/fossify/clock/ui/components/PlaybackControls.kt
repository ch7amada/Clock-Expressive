package org.fossify.clock.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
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
    interactionSource: MutableInteractionSource,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    val pressed by interactionSource.collectIsPressedAsState()
    val colorSpec = MaterialTheme.motionScheme.fastEffectsSpec<Color>()
    val drawnColor by animateColorAsState(containerColor, colorSpec, label = "Play button color")
    val iconColor by animateColorAsState(contentColorFor(containerColor), colorSpec, label = "Play icon color")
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
        shape = controlShape(height, pressed, active = running),
        modifier = modifier.semantics { contentDescription = description },
        enabled = enabled,
        colors = steadyColors(drawnColor, iconColor),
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
    description: String,
    height: Dp,
    enabled: Boolean,
    containerColor: Color,
    contentColor: Color,
    interactionSource: MutableInteractionSource,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val haptics = LocalHapticFeedback.current
    Button(
        onClick = {
            haptics.tap()
            onClick()
        },
        shapes = ButtonDefaults.shapes(CircleShape, pressedShape = RoundedCornerShape(percent = 18)),
        modifier = modifier.semantics { contentDescription = description },
        enabled = enabled,
        colors = steadyColors(containerColor, contentColor),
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
    val description: String,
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
    val startWeight = sideWeight(start)
    val endWeight = sideWeight(end)
    val interactions = remember { List(3) { MutableInteractionSource() } }
    val currentPlayButton = rememberUpdatedState<@Composable (Modifier) -> Unit> {
        PlayPauseButton(
            running = running,
            paused = paused,
            height = height,
            onClick = onToggle,
            modifier = it.fillMaxHeight(),
            enabled = enabled,
            containerColor = toggleColor,
            interactionSource = interactions[1],
        )
    }
    val playButton = remember { movableContentOf<Modifier> { currentPlayButton.value(it) } }
    if (startWeight < MIN_WEIGHT && endWeight < MIN_WEIGHT) {
        Box(modifier.height(height), propagateMinConstraints = true) { playButton(Modifier.fillMaxWidth()) }
        return
    }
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
        side(start, startWeight, interactions[0])
        customItem(
            buttonGroupContent = {
                playButton(Modifier.weight(1f).animateWidth(interactions[1]))
            },
            menuContent = {},
        )
        side(end, endWeight, interactions[2])
    }
}

@Composable
private fun sideWeight(action: SideAction?): Float = animateFloatAsState(
    targetValue = if (action?.visible == true) SIDE_WEIGHT else 0f,
    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
    label = "Side action width",
).value

private fun controlIconSize(height: Dp): Dp = height * ICON_FRACTION
