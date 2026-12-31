package org.fossify.clock.activities

import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.os.SystemClock
import android.provider.AlarmClock
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fossify.clock.R
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.getFormattedTime
import org.fossify.clock.extensions.timerHelper
import org.fossify.clock.helpers.ALARM_ID
import org.fossify.clock.helpers.MAX_SNOOZE_MINUTES
import org.fossify.clock.helpers.canShowNotification
import org.fossify.clock.helpers.getPassedSeconds
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.Reminder
import org.fossify.clock.models.Timer
import org.fossify.clock.services.AlarmService
import org.fossify.clock.services.RingingState
import org.fossify.clock.ui.alarm.RingingAlarmScreen
import org.fossify.clock.ui.dialogs.REPEATED_TAP_MILLIS
import org.fossify.clock.ui.dialogs.showReminderDurationDialog
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.commons.extensions.getFormattedDuration
import org.fossify.commons.helpers.MINUTE_SECONDS
import org.fossify.commons.helpers.isOreoMr1Plus

/**
 * Shows the alarm that rings, if there is one. For the app this is the only way to stop it when notifications are
 * blocked. A finished timer can also be stopped in the list of timers, so it is shown only if they are.
 */
internal fun Context.openRingingAlarm() {
    val active = AlarmService.ringing.value.active ?: return
    if (active is Alarm || !canShowNotification(active)) {
        startActivity(Intent(this, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}

/** Shows the alarm or timer [AlarmService] is ringing for, then the next one, and closes when none is left. */
@Suppress("TooManyFunctions")
class AlarmActivity : SimpleActivity() {
    companion object {
        /** Whether the user sees it, so that a notification of what it shows would only cover it. */
        internal var isShown = false
            private set
    }

    private var reminder by mutableStateOf<Reminder?>(null)
    private val alarm get() = reminder as? Alarm
    private var time by mutableStateOf("")
    private var snoozeDialog by mutableStateOf<ComponentDialog?>(null)
    private var shownAt = 0L

    /** Dismissed or snoozed here, but the service may not have processed that yet. */
    private var handledKey: Any? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        showOverLockscreen()
        volumeControlStream = AudioManager.STREAM_ALARM
        lifecycleScope.launch {
            AlarmService.ringing.collect(::showRingingAlarm)
        }
        if (savedInstanceState?.getInt(ALARM_ID) == alarm?.id && AlarmService.ringing.value.audible == null) {
            snoozeAlarm()
        }
        setContent {
            // Leaving would hide the alarm but not stop it.
            BackHandler {}
            ClockTheme(window = window) {
                when (val reminder = reminder) {
                    is Alarm -> RingingAlarmScreen(
                        key = reminder.key,
                        label = reminder.label.ifEmpty { getString(org.fossify.commons.R.string.alarm) },
                        time = time,
                        actionsEnabled = snoozeDialog == null,
                        onSnooze = { if (!isRepeatedTap()) snoozeAlarm() },
                        onDismiss = { if (!isRepeatedTap()) handleAlarm(alarmController::stopAlarm) },
                    )
                    is Timer -> RingingAlarmScreen(
                        key = reminder.key,
                        label = reminder.label.ifEmpty { getString(R.string.timer) },
                        time = 0.getFormattedDuration(),
                        actionsEnabled = true,
                        onSnooze = null,
                        onDismiss = {
                            if (!isRepeatedTap()) handleReminder { timerHelper.dismissTimer(reminder.id!!) }
                        },
                    )
                    null -> Unit
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        isShown = true
    }

    override fun onStop() {
        isShown = false
        super.onStop()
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

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        if (snoozeDialog != null) {
            alarm?.let { outState.putInt(ALARM_ID, it.id) }
        }
    }

    override fun onDestroy() {
        if (snoozeDialog != null && !isChangingConfigurations) {
            alarm?.let { alarmController.resumeAlarm(it.id) }
        }
        super.onDestroy()
    }

    private fun showRingingAlarm(state: RingingState) {
        val reminders = state.alarms + state.timers
        if (reminders.none { it.key == handledKey }) {
            handledKey = null
        }

        val next = reminders.firstOrNull { it.key != handledKey }
        if (next == null || next.key != reminder?.key) {
            snoozeDialog?.dismiss()
            snoozeDialog = null
        }
        if (next == null) {
            finishActivity()
            return
        }

        if (next.key != reminder?.key) {
            shownAt = SystemClock.elapsedRealtime()
            time = getFormattedTime(
                passedSeconds = getPassedSeconds(),
                showSeconds = false,
                makeAmPmSmaller = false,
            ).toString()
        }
        reminder = next
    }

    /** The second tap of a double tap must not reach what has just replaced another alarm or timer. */
    private fun isRepeatedTap() = SystemClock.elapsedRealtime() - shownAt < REPEATED_TAP_MILLIS

    private fun snoozeAlarm() {
        val alarmId = alarm?.id ?: return
        if (config.useSameSnooze) {
            snoozeAlarmFor(config.snoozeMinutes)
        } else if (snoozeDialog == null) {
            alarmController.silenceAlarm(alarmId)
            snoozeDialog = showReminderDurationDialog(
                curSeconds = config.snoozeMinutes * MINUTE_SECONDS,
                maxSeconds = MAX_SNOOZE_MINUTES * MINUTE_SECONDS,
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

    private fun snoozeAlarmFor(minutes: Int) = handleAlarm {
        alarmController.snoozeAlarm(it, minutes.coerceIn(1, MAX_SNOOZE_MINUTES))
    }

    private fun handleAlarm(action: (alarmId: Int) -> Unit) {
        val alarmId = alarm?.id ?: return
        handleReminder { action(alarmId) }
    }

    private fun handleReminder(action: () -> Unit) {
        val key = reminder?.key ?: return
        if (key == handledKey) return
        handledKey = key
        action()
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
        isShown = false // What rings from now on needs a notification that opens this again.
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
