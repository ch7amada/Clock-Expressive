package org.fossify.clock.ui.components

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.layout.AlignmentLine
import androidx.compose.ui.layout.FirstBaseline
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import org.fossify.clock.ui.theme.tabular
import kotlin.math.roundToInt

/** The one numeral style for times: system family, tabular digits and no extra leading. */
internal fun TextStyle.numerals(fontSize: TextUnit, fontWeight: FontWeight = FontWeight.Normal): TextStyle =
    tabular().copy(
        fontSize = fontSize,
        fontWeight = fontWeight,
        letterSpacing = (-0.03).em,
        lineHeight = 1.em,
        lineHeightStyle = LineHeightStyle(LineHeightStyle.Alignment.Center, LineHeightStyle.Trim.None),
    )

/**
 * Lays the content out at its natural size and scales it down only when it does not fit.
 * Unlike auto-sized text, a ticking value is laid out once per change instead of once per size tried.
 */
internal fun Modifier.scaleToFit(): Modifier = layout { measurable, constraints ->
    val placeable = measurable.measure(Constraints())
    val scale = minOf(
        1f,
        constraints.maxWidth.toFloat() / placeable.width.coerceAtLeast(1),
        constraints.maxHeight.toFloat() / placeable.height.coerceAtLeast(1),
    )
    fun scaled(value: Int) = (value * scale).roundToInt()
    val lines = listOf<AlignmentLine>(FirstBaseline, LastBaseline)
        .filter { placeable[it] >= 0 }
        .associateWith { scaled(placeable[it]) }
    layout(scaled(placeable.width), scaled(placeable.height), lines) {
        placeable.placeWithLayer(0, 0) {
            scaleX = scale
            scaleY = scale
            transformOrigin = TransformOrigin(0f, 0f)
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
    val locale = LocalLocale.current.platformLocale
    Text(
        text = buildAnnotatedString {
            append(time.substringBefore(' '))
            val period = time.substringAfter(' ', missingDelimiterValue = "")
            if (period.isNotEmpty()) {
                withStyle(SpanStyle(fontSize = 0.45.em, letterSpacing = 0.em)) {
                    append(" ${period.uppercase(locale)}")
                }
            }
        },
        modifier = modifier.scaleToFit(),
        color = color,
        style = style,
        maxLines = 1,
        softWrap = false,
    )
}
