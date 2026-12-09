package org.fossify.clock.ui.stopwatch

import android.animation.ValueAnimator
import android.content.res.Configuration
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.CornerBasedShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.core.os.ConfigurationCompat
import org.fossify.clock.R
import org.fossify.clock.extensions.formatStopwatchTime
import org.fossify.clock.helpers.SORT_BY_LAP
import org.fossify.clock.helpers.SORT_BY_LAP_TIME
import org.fossify.clock.helpers.SORT_BY_TOTAL_TIME
import org.fossify.clock.helpers.STOPWATCH_LIVE_LAP_ID
import org.fossify.clock.helpers.Stopwatch
import org.fossify.clock.ui.theme.connectedRowShape
import org.fossify.commons.helpers.SORT_DESCENDING
import java.text.NumberFormat
import java.util.Locale
import org.fossify.commons.R as CommonsR

private const val MINUTE_MILLIS = 60_000L

internal data class StopwatchUiState(
    val status: Stopwatch.State = Stopwatch.State.STOPPED,
    val totalTime: Long = 0,
    val useLongerMSFormat: Boolean = false,
    val sorting: Int = 0,
    val laps: List<StopwatchLap> = emptyList(),
)

internal data class StopwatchLap(
    val id: Int,
    val number: Int,
    val lapTime: Long,
    val totalTime: Long,
)

@Composable
internal fun StopwatchScreen(
    state: StopwatchUiState,
    onToggle: () -> Unit,
    onReset: () -> Unit,
    onLap: () -> Unit,
    onSort: (Int) -> Unit,
) {
    val listState = rememberLazyListState()
    val hasLiveLap = state.laps.any { it.id == STOPWATCH_LIVE_LAP_ID }
    val liveLapAlpha = animateFloatAsState(
        targetValue = if (hasLiveLap) 1f else 0f,
        animationSpec = if (hasLiveLap) MaterialTheme.motionScheme.defaultEffectsSpec() else snap(),
        label = "Current lap insertion",
    )
    val recordLap = {
        onLap()
        listState.requestScrollToItem(0)
    }
    val changeSorting: (Int) -> Unit = { column ->
        onSort(column)
        listState.requestScrollToItem(0)
    }
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize().background(MaterialTheme.colorScheme.surface),
        contentAlignment = Alignment.TopCenter,
    ) {
        val gutter = if (maxWidth < 360.dp) 12.dp else 24.dp
        val wideLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE &&
            maxWidth >= 552.dp
        val sideBySide = wideLandscape && maxHeight >= 128.dp && state.laps.isNotEmpty()
        val compactHeight = maxHeight < (328 + 152 * LocalDensity.current.fontScale).dp
        val controls: @Composable () -> Unit = {
            StopwatchControls(state, wideLandscape || compactHeight, onToggle, onReset, recordLap)
        }
        val table: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LapHeader(state.sorting, changeSorting)
                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                    contentPadding = PaddingValues(bottom = 12.dp),
                ) {
                    lapRows(state.laps, changeSorting, liveLapAlpha)
                }
            }
        }

        if (sideBySide) {
            Row(
                modifier = Modifier.widthIn(max = 960.dp).fillMaxSize()
                    .padding(horizontal = gutter, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) { controls() }
                table(Modifier.weight(1.15f))
            }
        } else if (compactHeight) {
            LazyColumn(
                modifier = Modifier.widthIn(max = 536.dp).fillMaxSize(),
                state = listState,
                contentPadding = PaddingValues(horizontal = gutter, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                item(key = "controls") { Box(Modifier.padding(bottom = 8.dp)) { controls() } }
                if (state.laps.isNotEmpty()) {
                    item(key = "lap_header") {
                        Box(Modifier.padding(bottom = 4.dp)) { LapHeader(state.sorting, changeSorting) }
                    }
                    lapRows(state.laps, changeSorting, liveLapAlpha)
                }
            }
        } else {
            val topGap = when {
                state.status == Stopwatch.State.STOPPED -> (maxHeight * 0.16f).coerceIn(36.dp, 140.dp)
                state.laps.isNotEmpty() -> 16.dp
                else -> 40.dp
            }
            Column(
                modifier = Modifier.widthIn(max = 536.dp).fillMaxWidth()
                    .padding(start = gutter, top = topGap, end = gutter, bottom = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                controls()
                if (state.laps.isNotEmpty()) {
                    table(Modifier.fillMaxWidth().weight(1f))
                }
            }
        }
    }
}

@Composable
private fun StopwatchControls(
    state: StopwatchUiState,
    compactFace: Boolean,
    onToggle: () -> Unit,
    onReset: () -> Unit,
    onLap: () -> Unit,
) {
    val running = state.status == Stopwatch.State.RUNNING
    val stopped = state.status == Stopwatch.State.STOPPED
    val toggleLabel = stringResource(
        when (state.status) {
            Stopwatch.State.STOPPED -> R.string.stopwatch_start
            Stopwatch.State.PAUSED -> R.string.stopwatch_resume
            Stopwatch.State.RUNNING -> R.string.stopwatch_pause
        },
    )
    val motion = MaterialTheme.motionScheme
    val cornerSpec = motion.defaultSpatialSpec<Dp>()
    val broadTarget = when (state.status) {
        Stopwatch.State.STOPPED -> if (compactFace) 30.dp else 56.dp
        Stopwatch.State.RUNNING -> if (compactFace) 12.dp else 22.dp
        Stopwatch.State.PAUSED -> if (compactFace) 24.dp else 44.dp
    }
    val tightTarget = when (state.status) {
        Stopwatch.State.STOPPED -> if (compactFace) 12.dp else 22.dp
        Stopwatch.State.RUNNING -> if (compactFace) 30.dp else 56.dp
        Stopwatch.State.PAUSED -> if (compactFace) 10.dp else 16.dp
    }
    val broadCorner by animateDpAsState(broadTarget, cornerSpec, label = "Stopwatch broad corners")
    val tightCorner by animateDpAsState(tightTarget, cornerSpec, label = "Stopwatch tight corners")
    val colors = MaterialTheme.colorScheme
    val heroColor by animateColorAsState(
        targetValue = when (state.status) {
            Stopwatch.State.RUNNING -> colors.tertiaryContainer
            Stopwatch.State.PAUSED -> colors.secondaryContainer
            Stopwatch.State.STOPPED -> colors.primaryContainer
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "Stopwatch hero color",
    )
    val heroContentColor by animateColorAsState(
        targetValue = when (state.status) {
            Stopwatch.State.RUNNING -> colors.onTertiaryContainer
            Stopwatch.State.PAUSED -> colors.onSecondaryContainer
            Stopwatch.State.STOPPED -> colors.onPrimaryContainer
        },
        animationSpec = motion.defaultEffectsSpec(),
        label = "Stopwatch hero content color",
    )
    val waveAmplitude by animateFloatAsState(
        targetValue = if (running) 0.65f else 0f,
        animationSpec = motion.defaultEffectsSpec(),
        label = "Stopwatch wave amplitude",
    )
    val hasLaps = state.laps.isNotEmpty()

    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val style = MaterialTheme.typography.displayLargeEmphasized.copy(
            fontSize = when {
                compactFace -> 58.sp
                hasLaps -> 82.sp
                else -> 96.sp
            },
            fontWeight = FontWeight.Bold,
            fontFeatureSettings = "tnum",
            letterSpacing = (-0.04).em,
        )
        Surface(
            shape = RoundedCornerShape(
                topStart = broadCorner.coerceAtLeast(0.dp),
                topEnd = tightCorner.coerceAtLeast(0.dp),
                bottomEnd = broadCorner.coerceAtLeast(0.dp),
                bottomStart = tightCorner.coerceAtLeast(0.dp),
            ),
            color = heroColor,
            contentColor = heroContentColor,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(role = Role.Button, onClickLabel = toggleLabel, onClick = onToggle)
                    .heightIn(
                        min = when {
                            compactFace -> 104.dp
                            hasLaps -> 196.dp
                            else -> 264.dp
                        },
                        max = when {
                            compactFace -> 144.dp
                            hasLaps -> 236.dp
                            else -> 304.dp
                        },
                    )
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                val formattedTime = state.totalTime.formatStopwatchTime(state.useLongerMSFormat)
                val fractionColor = heroContentColor.copy(alpha = 0.72f)
                val time = remember(formattedTime, fractionColor) {
                    buildAnnotatedString {
                        append(formattedTime)
                        val fractionStart = formattedTime.lastIndexOf('.')
                        if (fractionStart >= 0) {
                            addStyle(
                                SpanStyle(
                                    fontSize = 0.52.em,
                                    fontWeight = FontWeight.SemiBold,
                                    color = fractionColor,
                                ),
                                fractionStart,
                                formattedTime.length,
                            )
                        }
                    }
                }
                Text(
                    text = time,
                    maxLines = 1,
                    textAlign = TextAlign.Center,
                    style = style,
                    autoSize = TextAutoSize.StepBased(minFontSize = 14.sp, maxFontSize = style.fontSize),
                )
                AnimatedVisibility(
                    visible = !stopped && !compactFace,
                    enter = expandVertically(motion.fastSpatialSpec()) + fadeIn(motion.fastEffectsSpec()),
                    exit = shrinkVertically(motion.fastSpatialSpec()) + fadeOut(motion.fastEffectsSpec()),
                ) {
                    val minuteProgress = (Math.floorMod(state.totalTime, MINUTE_MILLIS).toFloat() / MINUTE_MILLIS)
                    val stroke = with(LocalDensity.current) { Stroke(4.5.dp.toPx(), cap = StrokeCap.Round) }
                    LinearWavyProgressIndicator(
                        progress = { minuteProgress },
                        modifier = Modifier
                            .fillMaxWidth(0.72f)
                            .padding(top = 14.dp)
                            .height(14.dp)
                            .clearAndSetSemantics { hideFromAccessibility() },
                        color = heroContentColor,
                        trackColor = heroContentColor.copy(alpha = 0.22f),
                        stroke = stroke,
                        trackStroke = stroke,
                        gapSize = 4.dp,
                        stopSize = 3.dp,
                        amplitude = { waveAmplitude },
                        wavelength = 28.dp,
                        waveSpeed = if (running && ValueAnimator.areAnimatorsEnabled()) 28.dp else 0.dp,
                    )
                }
            }
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val connected = !stopped && maxWidth >= 312.dp && LocalDensity.current.fontScale <= 1.3f
            val showActionIcons = maxWidth >= 340.dp && LocalDensity.current.fontScale <= 1.15f
            val toggle: @Composable (Modifier, CornerBasedShape) -> Unit = { modifier, shape ->
                Button(
                    onClick = onToggle,
                    shapes = ButtonDefaults.shapes(shape = shape, pressedShape = RoundedCornerShape(14.dp)),
                    modifier = modifier.heightIn(min = 56.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                ) {
                    Icon(
                        painter = painterResource(
                            if (running) CommonsR.drawable.ic_pause_vector else CommonsR.drawable.ic_play_vector,
                        ),
                        contentDescription = null,
                        modifier = Modifier.padding(end = 8.dp).size(20.dp),
                    )
                    Text(toggleLabel, textAlign = TextAlign.Center, maxLines = 1)
                }
            }
            val relatedActions: @Composable RowScope.() -> Unit = {
                val resetShape = when {
                    connected && running -> RoundedCornerShape(10.dp)
                    connected -> RoundedCornerShape(
                        topStart = 10.dp,
                        topEnd = 28.dp,
                        bottomEnd = 28.dp,
                        bottomStart = 10.dp,
                    )
                    else -> RoundedCornerShape(28.dp)
                }
                TonalAction(
                    label = stringResource(R.string.stopwatch_reset),
                    onClick = onReset,
                    modifier = Modifier.weight(1f),
                    shape = resetShape,
                    icon = if (showActionIcons) CommonsR.drawable.ic_restart_alt_vector else null,
                )
                if (running) {
                    val lapShape = if (connected) {
                        RoundedCornerShape(topStart = 10.dp, topEnd = 28.dp, bottomEnd = 28.dp, bottomStart = 10.dp)
                    } else {
                        RoundedCornerShape(28.dp)
                    }
                    TonalAction(
                        label = stringResource(R.string.lap),
                        onClick = onLap,
                        modifier = Modifier.weight(1f),
                        shape = lapShape,
                        icon = if (showActionIcons) CommonsR.drawable.ic_plus_vector else null,
                    )
                }
            }
            if (connected) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    toggle(
                        Modifier.weight(1.45f),
                        RoundedCornerShape(topStart = 28.dp, topEnd = 10.dp, bottomEnd = 10.dp, bottomStart = 28.dp),
                    )
                    relatedActions()
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    toggle(Modifier.fillMaxWidth(), RoundedCornerShape(28.dp))
                    if (!stopped) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), content = relatedActions)
                    }
                }
            }
        }
    }
}

@Composable
private fun TonalAction(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier,
    shape: CornerBasedShape,
    @DrawableRes icon: Int? = null,
) {
    FilledTonalButton(
        onClick = onClick,
        shapes = ButtonDefaults.shapes(shape = shape, pressedShape = RoundedCornerShape(14.dp)),
        modifier = modifier.heightIn(min = 56.dp),
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
    ) {
        if (icon != null) {
            Icon(
                painter = painterResource(icon),
                contentDescription = null,
                modifier = Modifier.padding(end = 4.dp).size(18.dp),
            )
        }
        Text(label, textAlign = TextAlign.Center, maxLines = 1)
    }
}

@Composable
private fun LapHeader(sorting: Int, onSort: (Int) -> Unit) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SortHeader(stringResource(R.string.lap), SORT_BY_LAP, sorting, 1f, onSort)
        SortHeader(stringResource(R.string.stopwatch_lap_time), SORT_BY_LAP_TIME, sorting, 2f, onSort)
        SortHeader(stringResource(R.string.stopwatch_total_time), SORT_BY_TOTAL_TIME, sorting, 2f, onSort)
    }
}

@Composable
private fun RowScope.SortHeader(
    label: String,
    column: Int,
    sorting: Int,
    weight: Float,
    onSort: (Int) -> Unit,
) {
    val active = sorting and column != 0
    val descending = sorting and SORT_DESCENDING != 0
    val direction = stringResource(if (descending) CommonsR.string.descending else CommonsR.string.ascending)
    val text = if (active) label + if (descending) " ↓" else " ↑" else label
    val colors = MaterialTheme.colorScheme
    val background by animateColorAsState(
        targetValue = if (active) colors.secondaryContainer else Color.Transparent,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "Sort header bg",
    )
    Box(
        modifier = Modifier
            .weight(weight)
            .heightIn(min = 42.dp)
            .clip(CircleShape)
            .background(background)
            .clickable(role = Role.Button) { onSort(column) }
            .semantics { if (active) stateDescription = direction }
            .padding(horizontal = 6.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
            color = if (active) colors.onSecondaryContainer else colors.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

private fun LazyListScope.lapRows(laps: List<StopwatchLap>, onSort: (Int) -> Unit, liveLapAlpha: State<Float>) {
    val nonLiveIndices = laps.indices.filter { laps[it].id != STOPWATCH_LIVE_LAP_ID }
    val firstCompleted = nonLiveIndices.firstOrNull()
    val lastCompleted = nonLiveIndices.lastOrNull()
    itemsIndexed(laps, key = { _, lap -> lap.id }) { index, lap ->
        val modifier = if (lap.id == STOPWATCH_LIVE_LAP_ID) {
            Modifier.graphicsLayer { alpha = liveLapAlpha.value }
        } else {
            Modifier
        }
        LapRow(
            lap = lap,
            first = index == firstCompleted,
            last = index == lastCompleted,
            onSort = onSort,
            modifier = modifier,
        )
    }
}

@Composable
private fun LapRow(
    lap: StopwatchLap,
    first: Boolean,
    last: Boolean,
    onSort: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val live = lap.id == STOPWATCH_LIVE_LAP_ID
    val colors = MaterialTheme.colorScheme
    val locales = ConfigurationCompat.getLocales(LocalConfiguration.current)
    val numberFormat = remember(locales) {
        NumberFormat.getIntegerInstance(locales[0] ?: Locale.getDefault()).apply {
            isGroupingUsed = false
        }
    }
    val lapStyle = MaterialTheme.typography.bodyLarge.copy(fontFeatureSettings = "tnum")
    val totalStyle = MaterialTheme.typography.titleMediumEmphasized.copy(fontFeatureSettings = "tnum")
    val rowShape = if (live) {
        RoundedCornerShape(topStart = 22.dp, topEnd = 10.dp, bottomEnd = 22.dp, bottomStart = 10.dp)
    } else {
        connectedRowShape(first = first, last = last, outerCorner = 20.dp, innerCorner = 6.dp)
    }

    Surface(
        modifier = modifier.padding(bottom = if (live) 3.dp else 0.dp),
        shape = rowShape,
        color = if (live) colors.tertiaryContainer else colors.surfaceContainerLow,
        contentColor = if (live) colors.onTertiaryContainer else colors.onSurface,
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            LapCell(
                value = numberFormat.format(lap.number),
                column = SORT_BY_LAP,
                weight = 1f,
                style = totalStyle,
                onSort = onSort,
                textModifier = Modifier
                    .clip(CircleShape)
                    .background(if (live) colors.onTertiaryContainer else colors.surfaceContainerHighest)
                    .padding(horizontal = 10.dp, vertical = 3.dp),
                color = if (live) colors.tertiaryContainer else colors.onSurface,
            )
            LapCell(lap.lapTime.formatStopwatchTime(false), SORT_BY_LAP_TIME, 2f, lapStyle, onSort)
            LapCell(lap.totalTime.formatStopwatchTime(false), SORT_BY_TOTAL_TIME, 2f, totalStyle, onSort)
        }
    }
}

@Composable
private fun RowScope.LapCell(
    value: String,
    column: Int,
    weight: Float,
    style: TextStyle,
    onSort: (Int) -> Unit,
    textModifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
) {
    Box(
        modifier = Modifier
            .weight(weight)
            .heightIn(min = 48.dp)
            .clickable(role = Role.Button) { onSort(column) }
            .padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = value,
            modifier = textModifier,
            color = color,
            style = style,
            maxLines = 1,
            textAlign = TextAlign.Center,
            autoSize = TextAutoSize.StepBased(minFontSize = 12.sp, maxFontSize = style.fontSize),
        )
    }
}
