package org.fossify.clock.ui.components

import android.animation.ValueAnimator
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

// Every spring in the app comes from MaterialTheme.motionScheme. Compose ends all of them while the animator duration
// scale is 0, but only in the next frame. What would look wrong for that one frame asks ValueAnimator itself.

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

/** Appears once by growing slightly. The content is readable and usable from the first frame. */
@Composable
internal fun Modifier.springIn(): Modifier {
    if (!ValueAnimator.areAnimatorsEnabled()) return this
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val scale = remember { Animatable(0.9f) }
    LaunchedEffect(Unit) { scale.animateTo(1f, spec) }
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** A single bounce at the moment [active] turns true, but not when it already was on arrival. */
@Composable
internal fun Modifier.attentionPulse(active: Boolean): Modifier {
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val scale = remember { Animatable(1f) }
    var wasActive by remember { mutableStateOf(active) }
    LaunchedEffect(active) {
        if (active && !wasActive) launch { scale.animateTo(1f, spec, initialVelocity = 5f) }
        wasActive = active
    }
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
    }
}

/** How round a control of the given [height] is: a pill at rest, squarer while [active], squarest under the finger. */
@Composable
internal fun controlShape(height: Dp, pressed: Boolean, active: Boolean = false): Shape {
    val corner by animateDpAsState(
        targetValue = when {
            pressed -> height * 0.18f
            active -> height * 0.3f
            else -> height / 2
        },
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Control corner",
    )
    // A spring may overshoot to values that a corner cannot have.
    return RoundedCornerShape(corner.coerceAtLeast(0.dp))
}
