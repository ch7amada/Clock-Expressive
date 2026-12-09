package org.fossify.clock.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import org.fossify.clock.R
import org.fossify.clock.helpers.ClockAppearance
import org.fossify.clock.helpers.ClockPalette
import org.fossify.clock.helpers.ClockThemeMode
import org.fossify.clock.helpers.TAB_ALARM
import org.fossify.clock.helpers.TAB_CLOCK
import org.fossify.clock.helpers.TAB_STOPWATCH
import org.fossify.clock.helpers.TAB_TIMER
import org.fossify.clock.ui.components.ClockSwitch
import org.fossify.clock.ui.components.ClockTopBar
import org.fossify.clock.ui.dialogs.SettingsChoice
import org.fossify.clock.ui.dialogs.SettingsChoiceDialog
import org.fossify.clock.ui.theme.LocalClockAppearance
import org.fossify.clock.ui.theme.clockColorScheme
import org.fossify.clock.ui.theme.connectedRowShape
import org.fossify.commons.helpers.TAB_LAST_USED
import java.time.DayOfWeek
import org.fossify.commons.R as CommonsR

internal data class ClockSettingsState(
    val showPurchaseThankYou: Boolean,
    val language: String?,
    val useEnglish: Boolean?,
    val use24HourFormat: Boolean,
    val defaultTab: Int,
    val firstDayOfWeek: Int,
    val keepAwake: Boolean,
    val alarmReminder: String,
    val increaseVolume: Boolean,
    val useSameSnooze: Boolean,
    val snoozeDuration: String,
    val timerReminder: String,
)

private enum class ChoiceMenu { Theme, Palette, DefaultTab, FirstDayOfWeek }

private val ClockThemeMode.label: Int
    get() = when (this) {
        ClockThemeMode.System -> R.string.appearance_follow_system
        ClockThemeMode.Dark -> CommonsR.string.dark_theme
        ClockThemeMode.Light -> CommonsR.string.light_theme
    }

private val ClockPalette.label: Int
    get() = when (this) {
        ClockPalette.System -> R.string.appearance_follow_system
        ClockPalette.Indigo -> R.string.appearance_palette_indigo
        ClockPalette.Teal -> R.string.appearance_palette_teal
        ClockPalette.Violet -> R.string.appearance_palette_violet
        ClockPalette.Plum -> R.string.appearance_palette_plum
    }

private val ThemeChoices = ClockThemeMode.entries.map { SettingsChoice(it.ordinal, it.label) }
private val PaletteChoices = ClockPalette.entries.map { SettingsChoice(it.ordinal, it.label) }

private val DefaultTabChoices = listOf(
    SettingsChoice(TAB_CLOCK, R.string.clock),
    SettingsChoice(TAB_ALARM, CommonsR.string.alarm),
    SettingsChoice(TAB_STOPWATCH, R.string.stopwatch),
    SettingsChoice(TAB_TIMER, R.string.timer),
    SettingsChoice(TAB_LAST_USED, CommonsR.string.last_used_tab),
)

private val FirstDayOfWeekChoices = listOf(
    SettingsChoice(DayOfWeek.SUNDAY.value, CommonsR.string.sunday),
    SettingsChoice(DayOfWeek.MONDAY.value, CommonsR.string.monday),
    SettingsChoice(DayOfWeek.TUESDAY.value, CommonsR.string.tuesday),
    SettingsChoice(DayOfWeek.WEDNESDAY.value, CommonsR.string.wednesday),
    SettingsChoice(DayOfWeek.THURSDAY.value, CommonsR.string.thursday),
    SettingsChoice(DayOfWeek.FRIDAY.value, CommonsR.string.friday),
    SettingsChoice(DayOfWeek.SATURDAY.value, CommonsR.string.saturday),
)

@Composable
internal fun ClockSettingsScreen(
    state: ClockSettingsState,
    onBack: () -> Unit,
    onSelectTheme: (ClockThemeMode) -> Unit,
    onSelectPalette: (ClockPalette) -> Unit,
    onPurchaseThankYou: () -> Unit,
    onChangeLanguage: () -> Unit,
    onUseEnglish: (Boolean) -> Unit,
    onUse24HourFormat: (Boolean) -> Unit,
    onSelectDefaultTab: (Int) -> Unit,
    onSelectFirstDayOfWeek: (Int) -> Unit,
    onKeepAwake: (Boolean) -> Unit,
    onAlarmReminder: () -> Unit,
    onIncreaseVolume: (Boolean) -> Unit,
    onUseSameSnooze: (Boolean) -> Unit,
    onSnoozeDuration: () -> Unit,
    onTimerReminder: () -> Unit,
    onExport: () -> Unit,
    onImport: () -> Unit,
) {
    var choiceMenu by rememberSaveable { mutableStateOf<ChoiceMenu?>(null) }
    val scrollState = rememberScrollState()
    val appearance = LocalClockAppearance.current
    val colors = MaterialTheme.colorScheme
    Scaffold(
        modifier = Modifier.fillMaxSize(),
        containerColor = colors.surface,
        contentWindowInsets = WindowInsets.navigationBars.union(WindowInsets.displayCutout)
            .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
        topBar = { ClockTopBar(CommonsR.string.settings, onBack) },
    ) { contentPadding ->
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding)
                .consumeWindowInsets(contentPadding),
            contentAlignment = Alignment.TopCenter,
        ) {
            val gutter = if (maxWidth < 360.dp) 16.dp else 24.dp
            Column(
                modifier = Modifier
                    .widthIn(max = 680.dp)
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = gutter, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(24.dp),
            ) {
                AppearancePanel(
                    appearance = appearance,
                    onChooseTheme = { choiceMenu = ChoiceMenu.Theme },
                    onChoosePalette = { choiceMenu = ChoiceMenu.Palette },
                )
                val generalRows = buildList<@Composable () -> Unit> {
                    if (state.showPurchaseThankYou) {
                        add {
                            SettingsAction(
                                CommonsR.string.purchase_simple_thank_you,
                                stringResource(CommonsR.string.enables_more_customization),
                                onClick = onPurchaseThankYou,
                            )
                        }
                    }
                    state.language?.let { lang ->
                        add { SettingsAction(CommonsR.string.language, lang, onClick = onChangeLanguage) }
                    }
                    state.useEnglish?.let { useEng ->
                        add { SettingsToggle(CommonsR.string.use_english_language, useEng, onUseEnglish) }
                    }
                    add {
                        SettingsToggle(
                            CommonsR.string.use_24_hour_time_format,
                            state.use24HourFormat,
                            onUse24HourFormat,
                        )
                    }
                    add {
                        val defaultTab = DefaultTabChoices.firstOrNull { it.value == state.defaultTab }
                            ?: DefaultTabChoices.last()
                        SettingsAction(
                            CommonsR.string.default_tab_to_open,
                            stringResource(defaultTab.label),
                        ) { choiceMenu = ChoiceMenu.DefaultTab }
                    }
                    add {
                        val weekdays = stringArrayResource(CommonsR.array.week_days)
                        SettingsAction(
                            CommonsR.string.start_week_on,
                            weekdays.getOrNull(state.firstDayOfWeek - 1),
                        ) { choiceMenu = ChoiceMenu.FirstDayOfWeek }
                    }
                    add {
                        SettingsToggle(
                            CommonsR.string.prevent_phone_from_sleeping,
                            state.keepAwake,
                            onKeepAwake,
                        )
                    }
                }
                SettingsConnectedSection(
                    title = CommonsR.string.general_settings,
                    headingColor = colors.onSurfaceVariant,
                    containerColor = colors.surfaceContainerLow,
                    contentColor = colors.onSurface,
                    rows = generalRows,
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsHeading(R.string.alarm_tab, colors.secondary, emphasized = true)
                    Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        SettingsConnectedRow(colors.secondaryContainer, colors.onSecondaryContainer, first = true) {
                            SettingsAction(
                                R.string.max_reminder_duration,
                                state.alarmReminder,
                                summaryColor = colors.onSecondaryContainer.copy(alpha = 0.82f),
                                onClick = onAlarmReminder,
                            )
                        }
                        SettingsConnectedRow(colors.secondaryContainer, colors.onSecondaryContainer) {
                            SettingsToggle(R.string.increase_volume_gradually, state.increaseVolume, onIncreaseVolume)
                        }
                        SettingsConnectedRow(
                            colors.secondaryContainer,
                            colors.onSecondaryContainer,
                            last = !state.useSameSnooze,
                        ) {
                            SettingsToggle(CommonsR.string.use_same_snooze, state.useSameSnooze, onUseSameSnooze)
                        }
                        if (state.useSameSnooze) {
                            SettingsConnectedRow(colors.secondaryContainer, colors.onSecondaryContainer, last = true) {
                                SettingsAction(
                                    CommonsR.string.snooze_time,
                                    state.snoozeDuration,
                                    summaryColor = colors.onSecondaryContainer.copy(alpha = 0.82f),
                                    onClick = onSnoozeDuration,
                                )
                            }
                        }
                    }
                }
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SettingsHeading(R.string.timer_tab, colors.tertiary, emphasized = true)
                    SettingsConnectedRow(
                        colors.tertiaryContainer,
                        colors.onTertiaryContainer,
                        first = true,
                        last = true,
                    ) {
                        SettingsAction(
                            R.string.max_reminder_duration,
                            state.timerReminder,
                            summaryColor = colors.onTertiaryContainer.copy(alpha = 0.82f),
                            onClick = onTimerReminder,
                        )
                    }
                }
                SettingsConnectedSection(
                    title = CommonsR.string.migrating,
                    headingColor = colors.onSurfaceVariant,
                    containerColor = colors.surfaceContainerLow,
                    contentColor = colors.onSurface,
                    rows = listOf(
                        { SettingsAction(R.string.settings_export_data, onClick = onExport) },
                        { SettingsAction(R.string.settings_import_data, onClick = onImport) },
                    ),
                )
            }
        }
    }

    when (choiceMenu) {
        ChoiceMenu.Theme -> SettingsChoiceDialog(
            title = stringResource(R.string.appearance_theme),
            options = ThemeChoices,
            selectedValue = appearance.mode.ordinal,
            onDismiss = { choiceMenu = null },
            onSelect = { onSelectTheme(ClockThemeMode.entries[it]) },
        )
        ChoiceMenu.Palette -> SettingsChoiceDialog(
            title = stringResource(R.string.appearance_color_palette),
            options = PaletteChoices,
            selectedValue = appearance.palette.ordinal,
            onDismiss = { choiceMenu = null },
            onSelect = { onSelectPalette(ClockPalette.entries[it]) },
            trailingContent = { PaletteSwatches(ClockPalette.entries[it]) },
        )
        ChoiceMenu.DefaultTab -> SettingsChoiceDialog(
            title = stringResource(CommonsR.string.default_tab_to_open),
            options = DefaultTabChoices,
            selectedValue = state.defaultTab,
            onDismiss = { choiceMenu = null },
            onSelect = onSelectDefaultTab,
        )
        ChoiceMenu.FirstDayOfWeek -> SettingsChoiceDialog(
            title = stringResource(CommonsR.string.start_week_on),
            options = FirstDayOfWeekChoices,
            selectedValue = state.firstDayOfWeek,
            onDismiss = { choiceMenu = null },
            onSelect = onSelectFirstDayOfWeek,
        )
        null -> Unit
    }
}

@Composable
private fun SettingsConnectedSection(
    @StringRes title: Int,
    headingColor: Color,
    containerColor: Color,
    contentColor: Color,
    rows: List<@Composable () -> Unit>,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SettingsHeading(title, headingColor)
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            rows.forEachIndexed { index, row ->
                SettingsConnectedRow(
                    color = containerColor,
                    contentColor = contentColor,
                    first = index == 0,
                    last = index == rows.lastIndex,
                    content = row,
                )
            }
        }
    }
}

@Composable
private fun SettingsHeading(@StringRes title: Int, color: Color, emphasized: Boolean = false) {
    Text(
        text = stringResource(title),
        modifier = Modifier.padding(horizontal = 20.dp).semantics { heading() },
        style = if (emphasized) {
            MaterialTheme.typography.titleLargeEmphasized
        } else {
            MaterialTheme.typography.titleMediumEmphasized
        },
        color = color,
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun AppearancePanel(
    appearance: ClockAppearance,
    onChooseTheme: () -> Unit,
    onChoosePalette: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 44.dp, topEnd = 44.dp, bottomStart = 28.dp, bottomEnd = 28.dp),
        color = colors.primary,
        contentColor = colors.onPrimary,
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(CommonsR.string.color_customization),
                    modifier = Modifier.weight(1f).semantics { heading() },
                    style = MaterialTheme.typography.headlineMediumEmphasized,
                )
                Surface(
                    shape = MaterialShapes.Cookie6Sided.toShape(),
                    color = colors.primaryContainer,
                    contentColor = colors.onPrimaryContainer,
                ) {
                    Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        Icon(painterResource(CommonsR.drawable.ic_edit_vector), contentDescription = null)
                    }
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                SettingsConnectedRow(colors.surfaceContainerLow, colors.onSurface, first = true) {
                    SettingsAction(
                        label = R.string.appearance_theme,
                        summary = stringResource(appearance.mode.label),
                        onClick = onChooseTheme,
                    )
                }
                SettingsConnectedRow(colors.surfaceContainerLow, colors.onSurface, last = true) {
                    SettingsAction(
                        label = R.string.appearance_color_palette,
                        summary = stringResource(appearance.palette.label),
                        trailingContent = { PaletteSwatches(appearance.palette) },
                        onClick = onChoosePalette,
                    )
                }
            }
        }
    }
}

@Composable
private fun PaletteSwatches(palette: ClockPalette) {
    val mode = LocalClockAppearance.current.mode
    val scheme = LocalContext.current.clockColorScheme(palette, mode.isDark(isSystemInDarkTheme()))
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(14.dp).background(scheme.primary, CircleShape))
        Box(Modifier.size(14.dp).background(scheme.secondary, CircleShape))
        Box(Modifier.size(14.dp).background(scheme.tertiary, CircleShape))
    }
}

@Composable
private fun SettingsConnectedRow(
    color: Color,
    contentColor: Color,
    first: Boolean = false,
    last: Boolean = false,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = connectedRowShape(first = first, last = last),
        color = color,
        contentColor = contentColor,
        content = content,
    )
}

private val SettingsRowModifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)

@Composable
private fun SettingsAction(
    @StringRes label: Int,
    summary: String? = null,
    summaryColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    trailingContent: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    Row(
        modifier = SettingsRowModifier
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(label), style = MaterialTheme.typography.titleMedium)
            summary?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodyMedium,
                    color = summaryColor,
                )
            }
        }
        trailingContent?.invoke()
        Icon(
            painter = painterResource(CommonsR.drawable.ic_chevron_right_vector),
            contentDescription = null,
            modifier = Modifier.size(20.dp),
            tint = LocalContentColor.current.copy(alpha = 0.54f),
        )
    }
}

@Composable
private fun SettingsToggle(
    @StringRes label: Int,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = SettingsRowModifier
            .toggleable(value = checked, role = Role.Switch, onValueChange = onCheckedChange)
            .padding(horizontal = 20.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
        ClockSwitch(checked = checked, onCheckedChange = null)
    }
}
