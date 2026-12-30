package org.fossify.clock.ui.timer

import android.animation.ValueAnimator
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.util.lerp

/** Of a whole screen, so that the end of the animation is not a visible step. */
private const val VISIBLE_GROWTH = 0.001f
private const val ARRIVING_SCALE = 0.9f

/**
 * Grows the card of a timer into the hero and back. The list learns the final height at once and moves the other rows
 * with the same spring, so they stay attached to the edge of the card.
 */
internal class HeroGrowth(state: State<Float>) {
    /** 0 for a row in the list, 1 for the hero. */
    val progress by state
    private var rowHeight = 0
    private var heroHeight = 0
    private var hidden = 0

    /** Inside the card, one for each kind of content: gives the card the height to draw, whatever the content needs. */
    val row = Modifier.layout(drawnHeight(isHero = false))
    val hero = Modifier.layout(drawnHeight(isHero = true))

    /** Around the card: gives the list the height that the content needs. */
    val outside = Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        layout(placeable.width, placeable.height + hidden) { placeable.place(0, 0) }
    }

    private fun drawnHeight(isHero: Boolean): MeasureScope.(Measurable, Constraints) -> MeasureResult =
        { measurable, constraints ->
            val placeable = measurable.measure(constraints)
            if (isHero) heroHeight = placeable.height else rowHeight = placeable.height
            val drawn = lerp(rowHeight, heroHeight, progress).coerceAtLeast(0)
            hidden = placeable.height - drawn
            layout(placeable.width, drawn) { placeable.place(0, 0) }
        }
}

@Composable
internal fun rememberHeroGrowth(isHero: Boolean): HeroGrowth {
    val target = if (isHero) 1f else 0f
    val spring = animateFloatAsState(
        targetValue = target,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        visibilityThreshold = VISIBLE_GROWTH,
        label = "Hero timer",
    )
    // Without animations the spring still needs a frame to reach its target, and that frame would be empty.
    val end = rememberUpdatedState(target)
    val progress = if (ValueAnimator.areAnimatorsEnabled()) spring else end
    return remember(progress) { HeroGrowth(progress) }
}

/** The new content of a timer fades in over the card while that grows or shrinks to its size. The old one is gone. */
internal fun GraphicsLayerScope.arrive(fraction: Float) {
    alpha = fraction.coerceIn(0f, 1f)
    scaleX = lerp(ARRIVING_SCALE, 1f, fraction)
    scaleY = scaleX
}
