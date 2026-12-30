package org.fossify.clock.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.util.lerp

private const val VIEWPORT = 960f

// The skeletons of ic_play_vector, cut in two, and ic_pause_vector. A round stroke gives them their outline.
private const val PLAY_RADIUS = 40f
private const val PAUSE_RADIUS = 80f
@Suppress("MagicNumber")
private val PlayHalves = listOf(
    listOf(Offset(360f, 273f), Offset(522f, 376f), Offset(522f, 584f), Offset(360f, 687f)),
    listOf(Offset(522f, 376f), Offset(685f, 480f), Offset(685f, 480f), Offset(522f, 584f)),
)

@Suppress("MagicNumber")
private val PauseBars = listOf(320f, 640f).map { x ->
    listOf(Offset(x, 280f), Offset(x, 280f), Offset(x, 680f), Offset(x, 680f))
}

/** The play triangle splits into the two bars of the pause icon while [running]. */
@Composable
internal fun PlayPauseIcon(running: Boolean, size: Dp) {
    val color = LocalContentColor.current
    val path = remember { Path() }
    val progress = animateFloatAsState(
        targetValue = if (running) 1f else 0f,
        animationSpec = MaterialTheme.motionScheme.fastSpatialSpec(),
        label = "Play pause icon",
    )
    // The halves overlap, so a translucent colour applies to the finished icon. That is kept between frames, because
    // paths this complex cost the GPU a render pass of their own whenever they are drawn.
    val layer = Modifier.graphicsLayer {
        alpha = color.alpha
        compositingStrategy = CompositingStrategy.Offscreen
    }
    Canvas(Modifier.size(size).then(layer)) {
        val fraction = progress.value.coerceIn(0f, 1f)
        path.rewind()
        PlayHalves.zip(PauseBars) { half, bar ->
            half.zip(bar) { from, to -> lerp(from, to, fraction) }.forEachIndexed { index, point ->
                if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
            }
            path.close()
        }
        val opaque = color.copy(alpha = 1f)
        val outline = Stroke(
            width = 2 * lerp(PLAY_RADIUS, PAUSE_RADIUS, fraction),
            cap = StrokeCap.Round,
            join = StrokeJoin.Round,
        )
        scale(this.size.width / VIEWPORT, pivot = Offset.Zero) {
            drawPath(path, opaque)
            drawPath(path, opaque, style = outline)
        }
    }
}
