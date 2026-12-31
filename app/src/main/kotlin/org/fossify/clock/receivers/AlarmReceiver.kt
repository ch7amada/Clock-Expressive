package org.fossify.clock.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.goAsync
import org.fossify.clock.helpers.ALARM_ID
import org.fossify.clock.helpers.IS_SNOOZE
import org.fossify.clock.helpers.RING_AT

/**
 * Receiver responsible for sounding alarms. It is also responsible for hiding the
 * upcoming alarm notification and scheduling the next occurrence.
 */
class AlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(ALARM_ID, -1)
        if (id == -1) return

        goAsync {
            context.alarmController.onAlarmTriggered(
                alarmId = id,
                isSnooze = intent.getBooleanExtra(IS_SNOOZE, false),
                ringAt = intent.getLongExtra(RING_AT, 0),
            )
        }
    }
}
