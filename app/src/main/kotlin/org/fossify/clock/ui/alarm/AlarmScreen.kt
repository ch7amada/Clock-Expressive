package org.fossify.clock.ui.alarm

import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt
import org.fossify.clock.R
import org.fossify.clock.ui.components.ClockSwitch
import org.fossify.clock.ui.components.ColorConverter
import org.fossify.clock.ui.components.ConnectedRow
import org.fossify.clock.ui.components.DragHandle
import org.fossify.clock.ui.components.EmptyList
import org.fossify.clock.ui.components.ListScreen
import org.fossify.clock.ui.components.TimeText
import org.fossify.clock.ui.components.itemMotion
import org.fossify.clock.ui.components.numerals
import org.fossify.clock.ui.components.springState
import org.fossify.clock.ui.components.step
import org.fossify.clock.ui.components.supportingContentColor
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState
import org.fossify.commons.R as CommonsR

@Immutable
internal data class AlarmListItem(
    val id: Int,
    val time: String,
    val days: String,
    val label: String,
    val enabled: Boolean,
    val isNext: Boolean,
)

@Composable
internal fun AlarmScreen(
    alarms: List<AlarmListItem>?,
    selectedIds: Set<Int>,
    onAdd: () -> Unit,
    onClick: (Int) -> Unit,
    onLongClick: (Int) -> Unit,
    onToggle: (Int, Boolean) -> Unit,
    onMove: (Int, Int) -> Unit,
    onDelete: () -> Unit,
    onClearSelection: () -> Unit,
) {
    val items = alarms.orEmpty()
    val selecting = selectedIds.isNotEmpty()
    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val reorderState = rememberReorderableLazyListState(listState) { from, to ->
        onMove(from.key as Int, to.key as Int)
        haptics.step()
    }
    ListScreen(
        listState = listState,
        selectedCount = selectedIds.size,
        empty = alarms?.isEmpty() == true,
        addLabel = stringResource(R.string.add_alarm),
        onAdd = onAdd,
        onDelete = onDelete,
        onClearSelection = onClearSelection,
    ) { contentPadding ->
        if (alarms?.isEmpty() == true) {
            EmptyList(
                icon = R.drawable.ic_alarm_vector,
                text = stringResource(R.string.no_alarms_found),
                modifier = Modifier.align(Alignment.Center),
            )
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            contentPadding = contentPadding,
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            itemsIndexed(items, key = { _, alarm -> alarm.id }) { index, alarm ->
                ReorderableItem(
                    state = reorderState,
                    key = alarm.id,
                    animateItemModifier = itemMotion(),
                ) { isDragging ->
                    ConnectedRow(
                        index = index,
                        count = items.size,
                        selecting = selecting,
                        selected = alarm.id in selectedIds,
                        onClick = { onClick(alarm.id) },
                        onLongClick = { onLongClick(alarm.id) },
                        dragging = isDragging,
                        minHeight = 96.dp,
                        containerColor = with(MaterialTheme.colorScheme) {
                            when {
                                alarm.isNext -> primaryContainer
                                alarm.enabled -> surfaceContainerHigh
                                else -> surfaceContainerLow
                            }
                        },
                    ) {
                        AlarmContent(alarm)
                        if (selecting) {
                            DragHandle(alarm.id, items.first().id, items.last().id, onMove)
                        } else {
                            val description = "${stringResource(CommonsR.string.alarm)} ${alarm.time}"
                            ClockSwitch(
                                checked = alarm.enabled,
                                onCheckedChange = { onToggle(alarm.id, it) },
                                modifier = Modifier.semantics { contentDescription = description },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RowScope.AlarmContent(alarm: AlarmListItem) {
    val supporting = supportingContentColor()
    val motion = MaterialTheme.motionScheme
    val color by springState(
        target = if (alarm.enabled) LocalContentColor.current else supporting,
        converter = ColorConverter,
        spec = motion.defaultEffectsSpec(),
    )
    val weight by springState(
        target = if (alarm.enabled) FontWeight.Medium.weight else FontWeight.Light.weight,
        converter = Int.VectorConverter,
        spec = motion.defaultEffectsSpec(),
    )
    // The system font has a face for every hundredth weight; stopping only at those lays the text out twice.
    val fontWeight by remember { derivedStateOf { FontWeight((weight / 100f).roundToInt() * 100) } }
    Column(
        modifier = Modifier.weight(1f).padding(end = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TimeText(
            time = alarm.time,
            style = MaterialTheme.typography.displayMedium
                .numerals(52.sp, fontWeight),
            color = color,
        )
        CompositionLocalProvider(LocalContentColor provides supporting) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (alarm.isNext) {
                    // Sized with the text and centred on its first line.
                    val lineHeight = with(LocalDensity.current) { 24.sp.toDp() }
                    Icon(
                        painter = painterResource(R.drawable.ic_alarm_filled_vector),
                        contentDescription = stringResource(R.string.upcoming_alarm),
                        modifier = Modifier.size(width = lineHeight * 0.7f, height = lineHeight),
                    )
                }
                Text(
                    text = listOf(alarm.label, alarm.days).filter { it.isNotEmpty() }.joinToString(" · "),
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
