package org.fossify.clock.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumExtendedFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.fossify.commons.R as CommonsR

private val MaxContentWidth = 840.dp

/**
 * The shared frame of the Clock, Alarm and Timer tabs: a selection bar on top, the list, and one add button.
 * The add button spells out its label while [empty] because it is then the only thing to do.
 */
@Composable
internal fun ListScreen(
    selectedCount: Int,
    empty: Boolean,
    addLabel: String,
    onAdd: () -> Unit,
    onDelete: () -> Unit,
    onClearSelection: () -> Unit,
    content: @Composable BoxScope.(contentPadding: PaddingValues) -> Unit,
) {
    val selecting = selectedCount > 0
    val motion = MaterialTheme.motionScheme
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column {
            AnimatedVisibility(
                visible = selecting,
                enter = expandVertically(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                exit = shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
            ) {
                SelectionBar(count = selectedCount, onClose = onClearSelection, onDelete = onDelete)
            }
            BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                val gutter = if (maxWidth < 600.dp) 16.dp else 24.dp
                val side = maxOf(gutter, (maxWidth - MaxContentWidth) / 2)
                // On a short window the button would sit on top of most rows, so they make room beside it instead.
                val besideButton = maxHeight < 400.dp && maxWidth >= 480.dp
                content(
                    PaddingValues(
                        start = side,
                        top = 8.dp,
                        end = if (besideButton && !selecting) maxOf(side, gutter + 96.dp) else side,
                        bottom = if (besideButton || selecting) 16.dp else 112.dp,
                    ),
                )
                // Qualified: inside a Column's scope the unqualified name resolves to the ColumnScope overload.
                androidx.compose.animation.AnimatedVisibility(
                    visible = !selecting,
                    modifier = Modifier.align(Alignment.BottomEnd).padding(horizontal = gutter, vertical = 16.dp),
                    enter = scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                    exit = scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                ) {
                    MediumExtendedFloatingActionButton(
                        text = { Text(addLabel, maxLines = 1) },
                        icon = {
                            Icon(
                                painter = painterResource(CommonsR.drawable.ic_plus_vector),
                                contentDescription = null,
                                modifier = Modifier.size(FloatingActionButtonDefaults.MediumIconSize),
                            )
                        },
                        onClick = onAdd,
                        modifier = Modifier.semantics { contentDescription = addLabel },
                        expanded = empty && LocalDensity.current.fontScale < 1.3f,
                    )
                }
            }
        }
    }
}

@Composable
internal fun EmptyList(icon: Int, text: String, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val color = MaterialTheme.colorScheme.onSurfaceVariant
        Icon(painterResource(icon), contentDescription = null, modifier = Modifier.size(48.dp), tint = color)
        Text(text, style = MaterialTheme.typography.titleMedium, color = color, textAlign = TextAlign.Center)
    }
}
