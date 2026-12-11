package org.fossify.clock.ui.dialogs

import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.widthIn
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
import androidx.compose.ui.unit.dp
import com.google.android.material.R as MaterialR
import org.fossify.clock.R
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
    val colors = MaterialTheme.colorScheme
    val focus = LocalFocusManager.current
    val narrow = LocalConfiguration.current.screenWidthDp < 360
    val margin = if (narrow) 8.dp else 16.dp
    val padding = if (narrow) 16.dp else 24.dp
    val dayNames = stringArrayResource(CommonsR.array.week_days)
    val dayShortNames = stringArrayResource(CommonsR.array.week_days_short)
    val selectTime = stringResource(MaterialR.string.material_timepicker_select_time)

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Box(
            Modifier.matchParentSize()
                .clickable(interactionSource = null, indication = null, onClick = onCancel)
                .clearAndSetSemantics { },
        )
        Box(
            Modifier.fillMaxSize().safeDrawingPadding().padding(margin),
            contentAlignment = Alignment.Center,
        ) {
            Surface(
                modifier = Modifier.widthIn(max = 440.dp).fillMaxWidth(),
                color = colors.surface,
                shape = MaterialTheme.shapes.extraLarge,
            ) {
                Column {
                    Column(
                        modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())
                            .padding(start = padding, top = padding, end = padding, bottom = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        ReminderEditorTicket(
                            value = time,
                            supportingText = daylessLabel?.let {
                                stringResource(R.string.alarm_once_on, stringResource(it))
                            },
                            clickLabel = selectTime,
                            icon = R.drawable.ic_clock_vector,
                            color = colors.primary,
                            contentColor = colors.onPrimary,
                            graphicColor = colors.primaryContainer,
                            graphicContentColor = colors.onPrimaryContainer,
                        ) {
                            focus.clearFocus()
                            onTimeClick()
                        }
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
                            shape = MaterialTheme.shapes.large,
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
                        color = colors.primary,
                        contentColor = colors.onPrimary,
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
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.alarm_repeat),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.semantics { heading() },
        )
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
                maxItemsInEachRow = if (maxWidth < 360.dp || LocalDensity.current.fontScale >= 1.3f) 4 else 7,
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

@Composable
private fun DayTogglePill(
    shortLabel: String,
    fullLabel: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    val containerColor by animateColorAsState(
        targetValue = if (selected) colors.primary else colors.surfaceContainerHigh,
        animationSpec = motion.fastEffectsSpec(),
        label = "Day pill color",
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) colors.onPrimary else colors.onSurfaceVariant,
        animationSpec = motion.fastEffectsSpec(),
        label = "Day pill content",
    )
    val corner by animateDpAsState(
        targetValue = if (selected) 12.dp else 24.dp,
        animationSpec = motion.fastSpatialSpec(),
        label = "Day pill corner",
    )
    Surface(
        shape = RoundedCornerShape(corner.coerceAtLeast(0.dp)),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Box(
            modifier = Modifier
                .sizeIn(minWidth = 48.dp, minHeight = 48.dp)
                .toggleable(
                    value = selected,
                    role = Role.Checkbox,
                    onValueChange = { onClick() },
                )
                .semantics { contentDescription = fullLabel }
                .padding(horizontal = 8.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = shortLabel,
                modifier = Modifier.clearAndSetSemantics { },
                style = MaterialTheme.typography.labelLarge.copy(
                    fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                ),
                textAlign = TextAlign.Center,
            )
        }
    }
}
