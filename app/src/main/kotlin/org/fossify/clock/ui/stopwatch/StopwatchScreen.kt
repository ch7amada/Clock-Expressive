package org.fossify.clock.ui.stopwatch

import androidx.annotation.StringRes
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.fossify.clock.R
import org.fossify.clock.extensions.formatStopwatchTime
import org.fossify.clock.helpers.SORT_BY_LAP
import org.fossify.clock.helpers.SORT_BY_LAP_TIME
import org.fossify.clock.helpers.SORT_BY_TOTAL_TIME
import org.fossify.clock.helpers.Stopwatch
import org.fossify.clock.ui.components.Digits
import org.fossify.clock.ui.components.PlaybackControls
import org.fossify.clock.ui.components.SideAction
import org.fossify.clock.ui.components.numerals
import org.fossify.clock.ui.components.scaleToFit
import org.fossify.clock.ui.theme.connectedRowShape
import org.fossify.clock.ui.theme.tabular
import org.fossify.commons.helpers.SORT_DESCENDING
import java.text.NumberFormat
import org.fossify.commons.R as CommonsR

/** Everything about the stopwatch that does not change while it ticks. [laps] holds recorded laps only. */
@Immutable
internal data class StopwatchUiState(
    val status: Stopwatch.State = Stopwatch.State.STOPPED,
    val sorting: Int = 0,
    val laps: List<StopwatchLap> = emptyList(),
)

@Immutable
internal data class StopwatchLap(
    val id: Int,
    val lapTime: Long,
    val totalTime: Long,
)

/** [totalTime] and [currentLapTime] are read only where their text is drawn, so a tick never recomposes the screen. */
@Composable
internal fun StopwatchScreen(
    state: StopwatchUiState,
    totalTime: () -> Long,
    currentLapTime: () -> Long,
    onToggle: () -> Unit,
    onReset: () -> Unit,
    onLap: () -> Unit,
    onSort: (Int) -> Unit,
) {
    val time: @Composable (Modifier) -> Unit = { modifier ->
        StopwatchTime(state.status, totalTime, onToggle, modifier)
    }
    val laps: @Composable (Modifier) -> Unit = { modifier ->
        LapTable(state, totalTime, currentLapTime, onSort, modifier)
    }
    val controls: @Composable (Dp) -> Unit = { height ->
        PlaybackControls(
            running = state.status == Stopwatch.State.RUNNING,
            paused = state.status == Stopwatch.State.PAUSED,
            height = height,
            onToggle = onToggle,
            start = SideAction(
                icon = CommonsR.drawable.ic_restart_alt_vector,
                description = stringResource(R.string.stopwatch_reset),
                visible = state.status != Stopwatch.State.STOPPED,
                onClick = onReset,
            ),
            end = SideAction(
                icon = R.drawable.ic_lap_vector,
                description = stringResource(R.string.lap),
                visible = state.status == Stopwatch.State.RUNNING,
                onClick = onLap,
            ),
            modifier = Modifier.widthIn(max = 480.dp).padding(vertical = 16.dp),
        )
    }
    val lapsWeight by animateFloatAsState(
        targetValue = if (state.laps.isEmpty()) 0f else 1f,
        animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(),
        label = "Lap table",
    )
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints {
            val gutter = if (maxWidth < 600.dp) 16.dp else 24.dp
            val controlsHeight = if (maxHeight < 480.dp) 72.dp else 96.dp
            if (maxWidth >= 480.dp && maxWidth > maxHeight) {
                Row(
                    modifier = Modifier.padding(horizontal = gutter),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                        time(Modifier.weight(1f))
                        controls(controlsHeight)
                    }
                    if (lapsWeight > 0.01f) laps(Modifier.weight(lapsWeight).fillMaxHeight())
                }
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().padding(horizontal = gutter),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    time(Modifier.weight(1f))
                    if (lapsWeight > 0.01f) laps(Modifier.weight(2f * lapsWeight).widthIn(max = 640.dp))
                    controls(controlsHeight)
                }
            }
        }
    }
}

/** The whole area is a second, unmissable start / pause target. */
@Composable
private fun StopwatchTime(
    status: Stopwatch.State,
    time: () -> Long,
    onToggle: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val label = stringResource(
        when (status) {
            Stopwatch.State.STOPPED -> R.string.stopwatch_start
            Stopwatch.State.PAUSED -> R.string.stopwatch_resume
            Stopwatch.State.RUNNING -> R.string.stopwatch_pause
        },
    )
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(MaterialTheme.shapes.extraLarge)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onToggle),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            StopwatchDigits(time, paused = status == Stopwatch.State.PAUSED)
        }
    }
}

@Composable
private fun StopwatchDigits(time: () -> Long, paused: Boolean) {
    val text = time().formatStopwatchTime(useLongerMSFormat = paused)
    val split = text.lastIndexOf('.')
    val style = MaterialTheme.typography.displayLarge
    Row(Modifier.scaleToFit()) {
        Digits(AnnotatedString(text.substring(0, split)), style.numerals(120.sp), Modifier.alignByBaseline())
        // Pausing reveals milliseconds; the digits glide aside instead of jumping.
        Digits(
            text = AnnotatedString(text.substring(split)),
            style = style.numerals(42.sp),
            modifier = Modifier
                .alignByBaseline()
                .animateContentSize(MaterialTheme.motionScheme.fastSpatialSpec()),
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun LapTable(
    state: StopwatchUiState,
    totalTime: () -> Long,
    currentLapTime: () -> Long,
    onSort: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val listState = rememberLazyListState()
    val laps = state.laps
    val best = remember(laps) { laps.minByOrNull { it.lapTime } }
    val worst = remember(laps) { laps.maxByOrNull { it.lapTime } }
    val ranked = best != null && worst != null && best.lapTime < worst.lapTime
    // A new lap is always announced at the top; a rotation or a return to the tab keeps the position.
    var shownLaps by rememberSaveable { mutableIntStateOf(laps.size) }
    LaunchedEffect(laps.size) {
        val added = laps.size > shownLaps
        shownLaps = laps.size
        if (added) listState.animateScrollToItem(0)
    }
    Column(modifier) {
        LapHeader(state.sorting) {
            onSort(it)
            listState.requestScrollToItem(0)
        }
        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(bottom = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (laps.isNotEmpty()) {
                item(key = "current_lap") {
                    LapRow(
                        number = laps.size + 1,
                        shape = connectedRowShape(first = true, last = false),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        LapTime(R.string.stopwatch_lap_time, { currentLapTime().formatStopwatchTime(false) })
                        LapTime(R.string.stopwatch_total_time, { totalTime().formatStopwatchTime(false) })
                    }
                }
            }
            itemsIndexed(laps, key = { _, lap -> lap.id }) { index, lap ->
                val isBest = ranked && lap.id == best.id
                val accent = if (isBest) MaterialTheme.colorScheme.primary else Color.Unspecified
                LapRow(
                    number = lap.id,
                    shape = connectedRowShape(first = false, last = index == laps.lastIndex),
                    modifier = Modifier.animateItem(),
                    marker = when {
                        isBest -> LapMarker("▼", R.string.fastest_lap)
                        ranked && lap.id == worst.id -> LapMarker("▲", R.string.slowest_lap)
                        else -> null
                    },
                    markerColor = accent,
                ) {
                    LapTime(
                        label = R.string.stopwatch_lap_time,
                        text = { lap.lapTime.formatStopwatchTime(false) },
                        color = accent,
                        fontWeight = if (isBest) FontWeight.Bold else FontWeight.Normal,
                    )
                    LapTime(R.string.stopwatch_total_time, { lap.totalTime.formatStopwatchTime(false) })
                }
            }
        }
    }
}

@Composable
private fun LapHeader(sorting: Int, onSort: (Int) -> Unit) {
    Row(Modifier.padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        SortHeader(R.string.lap, SORT_BY_LAP, sorting, TextAlign.Start, onSort)
        SortHeader(R.string.stopwatch_lap_time, SORT_BY_LAP_TIME, sorting, TextAlign.End, onSort)
        SortHeader(R.string.stopwatch_total_time, SORT_BY_TOTAL_TIME, sorting, TextAlign.End, onSort)
    }
}

@Composable
private fun RowScope.SortHeader(label: Int, column: Int, sorting: Int, align: TextAlign, onSort: (Int) -> Unit) {
    val active = sorting and column != 0
    val descending = sorting and SORT_DESCENDING != 0
    val direction = stringResource(if (descending) CommonsR.string.descending else CommonsR.string.ascending)
    val name = stringResource(label)
    // With large text the narrow lap column breaks before its arrow, as the two wider columns break between words.
    val gap = if (column == SORT_BY_LAP && LocalDensity.current.fontScale >= 1.3f) "\n" else "\u00A0"
    val arrow = if (!active) "" else if (descending) "$gap↓" else "$gap↑"
    Box(
        modifier = Modifier
            .weight(if (column == SORT_BY_LAP) 1f else 1.5f)
            .heightIn(min = 48.dp)
            .clip(MaterialTheme.shapes.medium)
            .clickable(role = Role.Button) { onSort(column) }
            .semantics { if (active) stateDescription = direction }
            .padding(start = if (align == TextAlign.Start) 12.dp else 4.dp, end = 12.dp)
            .padding(vertical = 4.dp),
        contentAlignment = if (align == TextAlign.Start) Alignment.CenterStart else Alignment.CenterEnd,
    ) {
        Text(
            text = name + arrow,
            // The arrow is spoken as the state.
            modifier = Modifier
                .clearAndSetSemantics { text = AnnotatedString(name) }
                .then(if (column == SORT_BY_LAP) Modifier.scaleToFit() else Modifier),
            style = MaterialTheme.typography.labelLarge,
            color = with(MaterialTheme.colorScheme) { if (active) primary else onSurfaceVariant },
            textAlign = align,
        )
    }
}

private class LapMarker(val symbol: String, @param:StringRes val description: Int)

/** Read out as one item: the lap, its rank if it has one, and both times with their column names. */
@Composable
private fun LapRow(
    number: Int,
    shape: RoundedCornerShape,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    marker: LapMarker? = null,
    markerColor: Color = Color.Unspecified,
    times: @Composable RowScope.() -> Unit,
) {
    val locale = LocalConfiguration.current.locales[0]
    val numberText = remember(number, locale) { NumberFormat.getIntegerInstance(locale).format(number) }
    val description = listOfNotNull(
        "${stringResource(R.string.lap)} $numberText",
        marker?.let { stringResource(it.description) },
    ).joinToString()
    Surface(
        modifier = modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        shape = shape,
        color = color,
        contentColor = contentColorFor(color),
    ) {
        Row(
            modifier = Modifier.heightIn(min = 56.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.weight(1f)) {
                Row(
                    modifier = Modifier
                        .clearAndSetSemantics { contentDescription = description }
                        .scaleToFit(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(numberText, style = MaterialTheme.typography.titleMedium.tabular())
                    if (marker != null) {
                        Text(marker.symbol, color = markerColor, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
            times()
        }
    }
}

@Composable
private fun RowScope.LapTime(
    @StringRes label: Int,
    text: () -> String,
    color: Color = Color.Unspecified,
    fontWeight: FontWeight = FontWeight.Normal,
) {
    Box(Modifier.weight(1.5f).padding(start = 16.dp), contentAlignment = Alignment.CenterEnd) {
        LapTimeText(stringResource(label), text, color, fontWeight)
    }
}

@Composable
private fun LapTimeText(label: String, text: () -> String, color: Color, fontWeight: FontWeight) {
    val time = text()
    Text(
        text = time,
        modifier = Modifier.semantics { contentDescription = "$label $time" }.scaleToFit(),
        color = color,
        fontWeight = fontWeight,
        style = MaterialTheme.typography.bodyLarge.tabular().copy(letterSpacing = 0.sp),
        softWrap = false,
    )
}
