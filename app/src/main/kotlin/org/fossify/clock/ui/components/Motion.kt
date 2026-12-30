package org.fossify.clock.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationSpec
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.snap
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.foundation.lazy.LazyItemScope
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

// Every spring in the app comes from MaterialTheme.motionScheme. Compose ends all of them at once while the animator
// duration scale is 0, so nothing here has to ask for it.

/** One small piece of content replacing another in the same place. The surroundings take the new size at once. */
internal fun MotionScheme.swap(
    enter: EnterTransition = scaleIn(fastSpatialSpec(), initialScale = 0.8f),
) = ContentTransform(
    targetContentEnter = fadeIn(defaultEffectsSpec()) + enter,
    initialContentExit = fadeOut(fastEffectsSpec()),
    sizeTransform = SizeTransform(clip = false) { _, _ -> snap() },
)

/**
 * Gives an [androidx.compose.animation.AnimatedContent] without a size transform the height of the incoming content in
 * the frame of the change. A size transform, even a snapping one, is a frame late, and so would be the rows below.
 */
@Composable
internal fun AnimatedVisibilityScope.noHeightOnExit(): Modifier {
    val leaving = transition.targetState == EnterExitState.PostExit
    return Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        // A layer of its own, because one without height, as around this, draws nothing but the layers in it.
        layout(placeable.width, if (leaving) 0 else placeable.height) { placeable.placeWithLayer(0, 0) }
    }
}

/** Rows fade in and out and spring to their new place when the list changes. */
@Composable
internal fun LazyItemScope.itemMotion(): Modifier = with(MaterialTheme.motionScheme) {
    Modifier.animateItem(defaultEffectsSpec(), defaultSpatialSpec(), fastEffectsSpec())
}

/** Appears once by growing slightly. Only the drawing is animated, so the content can be used from the first frame. */
@Composable
internal fun Modifier.springIn(animate: Boolean = true): Modifier {
    val motion = MaterialTheme.motionScheme
    val scale = remember { Animatable(if (animate) 0.9f else 1f) }
    val alpha = remember { Animatable(if (animate) 0f else 1f) }
    LaunchedEffect(Unit) {
        launch { scale.animateTo(1f, motion.defaultSpatialSpec()) }
        alpha.animateTo(1f, motion.defaultEffectsSpec())
    }
    return graphicsLayer {
        scaleX = scale.value
        scaleY = scale.value
        this.alpha = alpha.value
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

/**
 * Follows [target] like the `animate*AsState` functions, but without a coroutine and an animation for each of them
 * until the target changes. A list row has several and hardly ever needs one.
 */
@Composable
internal fun <T, V : AnimationVector> springState(
    target: T,
    converter: TwoWayConverter<T, V>,
    spec: AnimationSpec<T>,
): State<T> {
    val scope = rememberCoroutineScope()
    val state = remember { SpringState(target, converter, scope) }
    SideEffect { state.moveTo(target, spec) }
    return state
}

private class SpringState<T, V : AnimationVector>(
    private var target: T,
    private val converter: TwoWayConverter<T, V>,
    private val scope: CoroutineScope,
) : State<T> {
    private val start = target
    private var animation by mutableStateOf<Animatable<T, V>?>(null)

    override val value get() = animation.let { if (it == null) start else it.value }

    fun moveTo(newTarget: T, spec: AnimationSpec<T>) {
        if (newTarget == target) return
        target = newTarget
        val running = animation ?: Animatable(start, converter).also { animation = it }
        scope.launch { running.animateTo(newTarget, spec) }
    }
}

/** Rounded corners that spring to their new radius. */
@Composable
internal fun springCornerShape(top: Dp, bottom: Dp = top, height: SpringHeight? = null): Shape {
    val spec = MaterialTheme.motionScheme.fastSpatialSpec<Dp>()
    val topCorner = springState(top, Dp.VectorConverter, spec)
    val bottomCorner = springState(bottom, Dp.VectorConverter, spec)
    return remember(topCorner, bottomCorner, height) { SpringCornerShape(topCorner, bottomCorner, height) }
}

/** The state is read while the outline is drawn, so a moving corner does not recompose what it surrounds. */
private class SpringCornerShape(
    private val top: State<Dp>,
    private val bottom: State<Dp>,
    private val height: SpringHeight?,
) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val drawnSize = if (height == null) size else size.copy(height = height.drawn(size.height))
        // A spring may overshoot to values that a corner cannot have.
        fun radius(corner: Dp) = with(density) { corner.toPx() }.coerceIn(0f, drawnSize.minDimension / 2)
        val topRadius = CornerRadius(radius(top.value))
        val bottomRadius = CornerRadius(radius(bottom.value))
        return Outline.Rounded(RoundRect(drawnSize.toRect(), topRadius, topRadius, bottomRadius, bottomRadius))
    }
}

/**
 * Lets the drawn height of a list row follow its real height with the same spring that [itemMotion] gives to the rows
 * below it. The layout changes only once and the rows stay attached to the moving edge.
 */
@Stable
internal class SpringHeight(private val scope: CoroutineScope, private val spec: AnimationSpec<Float>) {
    private var measured = Float.NaN
    private var spring by mutableStateOf<Animatable<Float, *>?>(null)

    /** The height to draw instead of [actual], which it is as long as the row has kept its size. */
    fun drawn(actual: Float) = spring?.value ?: actual

    val modifier = Modifier.layout { measurable, constraints ->
        val placeable = measurable.measure(constraints)
        val before = measured
        measured = placeable.height.toFloat()
        if (!before.isNaN() && before != measured) follow(before, measured)
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }

    // Measuring only starts the spring. It must not run again for each of its steps.
    private fun follow(from: Float, to: Float) = Snapshot.withoutReadObservation {
        val height = spring ?: Animatable(from).also { spring = it }
        scope.launch { height.animateTo(to, spec) }
    }
}

/** How round a control of the given [height] is: a pill at rest, squarer while [active], squarest under the finger. */
@Composable
internal fun controlShape(height: Dp, pressed: Boolean, active: Boolean = false): Shape = springCornerShape(
    when {
        pressed -> height * 0.18f
        active -> height * 0.3f
        else -> height / 2
    },
)
