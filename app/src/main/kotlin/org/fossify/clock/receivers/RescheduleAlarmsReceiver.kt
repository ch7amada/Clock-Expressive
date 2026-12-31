package org.fossify.clock.receivers

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.goAsync
import org.fossify.clock.extensions.timerHelper
import org.fossify.clock.helpers.RestoreAgent
import org.fossify.clock.helpers.Stopwatch
import org.fossify.clock.services.updateRunningTimers

/**
 * Receiver responsible for rescheduling alarms and running timers in background.
 */
class RescheduleAlarmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // Other apps can send anything here.
        if (intent.action !in ACTIONS) return
        val clockChanged = intent.action == Intent.ACTION_TIME_CHANGED ||
            intent.action == Intent.ACTION_TIMEZONE_CHANGED
        if (RestoreAgent.postponeReschedule(context, clockChanged)) return

        goAsync {
            context.alarmController.rescheduleEnabledAlarms(clockChanged)
            context.timerHelper.reconcile()
            updateRunningTimers(context)
            if (intent.action == Intent.ACTION_TIME_CHANGED) {
                Stopwatch.reanchor()
            }
        }
    }

    private companion object {
        /** The same as in the manifest. */
        val ACTIONS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
        )
    }
}
