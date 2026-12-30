package org.fossify.clock.ui.dialogs

import android.animation.ValueAnimator
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.google.android.material.R as MaterialR
import org.fossify.clock.R
import org.fossify.clock.ui.components.scaleToFit
import org.fossify.commons.R as CommonsR

@Composable
internal fun AlarmEditorContent(
    time: String,
    @StringRes daylessLabel: Int?,
    dayIndexes: List<Int>,
    days: Int,
    @StringRes confirmLabel: Int,
    label: TextFieldState,
    soundTitle: String,
    vibrate: Boolean,
    onTimeClick: () -> Unit,
    onDayClick: (Int) -> Unit,
    onSoundClick: () -> Unit,
    onVibrateChange: (Boolean) -> Unit,
    onCancel: () -> Unit,
    onConfirm: () -> Unit,
) {
    val focus = LocalFocusManager.current
    val narrow = LocalConfiguration.current.screenWidthDp < 360
    val margin = if (narrow) 8.dp else 12.dp
    val padding = 16.dp
    val dayNames = stringArrayResource(CommonsR.array.week_days)
    val dayShortNames = stringArrayResource(CommonsR.array.week_days_short)
    val selectTime = stringResource(MaterialR.string.material_timepicker_select_time)
    val paneTitle = stringResource(CommonsR.string.alarm)

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier
                .matchParentSize()
                .clickable(interactionSource = null, indication = null, onClick = onCancel)
                .clearAndSetSemantics { },
        )
        Box(
            Modifier
                .fillMaxSize()
                .safeDrawingPadding()
                .padding(margin),
            contentAlignment = Alignment.Center,
        ) {
            DialogSurface(paneTitleText = paneTitle) {
                Column {
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState())
                            .padding(start = padding, top = padding, end = padding, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        ReminderHeroTime(
                            value = time,
                            supportingText = daylessLabel?.let {
                                stringResource(R.string.alarm_once_on, stringResource(it))
                            },
                            clickLabel = selectTime,
                            icon = R.drawable.ic_clock_vector,
                            onClick = {
                                focus.clearFocus()
                                onTimeClick()
                            },
                        )
                        AlarmDaysSelector(
                            dayIndexes = dayIndexes,
                            days = days,
                            dayNames = dayNames,
                            dayShortNames = dayShortNames,
                            onDayClick = onDayClick,
                        )
                        OutlinedTextField(
                            state = label,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(stringResource(CommonsR.string.label)) },
                            lineLimits = TextFieldLineLimits.SingleLine,
                            shape = MaterialTheme.shapes.medium,
                        )
                        ReminderOptions(
                            soundTitle = soundTitle,
                            vibrate = vibrate,
                            onSoundClick = onSoundClick,
                            onVibrateChange = onVibrateChange,
                        )
                    }
                    ReminderEditorActions(
                        modifier = Modifier.padding(start = padding, end = padding, bottom = 12.dp),
                        confirmLabel = stringResource(confirmLabel),
                        onCancel = onCancel,
                        onConfirm = {
                            focus.clearFocus()
                            onConfirm()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun AlarmDaysSelector(
    dayIndexes: List<Int>,
    days: Int,
    dayNames: Array<String>,
    dayShortNames: Array<String>,
    onDayClick: (Int) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            text = stringResource(R.string.alarm_repeat),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.semantics { heading() },
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val singleRow = maxWidth >= 280.dp &&
                LocalDensity.current.fontScale < 1.3f &&
                dayShortNames.all { it.length <= 3 }
            if (singleRow) {
                val gap = if (maxWidth >= 348.dp) 6.dp else 4.dp
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(gap),
                ) {
                    dayIndexes.forEach { dayIndex ->
                        DayTogglePill(
                            shortLabel = dayShortNames[dayIndex],
                            fullLabel = dayNames[dayIndex],
                            selected = days > 0 && (days and (1 shl dayIndex)) != 0,
                            onClick = { onDayClick(dayIndex) },
                            modifier = Modifier.weight(1f),
                            minWidth = 36.dp,
                        )
                    }
                }
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    maxItemsInEachRow = 4,
                ) {
                    dayIndexes.forEach { dayIndex ->
                        DayTogglePill(
                            shortLabel = dayShortNames[dayIndex],
                            fullLabel = dayNames[dayIndex],
                            selected = days > 0 && (days and (1 shl dayIndex)) != 0,
                            onClick = { onDayClick(dayIndex) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DayTogglePill(
    shortLabel: String,
    fullLabel: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    minWidth: Dp = 48.dp,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val animatorsEnabled = ValueAnimator.areAnimatorsEnabled()
    val targetContainer = if (selected) colors.primary else colors.surfaceContainerLow
    val targetContent = if (selected) colors.onPrimary else colors.onSurfaceVariant
    val containerColor = if (animatorsEnabled) {
        val animated by animateColorAsState(
            targetValue = targetContainer,
            animationSpec = motion.fastEffectsSpec(),
            label = "Day pill color",
        )
        animated
    } else {
        targetContainer
    }
    val contentColor = if (animatorsEnabled) {
        val animated by animateColorAsState(
            targetValue = targetContent,
            animationSpec = motion.fastEffectsSpec(),
            label = "Day pill content",
        )
        animated
    } else {
        targetContent
    }
    val corner = if (animatorsEnabled) {
        val animated by animateDpAsState(
            targetValue = if (selected) 14.dp else 24.dp,
            animationSpec = motion.fastSpatialSpec(),
            label = "Day pill corner",
        )
        animated.coerceAtLeast(0.dp)
    } else {
        if (selected) 14.dp else 24.dp
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(corner),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Box(
            modifier = Modifier
                .sizeIn(minWidth = minWidth, minHeight = 48.dp)
                .toggleable(
                    value = selected,
                    role = Role.Checkbox,
                    onValueChange = { onClick() },
                )
                .semantics { contentDescription = fullLabel }
                .padding(horizontal = 4.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = shortLabel,
                modifier = Modifier
                    .clearAndSetSemantics { }
                    .scaleToFit(),
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                ),
                textAlign = TextAlign.Center,
                maxLines = 1,
                softWrap = false,
            )
        }
    }
}
