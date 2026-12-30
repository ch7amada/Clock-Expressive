package org.fossify.clock.ui.components

import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.text.modifiers.TextAutoSizeLayoutScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.TextUnit

/**
 * Auto size for a time that changes all the time. Finding the size lays the text out several times, which used to be
 * most of the work of a tick. All digits of [style] must have the same width (tnum), so that the size only has to be
 * found again when the number of characters changes.
 */
@Composable
internal fun rememberTickingTextAutoSize(minFontSize: TextUnit, maxFontSize: TextUnit, style: TextStyle): TextAutoSize {
    val density = LocalDensity.current
    return remember(minFontSize, maxFontSize, style, density) {
        TickingTextAutoSize(TextAutoSize.StepBased(minFontSize = minFontSize, maxFontSize = maxFontSize))
    }
}

private class TickingTextAutoSize(private val delegate: TextAutoSize) : TextAutoSize {
    private var constraints: Constraints? = null
    private var length = 0
    private var fontSize = TextUnit.Unspecified

    override fun TextAutoSizeLayoutScope.getFontSize(constraints: Constraints, text: AnnotatedString): TextUnit {
        if (constraints != this@TickingTextAutoSize.constraints || text.length != length) {
            fontSize = with(delegate) { getFontSize(constraints, text) }
            this@TickingTextAutoSize.constraints = constraints
            length = text.length
        }
        return fontSize
    }

    // One instance belongs to one text.
    override fun equals(other: Any?) = this === other
    override fun hashCode() = System.identityHashCode(this)
}
