package org.fossify.clock.activities

import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.provider.AlarmClock
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.getFormattedTime
import org.fossify.clock.helpers.getPassedSeconds
import org.fossify.clock.models.Alarm
import org.fossify.clock.services.AlarmService
import org.fossify.clock.services.RingingState
import org.fossify.clock.ui.alarm.RingingAlarmScreen
import org.fossify.clock.ui.dialogs.REPEATED_TAP_MILLIS
import org.fossify.clock.ui.dialogs.showReminderDurationDialog
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.commons.helpers.MINUTE_SECONDS
import org.fossify.commons.helpers.isOreoMr1Plus

/** Shows the alarm [AlarmService] is ringing for, then the next one, and closes when none is left. */
class AlarmActivity : SimpleActivity() {
    private var alarm by mutableStateOf<Alarm?>(null)
    private var time by mutableStateOf("")
    private var snoozeDialog by mutableStateOf<ComponentDialog?>(null)
    private var shownAt = 0L

    /** Dismissed or snoozed here, but the service may not have processed that yet. */
    private var handledAlarmId: Int? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        showOverLockscreen()
        lifecycleScope.launch {
            AlarmService.ringing.collect(::showRingingAlarm)
        }
        setContent {
            ClockTheme(window = window) {
                alarm?.let { alarm ->
                    RingingAlarmScreen(
                        alarmId = alarm.id,
                        label = alarm.label.ifEmpty { getString(org.fossify.commons.R.string.alarm) },
                        time = time,
                        actionsEnabled = snoozeDialog == null,
                        onSnooze = { if (!isRepeatedTap()) snoozeAlarm() },
                        onDismiss = { if (!isRepeatedTap()) handleAlarm(alarmController::stopAlarm) },
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        when (intent.action) {
            AlarmClock.ACTION_DISMISS_ALARM -> handleAlarm(alarmController::stopAlarm)
            AlarmClock.ACTION_SNOOZE_ALARM -> {
                val minutes = intent.getIntExtra(AlarmClock.EXTRA_ALARM_SNOOZE_DURATION, -1)
                if (minutes == -1) snoozeAlarm() else snoozeAlarmFor(minutes)
            }
        }
    }

    override fun onDestroy() {
        if (snoozeDialog != null) {
            alarm?.let { alarmController.resumeAlarm(it.id) }
        }
        super.onDestroy()
    }

    private fun showRingingAlarm(state: RingingState) {
        if (state.alarms.none { it.id == handledAlarmId }) {
            handledAlarmId = null
        }

        val next = state.alarms.firstOrNull { it.id != handledAlarmId }
        if (next?.id != alarm?.id || next == null) {
            snoozeDialog?.dismiss()
            snoozeDialog = null
        }
        if (next == null) {
            finishActivity()
            return
        }

        if (next.id != alarm?.id) {
            shownAt = SystemClock.elapsedRealtime()
            time = getFormattedTime(
                passedSeconds = getPassedSeconds(),
                showSeconds = false,
                makeAmPmSmaller = false,
            ).toString()
        }
        alarm = next
    }

    /** The second tap of a double tap must not reach the alarm that has just replaced another one. */
    private fun isRepeatedTap() = SystemClock.elapsedRealtime() - shownAt < REPEATED_TAP_MILLIS

    private fun snoozeAlarm() {
        val alarmId = alarm?.id ?: return
        if (config.useSameSnooze) {
            snoozeAlarmFor(config.snoozeTime)
        } else if (snoozeDialog == null) {
            alarmController.silenceAlarm(alarmId)
            snoozeDialog = showReminderDurationDialog(
                curSeconds = config.snoozeTime * MINUTE_SECONDS,
                cancelCallback = {
                    snoozeDialog = null
                    alarmController.resumeAlarm(alarmId)
                },
                callback = {
                    snoozeDialog = null
                    config.snoozeTime = it / MINUTE_SECONDS
                    snoozeAlarmFor(config.snoozeTime)
                },
            )
        }
    }

    private fun snoozeAlarmFor(minutes: Int) = handleAlarm { alarmController.snoozeAlarm(it, minutes) }

    private fun handleAlarm(action: (alarmId: Int) -> Unit) {
        val alarmId = alarm?.id ?: return
        if (alarmId == handledAlarmId) return
        handledAlarmId = alarmId
        action(alarmId)
        showRingingAlarm(AlarmService.ringing.value)
    }

    private fun showOverLockscreen() {
        @Suppress("DEPRECATION")
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or
                WindowManager.LayoutParams.FLAG_DISMISS_KEYGUARD or
                WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED or
                WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON,
        )

        if (isOreoMr1Plus()) {
            setShowWhenLocked(true)
            setTurnScreenOn(true)
        }
    }

    private fun finishActivity() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
