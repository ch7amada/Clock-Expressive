package org.fossify.clock.ui.components

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import org.fossify.clock.R
import org.fossify.commons.R as CommonsR

private const val ICON_FRACTION = 0.45f

/** The primary control of Stopwatch and Timer: a pill that settles into a rounded square while running. */
@Composable
internal fun PlayPauseButton(
    running: Boolean,
    paused: Boolean,
    height: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.primary,
    interactionSource: MutableInteractionSource? = null,
) {
    val corner by animateDpAsState(
        targetValue = if (running) height * 0.3f else height / 2,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Play pause corner",
    )
    val description = stringResource(
        when {
            running -> R.string.stopwatch_pause
            paused -> R.string.stopwatch_resume
            else -> R.string.stopwatch_start
        },
    )
    Button(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(
            shape = RoundedCornerShape(corner.coerceAtLeast(0.dp)),
            pressedShape = RoundedCornerShape(height * 0.18f),
        ),
        modifier = modifier.semantics { contentDescription = description },
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor, contentColorFor(containerColor)),
        contentPadding = PaddingValues(0.dp),
        interactionSource = interactionSource,
    ) {
        Icon(
            painter = painterResource(
                if (running) CommonsR.drawable.ic_pause_vector else CommonsR.drawable.ic_play_vector,
            ),
            contentDescription = null,
            modifier = Modifier.size(controlIconSize(height)),
        )
    }
}

/** A quieter icon action beside [PlayPauseButton]. */
@Composable
internal fun SideActionButton(
    icon: Int,
    description: String,
    height: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    containerColor: Color = MaterialTheme.colorScheme.secondaryContainer,
    contentColor: Color = contentColorFor(containerColor),
    interactionSource: MutableInteractionSource? = null,
) {
    Button(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(
            shape = RoundedCornerShape(height / 2),
            pressedShape = RoundedCornerShape(height * 0.18f),
        ),
        modifier = modifier.semantics { contentDescription = description },
        enabled = enabled,
        colors = ButtonDefaults.buttonColors(containerColor, contentColor),
        contentPadding = PaddingValues(0.dp),
        interactionSource = interactionSource,
    ) {
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(controlIconSize(height)))
    }
}

/** An action next to the play button; it takes no space while not [visible]. */
@Immutable
internal data class SideAction(
    val icon: Int,
    val description: String,
    val visible: Boolean = true,
    val onClick: () -> Unit,
)

/**
 * The large button group shared by the stopwatch and the hero timer. The play button keeps the middle and gives up
 * width as its neighbours appear, so it stays under the thumb in every state.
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
    ButtonGroup(
        overflowIndicator = {},
        modifier = modifier.height(height),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        fun side(action: SideAction?, weight: Float, interaction: MutableInteractionSource) {
            if (action == null || weight < 0.02f) return
            customItem(
                buttonGroupContent = {
                    SideActionButton(
                        icon = action.icon,
                        description = action.description,
                        height = height,
                        onClick = action.onClick,
                        modifier = Modifier.weight(weight).fillMaxHeight().animateWidth(interaction),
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
                PlayPauseButton(
                    running = running,
                    paused = paused,
                    height = height,
                    onClick = onToggle,
                    modifier = Modifier.weight(1f).fillMaxHeight().animateWidth(interactions[1]),
                    enabled = enabled,
                    containerColor = toggleColor,
                    interactionSource = interactions[1],
                )
            },
            menuContent = {},
        )
        side(end, endWeight, interactions[2])
    }
}

@Composable
private fun sideWeight(action: SideAction?): Float = animateFloatAsState(
    targetValue = if (action?.visible == true) 0.6f else 0f,
    animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
    label = "Side action width",
).value

private fun controlIconSize(height: Dp): Dp = height * ICON_FRACTION
