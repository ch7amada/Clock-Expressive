package org.fossify.clock.activities

import android.content.Intent
import android.os.Bundle
import android.provider.AlarmClock
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.activity.compose.setContent
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.WindowCompat
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.dbHelper
import org.fossify.clock.extensions.getFormattedTime
import org.fossify.clock.helpers.ALARM_ID
import org.fossify.clock.helpers.getPassedSeconds
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.AlarmEvent
import org.fossify.clock.services.AlarmService
import org.fossify.clock.ui.alarm.RingingAlarmScreen
import org.fossify.clock.ui.dialogs.showReminderDurationDialog
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.commons.helpers.MINUTE_SECONDS
import org.fossify.commons.helpers.isOreoMr1Plus
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode

class AlarmActivity : SimpleActivity() {
    private var alarm by mutableStateOf<Alarm?>(null)
    private var labelText by mutableStateOf("")
    private var timeText by mutableStateOf("")
    private var snoozePickerOpen by mutableStateOf(false)
    private var actionDispatched by mutableStateOf(false)
    private var snoozeDialog: ComponentDialog? = null
    private var eventBusRegistered = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        showOverLockscreen()

        val id = intent.getIntExtra(ALARM_ID, -1)
        val ringingAlarm = resolveAlarm(id)
        if (ringingAlarm == null) {
            finish()
            return
        }
        bindAlarm(ringingAlarm)

        EventBus.getDefault().register(this)
        eventBusRegistered = true
        setContent {
            ClockTheme(window = window) {
                RingingAlarmScreen(
                    alarmId = alarm?.id ?: -1,
                    label = labelText,
                    time = timeText,
                    actionsEnabled = !snoozePickerOpen && !actionDispatched,
                    onSnooze = { snoozeAlarm() },
                    onDismiss = { if (!snoozePickerOpen) dismissAlarmAndFinish() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        showOverLockscreen()
        when (intent.action) {
            AlarmClock.ACTION_DISMISS_ALARM -> dismissAlarmAndFinish()
            AlarmClock.ACTION_SNOOZE_ALARM -> {
                val durationMinutes = intent.getIntExtra(AlarmClock.EXTRA_ALARM_SNOOZE_DURATION, -1)
                if (durationMinutes == -1) {
                    snoozeAlarm()
                } else {
                    snoozeAlarm(durationMinutes)
                }
            }

            else -> {
                val newAlarmId = intent.getIntExtra(ALARM_ID, -1)
                val targetAlarm = resolveAlarm(newAlarmId)
                if (targetAlarm != null && targetAlarm.id != alarm?.id) {
                    switchToAlarm(targetAlarm)
                }
            }
        }
    }

    override fun onDestroy() {
        snoozeDialog?.dismiss()
        snoozeDialog = null
        if (eventBusRegistered) {
            EventBus.getDefault().unregister(this)
            eventBusRegistered = false
        }
        super.onDestroy()
    }

    private fun resolveAlarm(alarmId: Int): Alarm? {
        if (alarmId != -1) {
            return dbHelper.getAlarmWithId(alarmId)
                ?: AlarmService.currentActiveAlarm()?.takeIf { it.id == alarmId }
        }
        return AlarmService.currentActiveAlarm()
    }

    private fun bindAlarm(ringingAlarm: Alarm) {
        alarm = ringingAlarm
        labelText = ringingAlarm.label.ifEmpty {
            getString(org.fossify.commons.R.string.alarm)
        }
        timeText = getFormattedTime(
            passedSeconds = getPassedSeconds(),
            showSeconds = false,
            makeAmPmSmaller = false,
        ).toString()
    }

    private fun switchToAlarm(nextAlarm: Alarm) {
        snoozeDialog?.dismiss()
        snoozeDialog = null
        snoozePickerOpen = false
        actionDispatched = false
        bindAlarm(nextAlarm)
    }

    private fun snoozeAlarm(overrideSnoozeDuration: Int? = null) {
        val alarmId = alarm?.id ?: return
        if (actionDispatched || isFinishing) return

        if (overrideSnoozeDuration != null) {
            dismissAlarmAndFinish(overrideSnoozeDuration)
        } else if (snoozePickerOpen) {
            return
        } else if (config.useSameSnooze) {
            dismissAlarmAndFinish(config.snoozeTime)
        } else {
            snoozePickerOpen = true
            alarmController.silenceAlarm(alarmId)
            snoozeDialog = showReminderDurationDialog(
                curSeconds = config.snoozeTime * MINUTE_SECONDS,
                cancelOnTouchOutside = false,
                ignoreInputMillis = SNOOZE_DIALOG_TAP_GUARD_MS,
                cancelCallback = {
                    snoozeDialog = null
                    snoozePickerOpen = false
                    if (!actionDispatched && !isFinishing && alarm?.id == alarmId) {
                        alarmController.resumeAlarm(alarmId)
                    }
                },
                callback = {
                    snoozeDialog = null
                    snoozePickerOpen = false
                    if (!actionDispatched && !isFinishing && alarm?.id == alarmId) {
                        config.snoozeTime = it / MINUTE_SECONDS
                        dismissAlarmAndFinish(config.snoozeTime)
                    }
                },
            )
        }
    }

    private fun dismissAlarmAndFinish(snoozeMinutes: Int = -1) {
        val alarmId = alarm?.id ?: return
        if (actionDispatched || isFinishing) return

        val hasQueued = AlarmService.hasQueuedAlarm(excludingId = alarmId)
        actionDispatched = true
        snoozeDialog?.dismiss()
        snoozeDialog = null
        snoozePickerOpen = false
        if (snoozeMinutes != -1) {
            alarmController.snoozeAlarm(alarmId, snoozeMinutes)
        } else {
            alarmController.stopAlarm(alarmId)
        }
        if (!hasQueued) {
            finishActivity()
        }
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

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onAlarmStoppedEvent(event: AlarmEvent.Stopped) {
        if (event.alarmId == alarm?.id && !actionDispatched && !isFinishing) {
            if (AlarmService.hasQueuedAlarm(excludingId = event.alarmId)) {
                actionDispatched = true
                snoozeDialog?.dismiss()
                snoozeDialog = null
                snoozePickerOpen = false
            } else {
                actionDispatched = true
                finishActivity()
            }
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onAlarmActiveChangedEvent(event: AlarmEvent.ActiveChanged) {
        if (isFinishing) return
        val nextAlarm = resolveAlarm(event.alarmId)
        if (nextAlarm != null) {
            switchToAlarm(nextAlarm)
        } else {
            actionDispatched = true
            finishActivity()
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onAllAlarmsStoppedEvent(@Suppress("unused") event: AlarmEvent.AllStopped) {
        if (!isFinishing) {
            actionDispatched = true
            finishActivity()
        }
    }

    private fun finishActivity() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    companion object {
        internal const val SNOOZE_DIALOG_TAP_GUARD_MS = 500L
    }
}
