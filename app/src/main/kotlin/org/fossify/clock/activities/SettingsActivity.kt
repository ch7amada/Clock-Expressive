package org.fossify.clock.activities

import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import org.fossify.clock.dialogs.ExportDataDialog
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.dbHelper
import org.fossify.clock.extensions.explainAlarmPermissions
import org.fossify.clock.extensions.timerDb
import org.fossify.clock.extensions.updateWidgets
import org.fossify.clock.helpers.DEFAULT_MAX_ALARM_REMINDER_SECS
import org.fossify.clock.helpers.DEFAULT_MAX_TIMER_REMINDER_SECS
import org.fossify.clock.helpers.MAX_SNOOZE_MINUTES
import org.fossify.clock.helpers.EXPORT_BACKUP_MIME_TYPE
import org.fossify.clock.helpers.ExportHelper
import org.fossify.clock.helpers.IMPORT_BACKUP_MIME_TYPES
import org.fossify.clock.helpers.ImportHelper
import org.fossify.clock.helpers.TimerHelper
import org.fossify.clock.helpers.readTimerClock
import org.fossify.clock.models.AlarmTimerBackup
import org.fossify.clock.ui.dialogs.showReminderDurationDialog
import org.fossify.clock.ui.settings.ClockSettingsScreen
import org.fossify.clock.ui.settings.ClockSettingsState
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.clock.ui.theme.applyResolvedWindowSurface
import org.fossify.clock.ui.theme.syncApplicationNightMode
import org.fossify.commons.extensions.formatMinutesToTimeString
import org.fossify.commons.extensions.formatSecondsToTimeString
import org.fossify.commons.extensions.hasThankYouUnlock
import org.fossify.commons.extensions.launchPurchaseThankYouIntent
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.ExportResult
import org.fossify.commons.helpers.MINUTE_SECONDS
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.helpers.isTiramisuPlus
import java.util.Locale
import kotlin.system.exitProcess
import org.fossify.commons.R as CommonsR

class SettingsActivity : SimpleActivity() {
    private var settings by mutableStateOf<ClockSettingsState?>(null)
    private val exportActivityResultLauncher =
        registerForActivityResult(ActivityResultContracts.CreateDocument(EXPORT_BACKUP_MIME_TYPE)) { uri ->
            if (uri == null) return@registerForActivityResult
            ensureBackgroundThread {
                exportData(uri)
            }
        }

    private val importActivityResultLauncher =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            ensureBackgroundThread {
                importData(uri)
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        takeIntent()
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        refreshSettings()
        setContent {
            ClockTheme(window = window) {
                settings?.let { state ->
                    ClockSettingsScreen(
                        state = state,
                        onBack = ::finish,
                        onSelectTheme = {
                            config.themeMode = it
                            syncApplicationNightMode(it)
                            applyResolvedWindowSurface()
                        },
                        onSelectPalette = { config.colorPalette = it },
                        onPurchaseThankYou = { launchPurchaseThankYouIntent() },
                        onChangeLanguage = {
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                launchChangeAppLanguageIntent()
                            }
                        },
                        onUseEnglish = {
                            config.useEnglish = it
                            exitProcess(0)
                        },
                        onUse24HourFormat = {
                            config.use24HourFormat = it
                            updateWidgets()
                            refreshSettings()
                        },
                        onSelectDefaultTab = {
                            config.defaultTab = it
                            refreshSettings()
                        },
                        onSelectFirstDayOfWeek = {
                            config.firstDayOfWeek = it
                            refreshSettings()
                        },
                        onKeepAwake = {
                            config.preventPhoneFromSleeping = it
                            refreshSettings()
                        },
                        onAlarmReminder = ::pickAlarmReminder,
                        onIncreaseVolume = {
                            config.increaseVolumeGradually = it
                            refreshSettings()
                        },
                        onUseSameSnooze = {
                            config.useSameSnooze = it
                            refreshSettings()
                        },
                        onSnoozeDuration = ::pickSnoozeDuration,
                        onTimerReminder = ::pickTimerReminder,
                        onExport = ::tryExportData,
                        onImport = ::tryImportData,
                    )
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        openRingingAlarm()
        refreshSettings()
    }

    private fun refreshSettings() {
        val locale = Locale.getDefault()
        val androidLanguageSettings = isTiramisuPlus()
        settings = ClockSettingsState(
            showPurchaseThankYou = resources.getBoolean(CommonsR.bool.is_google_play_build) && !hasThankYouUnlock(),
            language = locale.displayLanguage.takeIf { androidLanguageSettings },
            useEnglish = config.useEnglish.takeIf {
                !androidLanguageSettings && (config.wasUseEnglishToggled || locale.language != "en")
            },
            use24HourFormat = config.use24HourFormat,
            defaultTab = config.defaultTab,
            firstDayOfWeek = config.firstDayOfWeek,
            keepAwake = config.preventPhoneFromSleeping,
            alarmReminder = formatSecondsToTimeString(config.alarmMaxReminderSecs),
            increaseVolume = config.increaseVolumeGradually,
            useSameSnooze = config.useSameSnooze,
            snoozeDuration = formatMinutesToTimeString(config.snoozeMinutes),
            timerReminder = formatSecondsToTimeString(config.timerMaxReminderSecs),
        )
    }

    private fun pickAlarmReminder() {
        showReminderDurationDialog(
            curSeconds = config.alarmMaxReminderSecs,
            showSecondsForCustom = true,
        ) {
            config.alarmMaxReminderSecs = if (it != 0) it else DEFAULT_MAX_ALARM_REMINDER_SECS
            refreshSettings()
        }
    }

    private fun pickSnoozeDuration() {
        showReminderDurationDialog(
            curSeconds = config.snoozeMinutes * MINUTE_SECONDS,
            maxSeconds = MAX_SNOOZE_MINUTES * MINUTE_SECONDS,
        ) {
            config.snoozeTime = it / MINUTE_SECONDS
            refreshSettings()
        }
    }

    private fun pickTimerReminder() {
        showReminderDurationDialog(
            curSeconds = config.timerMaxReminderSecs,
            showSecondsForCustom = true,
        ) {
            config.timerMaxReminderSecs = if (it != 0) it else DEFAULT_MAX_TIMER_REMINDER_SECS
            refreshSettings()
        }
    }

    private fun exportData(outputUri: Uri) {
        val alarms = dbHelper.getAlarms()
        val clock = readTimerClock()
        val timers = timerDb.getTimers().map { it.copy(state = it.state.forBackup(clock)) }
        if (alarms.isEmpty() && timers.isEmpty()) {
            toast(org.fossify.commons.R.string.no_entries_for_exporting)
        } else {
            ExportHelper(this).exportData(
                backup = AlarmTimerBackup(alarms, timers),
                outputUri = outputUri,
            ) {
                toast(
                    when (it) {
                        ExportResult.EXPORT_OK -> org.fossify.commons.R.string.exporting_successful
                        else -> org.fossify.commons.R.string.exporting_failed
                    }
                )
            }
        }
    }

    private fun tryExportData() {
        ExportDataDialog(this, config.lastDataExportPath) { file ->
            try {
                exportActivityResultLauncher.launch(file.name)
            } catch (@Suppress("SwallowedException") _: ActivityNotFoundException) {
                toast(
                    id = org.fossify.commons.R.string.system_service_disabled,
                    length = Toast.LENGTH_LONG
                )
            }
        }
    }

    private fun tryImportData() {
        try {
            importActivityResultLauncher.launch(IMPORT_BACKUP_MIME_TYPES.toTypedArray())
        } catch (@Suppress("SwallowedException") _: ActivityNotFoundException) {
            toast(org.fossify.commons.R.string.system_service_disabled, Toast.LENGTH_LONG)
        }
    }

    private fun importData(uri: Uri) {
        val result = ImportHelper(
            context = this,
            alarmController = alarmController,
            timerHelper = TimerHelper(this)
        ).importData(uri)

        toast(
            when (result) {
                ImportHelper.ImportResult.IMPORT_OK -> org.fossify.commons.R.string.importing_successful
                ImportHelper.ImportResult.IMPORT_INCOMPLETE -> org.fossify.commons.R.string.no_new_entries_for_importing
                ImportHelper.ImportResult.IMPORT_FAIL -> org.fossify.commons.R.string.no_items_found
            }
        )
        if (result == ImportHelper.ImportResult.IMPORT_OK && dbHelper.getEnabledAlarms().isNotEmpty()) {
            runOnUiThread { if (!isFinishing && !isDestroyed) explainAlarmPermissions() }
        }
    }
}
