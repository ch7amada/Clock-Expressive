package org.fossify.clock.ui.clock

import android.icu.text.TimeZoneFormat
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LongState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.TimeZone
import org.fossify.clock.R
import org.fossify.clock.extensions.getFormattedDate
import org.fossify.clock.extensions.getFormattedTime
import org.fossify.clock.models.MyTimeZone
import org.fossify.clock.ui.components.ConnectedRow
import org.fossify.clock.ui.components.Digits
import org.fossify.clock.ui.components.ListScreen
import org.fossify.clock.ui.components.RollingDigits
import org.fossify.clock.ui.components.SelectionMark
import org.fossify.clock.ui.components.TimeText
import org.fossify.clock.ui.components.itemMotion
import org.fossify.clock.ui.components.numerals
import org.fossify.clock.ui.components.scaleToFit
import org.fossify.clock.ui.components.supportingContentColor

@Composable
internal fun ClockScreen(
    clockTime: LongState,
    clockMinute: Long,
    localTimeZone: TimeZone,
    use24HourFormat: Boolean,
    nextAlarm: String,
    timeZones: List<MyTimeZone>,
    selectedIds: Set<Int>,
    onAdd: () -> Unit,
    onClick: (Int) -> Unit,
    onLongClick: (Int) -> Unit,
    onDelete: () -> Unit,
    onClearSelection: () -> Unit,
) {
    val minuteTime = clockMinute * 60_000L
    val selecting = selectedIds.isNotEmpty()
    val listState = rememberLazyListState()
    ListScreen(
        listState = listState,
        selectedCount = selectedIds.size,
        empty = timeZones.isEmpty(),
        addLabel = stringResource(R.string.add_world_clock),
        onAdd = onAdd,
        onDelete = onDelete,
        onClearSelection = onClearSelection,
    ) { contentPadding ->
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val sideBySide = maxWidth >= 600.dp && maxWidth > maxHeight && timeZones.isNotEmpty()
            val hero: @Composable (Modifier) -> Unit = { modifier ->
                LocalClock(
                    clockTime = clockTime,
                    minuteTime = minuteTime,
                    timeZone = localTimeZone,
                    use24HourFormat = use24HourFormat,
                    nextAlarm = nextAlarm,
                    timeSize = if (sideBySide) 112.sp else 160.sp,
                    modifier = modifier,
                )
            }
            val direction = LocalLayoutDirection.current
            val start = contentPadding.calculateStartPadding(direction)
            val listStart = if (sideBySide) 24.dp else start
            val listEnd = contentPadding.calculateEndPadding(direction)
            val rowWidth = (if (sideBySide) maxWidth / 2 else maxWidth) - listStart - listEnd
            val fontScale = LocalDensity.current.fontScale
            // The city and its time share a line only while the offset still fits beside the time.
            val stacked = fontScale >= 1.5f || rowWidth < 240.dp * fontScale
            Row {
                if (sideBySide) {
                    Box(
                        modifier = Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())
                            .padding(start = start, top = 8.dp, bottom = 16.dp),
                    ) {
                        hero(Modifier)
                    }
                }
                LazyColumn(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    state = listState,
                    contentPadding = PaddingValues(
                        start = listStart,
                        top = contentPadding.calculateTopPadding(),
                        end = listEnd,
                        bottom = contentPadding.calculateBottomPadding(),
                    ),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    if (!sideBySide) {
                        item(key = "local_clock", contentType = "local_clock") {
                            hero(Modifier.padding(top = 16.dp, bottom = 32.dp))
                        }
                    }
                    itemsIndexed(
                        items = timeZones,
                        key = { _, zone -> zone.id },
                        contentType = { _, _ -> "time_zone" },
                    ) { index, zone ->
                        ConnectedRow(
                            index = index,
                            count = timeZones.size,
                            selecting = selecting,
                            selected = zone.id in selectedIds,
                            onClick = { onClick(zone.id) },
                            onLongClick = { onLongClick(zone.id) },
                            modifier = itemMotion(),
                        ) {
                            ZoneContent(
                                zone = zone,
                                minuteTime = minuteTime,
                                localTimeZone = localTimeZone,
                                use24HourFormat = use24HourFormat,
                                stacked = stacked,
                                selecting = selecting,
                                selected = zone.id in selectedIds,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LocalClock(
    clockTime: LongState,
    minuteTime: Long,
    timeZone: TimeZone,
    use24HourFormat: Boolean,
    nextAlarm: String,
    timeSize: TextUnit,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val colors = MaterialTheme.colorScheme
    fun format(pattern: String) = SimpleDateFormat(pattern, locale).apply { this.timeZone = timeZone }
    val time = remember(locale, timeZone, minuteTime, use24HourFormat) {
        format(if (use24HourFormat) "HH:mm" else "h:mm").format(Date(minuteTime))
    }
    val period = remember(locale, timeZone, minuteTime, use24HourFormat) {
        if (use24HourFormat) "" else format("a").format(Date(minuteTime))
    }
    val date = remember(locale, timeZone, minuteTime) { format("EEE, d MMM").format(Date(minuteTime)) }
    val style = MaterialTheme.typography.displayLarge
    Column(modifier, verticalArrangement = Arrangement.spacedBy(16.dp)) {
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Row(
                // Read out as one time, without the seconds that would change under the screen reader.
                modifier = Modifier
                    .clearAndSetSemantics { text = AnnotatedString("$time $period".trim()) }
                    .scaleToFit(),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                RollingDigits(time, style.numerals(timeSize), Modifier.alignBy(LastBaseline))
                Column(Modifier.alignBy(LastBaseline), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    val smallStyle = style.numerals(timeSize * 0.26f)
                    if (period.isNotEmpty()) {
                        Digits(AnnotatedString(period), smallStyle, color = colors.onSurfaceVariant)
                    }
                    Seconds(clockTime, smallStyle)
                }
            }
        }
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            CompositionLocalProvider(LocalContentColor provides colors.onSurfaceVariant) {
                Text(date, style = MaterialTheme.typography.titleMedium)
                if (nextAlarm.isNotEmpty()) {
                    Row(
                        modifier = Modifier.semantics(mergeDescendants = true) {},
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_alarm_vector),
                            contentDescription = stringResource(R.string.upcoming_alarm),
                            modifier = Modifier.size(20.dp),
                        )
                        Text(nextAlarm, style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }
    }
}

/** The only part of the clock that recomposes every second. */
@Composable
private fun Seconds(clockTime: LongState, style: TextStyle) {
    val locale = LocalConfiguration.current.locales[0]
    val seconds = Math.floorMod(clockTime.longValue / 1_000L, 60L)
    Digits(AnnotatedString(String.format(locale, "%02d", seconds)), style, color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun ZoneContent(
    zone: MyTimeZone,
    minuteTime: Long,
    localTimeZone: TimeZone,
    use24HourFormat: Boolean,
    stacked: Boolean,
    selecting: Boolean,
    selected: Boolean,
) {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    val (time, details) = remember(context, locale, zone.zoneName, minuteTime, localTimeZone, use24HourFormat) {
        val timeZone = TimeZone.getTimeZone(zone.zoneName)
        val there = Calendar.getInstance(timeZone).apply { timeInMillis = minuteTime }
        val here = Calendar.getInstance(localTimeZone).apply { timeInMillis = minuteTime }
        val seconds = (there.get(Calendar.HOUR_OF_DAY) * 60 + there.get(Calendar.MINUTE)) * 60
        val sameDay = there.get(Calendar.DAY_OF_YEAR) == here.get(Calendar.DAY_OF_YEAR)
        val offset = TimeZoneFormat.getInstance(locale).formatOffsetLocalizedGMT(timeZone.getOffset(minuteTime))
        context.getFormattedTime(seconds, showSeconds = false, makeAmPmSmaller = false).toString() to
            if (sameDay) offset else "${context.getFormattedDate(there)} · $offset"
    }
    val label: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            Text(
                text = zone.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = details,
                style = MaterialTheme.typography.bodyMedium,
                color = supportingContentColor(),
            )
        }
    }
    // On one line there is no room for both, and nobody selects a city by its time. It keeps its place all the same.
    val trailing: @Composable (Modifier) -> Unit = { modifier ->
        Box(modifier, contentAlignment = Alignment.CenterEnd) {
            TimeText(
                time = time,
                style = MaterialTheme.typography.displaySmall.numerals(36.sp, FontWeight.Normal),
                modifier = if (selecting && !stacked) Modifier.alpha(0f) else Modifier.align(Alignment.CenterStart),
            )
            if (selecting) SelectionMark(selected)
        }
    }
    if (stacked) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            label(Modifier)
            trailing(if (selecting) Modifier.fillMaxWidth() else Modifier)
        }
    } else {
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
            label(Modifier.weight(1f))
            trailing(Modifier)
        }
    }
}
