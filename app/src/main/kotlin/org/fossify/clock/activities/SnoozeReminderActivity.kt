package org.fossify.clock.activities

import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.config
import org.fossify.clock.helpers.ALARM_ID
import org.fossify.clock.helpers.MAX_SNOOZE_MINUTES
import org.fossify.clock.services.AlarmService
import org.fossify.clock.ui.dialogs.showReminderDurationDialog
import org.fossify.commons.helpers.MINUTE_SECONDS

/** Asks how long to snooze an alarm that rings, and closes when that alarm ends in the meantime. */
class SnoozeReminderActivity : AppCompatActivity() {
    private var alarmId = -1

    /** Snoozed here or ended elsewhere. */
    private var isAlarmOver = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        alarmId = intent.getIntExtra(ALARM_ID, -1)
        if (!isRinging()) {
            // A restored picker outlived its process, and with it the sound. Only then is there an alarm to bring back.
            isAlarmOver = savedInstanceState == null
            finishActivity()
            return
        }

        lifecycleScope.launch {
            AlarmService.ringing.collect {
                keepScreenOn(it.audible?.id != alarmId)
                if (!isRinging()) {
                    isAlarmOver = true
                    finishActivity()
                }
            }
        }
        alarmController.silenceAlarm(alarmId)
        showReminderDurationDialog(
            curSeconds = config.snoozeMinutes * MINUTE_SECONDS,
            maxSeconds = MAX_SNOOZE_MINUTES * MINUTE_SECONDS,
            cancelCallback = ::finishActivity,
        ) {
            config.snoozeTime = it / MINUTE_SECONDS
            isAlarmOver = true
            alarmController.snoozeAlarm(alarmId, config.snoozeTime)
            finishActivity()
        }
    }

    override fun onDestroy() {
        if (!isAlarmOver && alarmId != -1 && !isChangingConfigurations) {
            alarmController.resumeAlarm(alarmId)
        }
        super.onDestroy()
    }

    private fun isRinging() = AlarmService.ringing.value.alarms.any { it.id == alarmId }

    /** Only while the alarm is silent. Nobody is looking once it had to ring again, and it does so with the screen off. */
    private fun keepScreenOn(keep: Boolean) {
        val flag = WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        window.setFlags(if (keep) flag else 0, flag)
    }

    private fun finishActivity() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
