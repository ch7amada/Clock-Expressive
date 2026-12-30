package org.fossify.clock.activities

import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.config
import org.fossify.clock.helpers.ALARM_ID
import org.fossify.clock.ui.dialogs.showReminderDurationDialog
import org.fossify.commons.helpers.MINUTE_SECONDS

class SnoozeReminderActivity : AppCompatActivity() {
    private var alarmId = -1
    private var snoozed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        alarmId = intent.getIntExtra(ALARM_ID, -1)
        alarmController.silenceAlarm(alarmId)
        showReminderDurationDialog(
            curSeconds = config.snoozeTime * MINUTE_SECONDS,
            cancelCallback = ::finishActivity,
        ) {
            config.snoozeTime = it / MINUTE_SECONDS
            snoozed = true
            alarmController.snoozeAlarm(alarmId, config.snoozeTime)
            finishActivity()
        }
    }

    override fun onDestroy() {
        if (!snoozed) {
            alarmController.resumeAlarm(alarmId)
        }
        super.onDestroy()
    }

    private fun finishActivity() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }
}
