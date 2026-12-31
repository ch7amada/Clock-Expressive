package org.fossify.clock.ui.components

import android.animation.ValueAnimator
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.interaction.Interaction
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

// Springs come from MaterialTheme.motionScheme. Compose ends them while the animator duration scale is 0, but only in
// the next frame. What would look wrong for that one frame asks ValueAnimator itself.

/** One small piece of content replacing another in the same place. The surroundings take the new size at once. */
internal fun MotionScheme.swap(
    enter: EnterTransition = scaleIn(fastSpatialSpec(), initialScale = 0.8f),
) = ContentTransform(
    targetContentEnter = fadeIn(defaultEffectsSpec()) + enter,
    initialContentExit = fadeOut(fastEffectsSpec()),
    sizeTransform = SizeTransform(clip = false) { _, _ -> snap() },
)

/** Rows fade in and out and spring to their new place when the list changes. */
@Composable
internal fun LazyItemScope.itemMotion(): Modifier = with(MaterialTheme.motionScheme) {
    if (!ValueAnimator.areAnimatorsEnabled()) return Modifier
    Modifier.animateItem(defaultEffectsSpec(), defaultSpatialSpec(), fastEffectsSpec())
}

/**
 * Like `animateValueAsState`, but it starts nothing until [target] changes for the first time. Rows of a list have many
 * values that could spring and hardly ever do, while scrolling composes such rows all the time.
 */
@Composable
internal fun <T, V : AnimationVector> springAsState(
    target: T,
    converter: TwoWayConverter<T, V>,
    spec: FiniteAnimationSpec<T>,
): State<T> {
    val resting = remember { Resting(target) }
    if (!resting.left && resting.value == target) return resting
    resting.left = true
    return springFrom(resting.value, target, converter, spec)
}

private class Resting<T>(override val value: T) : State<T> {
    var left = false
}

/** Springs from [initial] to the first [target] and then to every other one, with the speed it has at that moment. */
@Composable
internal fun <T, V : AnimationVector> springFrom(
    initial: T,
    target: T,
    converter: TwoWayConverter<T, V>,
    spec: FiniteAnimationSpec<T>,
): State<T> {
    val animation = remember { Animatable(initial, converter) }
    val targets = remember { Channel<T>(Channel.CONFLATED) }
    SideEffect { targets.trySend(target) }
    LaunchedEffect(targets) {
        for (next in targets) {
            // Not one after the other: the new spring takes over the speed of the old one.
            launch { if (next != animation.targetValue) animation.animateTo(next, spec) }
        }
    }
    return animation.asState()
}

/** Knows whether it is [pressed] without a coroutine that waits for it in every row of a list. */
@Stable
internal class PressSource : MutableInteractionSource {
    private val source = MutableInteractionSource()
    private val presses = mutableListOf<PressInteraction.Press>()
    override val interactions get() = source.interactions
    var pressed by mutableStateOf(false)
        private set

    override suspend fun emit(interaction: Interaction) {
        track(interaction)
        source.emit(interaction)
    }

    override fun tryEmit(interaction: Interaction): Boolean {
        track(interaction)
        return source.tryEmit(interaction)
    }

    /**
     * For a clickable that gets no interaction source, so that it creates its own one and the [indication] only when it
     * is touched for the first time.
     */
    fun withIndication(indication: IndicationNodeFactory): IndicationNodeFactory = Reporting(indication, this)

    private fun track(interaction: Interaction) {
        when (interaction) {
            is PressInteraction.Press -> presses += interaction
            is PressInteraction.Release -> presses -= interaction.press
            is PressInteraction.Cancel -> presses -= interaction.press
        }
        pressed = presses.isNotEmpty()
    }

    private data class Reporting(
        private val indication: IndicationNodeFactory,
        private val target: PressSource,
    ) : IndicationNodeFactory {
        override fun create(interactionSource: InteractionSource): DelegatableNode = object : DelegatingNode() {
            init {
                delegate(indication.create(interactionSource))
            }

            override fun onAttach() {
                coroutineScope.launch { interactionSource.interactions.collect(target::track) }
            }
        }
    }
}

/** A single bounce at the moment [active] turns true, but not when it already was on arrival. */
@Composable
internal fun Modifier.attentionPulse(active: Boolean): Modifier {
    var activeOnArrival by remember { mutableStateOf(active) }
    if (!active) {
        activeOnArrival = false
        return this
    }
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val scale = remember { Animatable(1f) }
    LaunchedEffect(Unit) {
        if (!activeOnArrival) scale.animateTo(1f, spec, initialVelocity = 5f)
    }
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** How round a control of the given [height] is: a pill at rest, squarer while [active], squarest under the finger. */
@Composable
internal fun controlShape(height: Dp, pressed: Boolean, active: Boolean = false): Shape {
    val corner by springAsState(
        target = when {
            pressed -> height * 0.18f
            active -> height * 0.3f
            else -> height / 2
        },
        converter = Dp.VectorConverter,
        spec = MaterialTheme.motionScheme.fastSpatialSpec(),
    )
    // A spring may overshoot to values that a corner cannot have.
    return RoundedCornerShape(corner.coerceAtLeast(0.dp))
}
