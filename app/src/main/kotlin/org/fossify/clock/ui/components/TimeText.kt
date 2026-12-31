package org.fossify.clock.ui.components

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.layout.layout
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import kotlin.math.roundToInt
import org.fossify.clock.ui.theme.tabular

private const val DIGIT_ASCENT = 0.78f
private const val DIGIT_DESCENT = 0.06f

/** The one numeral style for times: system family and tabular digits. Draw it with [Digits] or [TimeText]. */
internal fun TextStyle.numerals(fontSize: TextUnit, fontWeight: FontWeight = FontWeight.Normal): TextStyle =
    tabular().copy(fontSize = fontSize, fontWeight = fontWeight, lineHeight = TextUnit.Unspecified)

/**
 * Trims the line box to the digits, which have no accents or descenders. A smaller line height cannot do this:
 * Compose never lets a single line get shorter than the font's own ascent and descent.
 */
private fun Modifier.trimToDigits(fontSize: TextUnit): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    val baseline = (fontSize.toPx() * DIGIT_ASCENT).roundToInt()
    val height = baseline + (fontSize.toPx() * DIGIT_DESCENT).roundToInt()
    layout(placeable.width, height, mapOf(FirstBaseline to baseline, LastBaseline to baseline)) {
        placeable.place(0, baseline - placeable[FirstBaseline])
    }
}

/**
 * Lays the content out at its natural size and scales it down only when it does not fit.
 * Unlike auto-sized text, a ticking value is laid out once per change instead of once per size tried.
 *
 * @param ticking whether it changes so often that drawing it should not draw what is around it again. That takes a
 * layer, which the rows of a list do without as long as they fit.
 */
internal fun Modifier.scaleToFit(ticking: Boolean = true): Modifier = this then ScaleToFitElement(ticking)

private data class ScaleToFitElement(val ticking: Boolean) : ModifierNodeElement<ScaleToFitNode>() {
    override fun create() = ScaleToFitNode(ticking)
    override fun update(node: ScaleToFitNode) {
        node.ticking = ticking
    }
    override fun InspectorInfo.inspectableProperties() {
        name = "scaleToFit"
    }
}

private class ScaleToFitNode(var ticking: Boolean) : Modifier.Node(), LayoutModifierNode {
    private var scale by mutableFloatStateOf(1f)

    // One instance for all placements: a new one would redraw the layer, and with it a second frame, on every tick.
    private val layer: GraphicsLayerScope.() -> Unit = {
        scaleX = scale
        scaleY = scale
        transformOrigin = TransformOrigin(0f, 0f)
    }

    override fun MeasureScope.measure(measurable: Measurable, constraints: Constraints): MeasureResult {
        val placeable = measurable.measure(Constraints())
        val fit = minOf(
            1f,
            constraints.maxWidth.toFloat() / placeable.width.coerceAtLeast(1),
            constraints.maxHeight.toFloat() / placeable.height.coerceAtLeast(1),
        )
        scale = fit
        fun scaled(value: Int) = (value * fit).roundToInt()
        val lines = listOf<AlignmentLine>(FirstBaseline, LastBaseline)
            .filter { placeable[it] >= 0 }
            .associateWith { scaled(placeable[it]) }
        return layout(scaled(placeable.width), scaled(placeable.height), lines) {
            if (ticking || fit < 1f) placeable.placeWithLayer(0, 0, layerBlock = layer) else placeable.place(0, 0)
        }
    }
}

/** A formatted time whose AM/PM marker, if any, is smaller than the digits. */
@Composable
internal fun TimeText(
    time: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
) {
    val split = time.indexOf(' ')
    if (split < 0) {
        Digits(time, style, modifier.scaleToFit(ticking = false), color)
        return
    }
    Digits(
        text = buildAnnotatedString {
            append(time.substring(0, split))
            withStyle(SpanStyle(fontSize = 0.45.em)) { append(time.substring(split)) }
        },
        modifier = modifier.scaleToFit(ticking = false),
        style = style,
        color = color,
    )
}

/** One unbroken line of digits, as tall as the digits themselves. */
@Composable
internal fun Digits(
    text: AnnotatedString,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
) = Text(
    text = text,
    modifier = modifier.trimToDigits(style.fontSize),
    color = color,
    style = style.forDigits(text),
    maxLines = 1,
    softWrap = false,
)

/** The same without styles inside of [text], which is laid out with less work. */
@Composable
internal fun Digits(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
) = Text(
    text = text,
    modifier = modifier.trimToDigits(style.fontSize),
    color = color,
    style = style.forDigits(text),
    maxLines = 1,
    softWrap = false,
)

private fun TextStyle.forDigits(text: CharSequence) = copy(
    // Tracking applies to Latin digits only: Arabic-script runs are measured without it but wrapped with it.
    letterSpacing = if (text.none { it > '\u0590' }) (-0.03).em else 0.em,
    textDirection = if (text.any { it.isLetter() }) TextDirection.Content else TextDirection.Ltr,
)
