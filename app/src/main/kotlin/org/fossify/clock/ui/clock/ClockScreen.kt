package org.fossify.clock.ui.clock

import android.icu.text.TimeZoneFormat
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import org.fossify.clock.R
import org.fossify.clock.extensions.getFormattedDate
import org.fossify.clock.extensions.getFormattedTime
import org.fossify.clock.helpers.FORMAT_12H_WITH_SECONDS
import org.fossify.clock.helpers.FORMAT_24H_WITH_SECONDS
import org.fossify.clock.models.MyTimeZone
import org.fossify.clock.ui.components.SelectionBar
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import org.fossify.commons.R as CommonsR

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
    val listState = rememberLazyListState()
    val selecting = selectedIds.isNotEmpty()
    val motion = MaterialTheme.motionScheme
    val locale = LocalConfiguration.current.locales[0]
    val minuteTime = clockMinute * 60_000L
    val localDate = remember(localTimeZone, clockMinute) {
        Calendar.getInstance(localTimeZone).apply { timeInMillis = minuteTime }
    }
    val dateFormat = remember(locale, localTimeZone) {
        SimpleDateFormat("EEE, d MMM", locale).apply { timeZone = localTimeZone }
    }
    val date = remember(dateFormat, clockMinute) { dateFormat.format(Date(minuteTime)) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        BoxWithConstraints(contentAlignment = Alignment.TopCenter) {
            val gutter = if (maxWidth < 400.dp) 16.dp else 24.dp
            val compactHeight = maxHeight < 320.dp
            val sideBySide = maxWidth >= 700.dp && maxWidth > maxHeight &&
                (timeZones.isNotEmpty() || nextAlarm.isNotEmpty())
            val hero: @Composable () -> Unit = {
                LocalClock(
                    clockTime = clockTime,
                    localDate = localDate,
                    date = date,
                    timeZone = localTimeZone,
                    use24HourFormat = use24HourFormat,
                    nextAlarm = if (sideBySide) "" else nextAlarm,
                    compactHeight = compactHeight,
                )
            }
            Column(Modifier.widthIn(max = if (sideBySide) 1080.dp else 680.dp).fillMaxSize()) {
                AnimatedVisibility(
                    visible = selecting,
                    enter = expandVertically(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                    exit = shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                ) {
                    SelectionBar(
                        count = selectedIds.size,
                        onClose = onClearSelection,
                        onDelete = onDelete,
                        modifier = Modifier.padding(horizontal = gutter, vertical = 4.dp),
                    )
                }
                Box(Modifier.fillMaxWidth().weight(1f)) {
                    Row(
                        Modifier.fillMaxSize().padding(horizontal = gutter),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        if (sideBySide) {
                            Column(
                                Modifier.weight(1f).fillMaxHeight()
                                    .verticalScroll(rememberScrollState())
                                    .padding(top = 12.dp, bottom = 16.dp),
                            ) {
                                hero()
                            }
                        }
                        ZoneList(
                            state = listState,
                            timeZones = timeZones,
                            selectedIds = selectedIds,
                            modifier = Modifier.weight(1f).fillMaxHeight()
                                .padding(end = if (sideBySide && !selecting) 88.dp else 0.dp),
                            hero = if (sideBySide) null else hero,
                            nextAlarm = if (sideBySide) nextAlarm else "",
                            row = { zone, first, last ->
                                val readout = zoneReadout(zone.zoneName, minuteTime, localDate, use24HourFormat)
                                ZoneRow(
                                    title = zone.title,
                                    offset = readout.offset,
                                    time = readout.time,
                                    date = readout.date,
                                    selected = zone.id in selectedIds,
                                    selecting = selecting,
                                    first = first,
                                    last = last,
                                    onClick = { onClick(zone.id) },
                                    onLongClick = { onLongClick(zone.id) },
                                )
                            },
                        )
                    }
                    androidx.compose.animation.AnimatedVisibility(
                        visible = !selecting,
                        modifier = Modifier.align(Alignment.BottomEnd).padding(end = gutter, bottom = 16.dp),
                        enter = scaleIn(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                        exit = scaleOut(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                    ) {
                        MediumFloatingActionButton(
                            onClick = onAdd,
                            containerColor = MaterialTheme.colorScheme.tertiary,
                            contentColor = MaterialTheme.colorScheme.onTertiary,
                        ) {
                            Icon(painterResource(CommonsR.drawable.ic_plus_vector), stringResource(R.string.time_zone))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ZoneList(
    state: LazyListState,
    timeZones: List<MyTimeZone>,
    selectedIds: Set<Int>,
    modifier: Modifier,
    hero: (@Composable () -> Unit)?,
    nextAlarm: String,
    row: @Composable (MyTimeZone, Boolean, Boolean) -> Unit,
) {
    val placement = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    LazyColumn(
        state = state,
        modifier = modifier,
        contentPadding = PaddingValues(top = 12.dp, bottom = if (selectedIds.isEmpty()) 104.dp else 16.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        if (hero != null) {
            item(key = "local_clock", contentType = "local_clock") {
                Column {
                    hero()
                    if (timeZones.isNotEmpty()) {
                        Spacer(Modifier.height(14.dp))
                    }
                }
            }
        }
        if (hero == null) {
            item(key = "next_alarm") {
                NextAlarm(nextAlarm, Modifier.padding(bottom = 10.dp))
            }
        }
        itemsIndexed(
            items = timeZones,
            key = { _, zone -> zone.id },
            contentType = { _, _ -> "time_zone" },
        ) { index, zone ->
            Box(Modifier.animateItem(placementSpec = placement)) {
                row(zone, index == 0, index == timeZones.lastIndex)
            }
        }
    }
}

@Composable
private fun LocalClock(
    clockTime: LongState,
    localDate: Calendar,
    date: String,
    timeZone: TimeZone,
    use24HourFormat: Boolean,
    nextAlarm: String,
    compactHeight: Boolean,
) {
    val colors = MaterialTheme.colorScheme
    Column {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = if (compactHeight) 8.dp else 28.dp)
                .heightIn(min = if (compactHeight) 172.dp else 304.dp),
            shape = RoundedCornerShape(topStart = 60.dp, topEnd = 22.dp, bottomEnd = 60.dp, bottomStart = 22.dp),
            color = colors.primary,
            contentColor = colors.onPrimary,
        ) {
            Column(
                modifier = Modifier.padding(
                    start = 12.dp,
                    end = 12.dp,
                    top = if (compactHeight) 24.dp else 44.dp,
                    bottom = 12.dp,
                ),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                LocalTime(
                    clockTime = clockTime,
                    timeZone = timeZone,
                    use24HourFormat = use24HourFormat,
                    maxFontSize = if (compactHeight) 82.sp else 96.sp,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp).padding(bottom = 12.dp),
                )
                Surface(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(
                        topStart = 22.dp,
                        topEnd = 22.dp,
                        bottomEnd = 48.dp,
                        bottomStart = 16.dp,
                    ),
                    color = colors.primaryContainer,
                    contentColor = colors.onPrimaryContainer,
                ) {
                    Row(
                        modifier = Modifier.padding(start = 18.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = date,
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.headlineSmallEmphasized,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        MinuteDial(
                            clockTime = clockTime,
                            localDate = localDate,
                            modifier = Modifier.size(if (compactHeight) 52.dp else 72.dp),
                        )
                    }
                }
            }
        }
        NextAlarm(nextAlarm, Modifier.padding(top = 10.dp))
    }
}

@Composable
private fun NextAlarm(nextAlarm: String, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val alarmMotion = MaterialTheme.motionScheme.fastSpatialSpec<IntSize>()
    AnimatedVisibility(
        visible = nextAlarm.isNotEmpty(),
        enter = expandVertically(animationSpec = alarmMotion, expandFrom = Alignment.Top) +
            fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
        exit = shrinkVertically(animationSpec = alarmMotion, shrinkTowards = Alignment.Top) +
            fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
    ) {
        Surface(
            modifier = modifier.fillMaxWidth(),
            shape = RoundedCornerShape(topStart = 16.dp, topEnd = 30.dp, bottomEnd = 22.dp, bottomStart = 16.dp),
            color = colors.tertiaryContainer,
            contentColor = colors.onTertiaryContainer,
        ) {
            Row(
                modifier = Modifier.heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    modifier = Modifier
                        .size(34.dp)
                        .clip(CircleShape)
                        .background(colors.onTertiaryContainer.copy(alpha = 0.12f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_alarm_filled_vector),
                        contentDescription = stringResource(CommonsR.string.alarm),
                        modifier = Modifier.size(18.dp),
                    )
                }
                Text(
                    text = nextAlarm,
                    style = MaterialTheme.typography.titleMediumEmphasized.copy(fontFeatureSettings = "tnum"),
                )
            }
        }
    }
}

@Composable
private fun MinuteDial(clockTime: LongState, localDate: Calendar, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val dialFace = colors.onPrimaryContainer.copy(alpha = 0.09f)
    val majorTickColor = colors.onPrimaryContainer.copy(alpha = 0.65f)
    val minorTickColor = colors.onPrimaryContainer.copy(alpha = 0.28f)
    val handColor = colors.onPrimaryContainer
    val secondHandColor = colors.primary
    val minute = localDate.get(Calendar.MINUTE)
    val hour = localDate.get(Calendar.HOUR) + minute / 60f
    Canvas(modifier) {
        val radius = size.minDimension * 0.44f
        drawCircle(color = dialFace, radius = radius)
        fun dialPoint(turn: Float, distance: Float): Offset {
            val angle = (turn - 0.25f) * 2 * PI
            return center + Offset(cos(angle).toFloat() * distance, sin(angle).toFloat() * distance)
        }
        repeat(12) { index ->
            val cardinal = index % 3 == 0
            val tick = index / 12f
            drawLine(
                color = if (cardinal) majorTickColor else minorTickColor,
                start = dialPoint(tick, radius - if (cardinal) 5.5.dp.toPx() else 3.dp.toPx()),
                end = dialPoint(tick, radius - 1.dp.toPx()),
                strokeWidth = if (cardinal) 1.8.dp.toPx() else 1.2.dp.toPx(),
                cap = StrokeCap.Round,
            )
        }
        val seconds = Math.floorMod(clockTime.longValue / 1_000L, 60L).toFloat()
        drawLine(handColor, center, dialPoint(hour / 12f, radius * 0.50f), 3.dp.toPx(), StrokeCap.Round)
        drawLine(handColor, center, dialPoint(minute / 60f, radius * 0.78f), 2.2.dp.toPx(), StrokeCap.Round)
        drawLine(
            color = secondHandColor,
            start = dialPoint((seconds + 30f) / 60f, radius * 0.16f),
            end = dialPoint(seconds / 60f, radius * 0.84f),
            strokeWidth = 1.3.dp.toPx(),
            cap = StrokeCap.Round,
        )
        drawCircle(handColor, radius = 2.6.dp.toPx())
        drawCircle(secondHandColor, radius = 1.2.dp.toPx())
    }
}

@Composable
private fun LocalTime(
    clockTime: LongState,
    timeZone: TimeZone,
    use24HourFormat: Boolean,
    maxFontSize: TextUnit,
    modifier: Modifier = Modifier,
) {
    val locale = LocalConfiguration.current.locales[0]
    val contentColor = MaterialTheme.colorScheme.onPrimary
    val format = remember(locale, timeZone, use24HourFormat) {
        val pattern = if (use24HourFormat) FORMAT_24H_WITH_SECONDS else FORMAT_12H_WITH_SECONDS
        SimpleDateFormat(pattern, locale).apply { this.timeZone = timeZone }
    }
    val fullTime = format.format(Date(clockTime.longValue))
    val secondsStart = fullTime.indexOf(':', startIndex = fullTime.indexOf(':') + 1)
    val periodStart = if (secondsStart >= 0) fullTime.indexOf(' ', startIndex = secondsStart) else -1
    val time = buildAnnotatedString {
        append(fullTime)
        if (secondsStart >= 0) {
            val secondsEnd = if (periodStart > secondsStart) periodStart else fullTime.length
            addStyle(
                SpanStyle(
                    fontSize = 0.34.em,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.em,
                    color = contentColor.copy(alpha = 0.76f),
                ),
                secondsStart,
                secondsEnd,
            )
            if (periodStart > secondsStart) {
                addStyle(
                    SpanStyle(
                        fontSize = 0.30.em,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.02.em,
                        color = contentColor.copy(alpha = 0.90f),
                    ),
                    periodStart,
                    fullTime.length,
                )
            }
        }
    }
    val style = MaterialTheme.typography.displayLargeEmphasized.copy(
        fontSize = maxFontSize,
        fontWeight = FontWeight.Bold,
        lineHeight = 1.04.em,
        fontFeatureSettings = "tnum",
        letterSpacing = (-0.04).em,
    )
    Text(
        text = time,
        modifier = modifier,
        style = style,
        maxLines = 1,
        autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = style.fontSize),
        textAlign = TextAlign.Center,
    )
}

private data class ZoneReadout(val time: String, val offset: String, val date: String?)

@Composable
private fun zoneReadout(
    zoneName: String,
    minuteTime: Long,
    localDate: Calendar,
    use24HourFormat: Boolean,
): ZoneReadout {
    val context = LocalContext.current
    val locale = LocalConfiguration.current.locales[0]
    return remember(context, locale, zoneName, minuteTime, localDate, use24HourFormat) {
        val zone = TimeZone.getTimeZone(zoneName)
        val calendar = Calendar.getInstance(zone).apply { timeInMillis = minuteTime }
        val seconds = (calendar.get(Calendar.HOUR_OF_DAY) * 60 + calendar.get(Calendar.MINUTE)) * 60
        val sameDay = calendar.get(Calendar.YEAR) == localDate.get(Calendar.YEAR) &&
            calendar.get(Calendar.DAY_OF_YEAR) == localDate.get(Calendar.DAY_OF_YEAR)
        ZoneReadout(
            time = context.getFormattedTime(seconds, showSeconds = false, makeAmPmSmaller = false).toString(),
            offset = TimeZoneFormat.getInstance(locale).formatOffsetLocalizedGMT(zone.getOffset(minuteTime)),
            date = if (sameDay) null else context.getFormattedDate(calendar),
        )
    }
}

@Composable
private fun ZoneRow(
    title: String,
    offset: String,
    time: String,
    date: String?,
    selected: Boolean,
    selecting: Boolean,
    first: Boolean,
    last: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val containerColor by animateColorAsState(
        targetValue = if (selected) colors.tertiaryContainer else colors.surfaceContainerLow,
        animationSpec = motion.fastEffectsSpec(),
        label = "Zone row color",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) colors.onTertiaryContainer else colors.onSurface,
        animationSpec = motion.fastEffectsSpec(),
        label = "Zone row content",
    )
    val borderColor by animateColorAsState(
        targetValue = if (selected) colors.onTertiaryContainer.copy(alpha = 0.55f) else Color.Transparent,
        animationSpec = motion.fastEffectsSpec(),
        label = "Zone row border",
    )
    val topCorner by animateDpAsState(
        targetValue = if (selected) 20.dp else if (first) 24.dp else 6.dp,
        animationSpec = motion.fastSpatialSpec(),
        label = "Zone top corner",
    )
    val bottomCorner by animateDpAsState(
        targetValue = if (selected) 20.dp else if (last) 24.dp else 6.dp,
        animationSpec = motion.fastSpatialSpec(),
        label = "Zone bottom corner",
    )
    val shape = RoundedCornerShape(
        topStart = topCorner.coerceAtLeast(0.dp),
        topEnd = topCorner.coerceAtLeast(0.dp),
        bottomStart = bottomCorner.coerceAtLeast(0.dp),
        bottomEnd = bottomCorner.coerceAtLeast(0.dp),
    )
    val locale = LocalLocale.current.platformLocale
    val formattedTime = remember(time, locale) { formatZoneTime(time, locale) }

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = shape,
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.5.dp, borderColor),
    ) {
        BoxWithConstraints(
            Modifier
                .then(if (selecting) Modifier.semantics { this.selected = selected } else Modifier)
                .combinedClickable(onClick = onClick, onLongClick = onLongClick)
                .heightIn(min = 64.dp)
                .padding(horizontal = 18.dp, vertical = 12.dp),
        ) {
            val stacked = maxWidth < 224.dp || LocalDensity.current.fontScale >= 1.3f
            val label: @Composable (Modifier) -> Unit = {
                Column(it, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMediumEmphasized,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val offsetColor = if (selected) {
                        colors.onTertiaryContainer.copy(alpha = 0.85f)
                    } else {
                        colors.onSurfaceVariant
                    }
                    Text(
                        text = offset,
                        style = MaterialTheme.typography.labelMedium,
                        color = offsetColor,
                    )
                }
            }
            val readout: @Composable (Alignment.Horizontal) -> Unit = { alignment ->
                Column(horizontalAlignment = alignment, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = formattedTime,
                        style = MaterialTheme.typography.headlineSmallEmphasized.copy(fontFeatureSettings = "tnum"),
                        textAlign = if (stacked) TextAlign.Start else TextAlign.End,
                    )
                    if (date != null) {
                        Text(
                            text = date,
                            style = MaterialTheme.typography.labelMedium,
                            color = if (selected) colors.onTertiaryContainer else colors.tertiary,
                            textAlign = if (stacked) TextAlign.Start else TextAlign.End,
                        )
                    }
                }
            }
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    label(Modifier)
                    readout(Alignment.Start)
                }
            } else {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    label(Modifier.weight(1f))
                    readout(Alignment.End)
                }
            }
        }
    }
}

private fun formatZoneTime(time: String, locale: Locale) = buildAnnotatedString {
    val spaceIndex = time.indexOf(' ')
    if (spaceIndex > 0) {
        append(time.substring(0, spaceIndex))
        val period = time.substring(spaceIndex).uppercase(locale)
        val start = length
        append(period)
        addStyle(SpanStyle(fontSize = 0.58.em, fontWeight = FontWeight.SemiBold), start, length)
    } else {
        append(time)
    }
}
