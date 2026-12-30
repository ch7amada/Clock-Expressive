package org.fossify.clock.receivers

import android.annotation.SuppressLint
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.goAsync
import org.fossify.clock.extensions.timerHelper
import org.fossify.clock.services.updateRunningTimers

/**
 * Receiver responsible for rescheduling alarms and running timers in background.
 */
class RescheduleAlarmsReceiver : BroadcastReceiver() {

    @SuppressLint("UnsafeProtectedBroadcastReceiver")
    override fun onReceive(context: Context, intent: Intent) {
        goAsync {
            context.alarmController.rescheduleEnabledAlarms()
            context.timerHelper.reconcile()
            updateRunningTimers(context)
        }
    }
}
