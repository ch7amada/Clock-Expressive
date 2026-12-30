package org.fossify.clock.activities

import android.os.Bundle
import android.view.WindowManager
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.config
import org.fossify.clock.helpers.ALARM_ID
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
            finishActivity()
            return
        }

        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        lifecycleScope.launch {
            AlarmService.ringing.collect {
                if (!isRinging()) {
                    isAlarmOver = true
                    finishActivity()
                }
            }
        }
        alarmController.silenceAlarm(alarmId)
        showReminderDurationDialog(
            curSeconds = config.snoozeTime * MINUTE_SECONDS,
            cancelCallback = ::finishActivity,
        ) {
            config.snoozeTime = it / MINUTE_SECONDS
            isAlarmOver = true
            alarmController.snoozeAlarm(alarmId, config.snoozeTime)
            finishActivity()
        }
    }

    override fun onDestroy() {
        // Even if it does not seem to ring: after its process died, this brings the alarm back right away.
        if (!isAlarmOver && alarmId != -1 && !isChangingConfigurations) {
            alarmController.resumeAlarm(alarmId)
        }
        super.onDestroy()
    }

    private fun isRinging() = AlarmService.ringing.value.alarms.any { it.id == alarmId }

    private fun finishActivity() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
