package org.fossify.clock.receivers

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.goAsync
import org.fossify.clock.extensions.timerHelper
import org.fossify.clock.helpers.RestoreAgent
import org.fossify.clock.helpers.Stopwatch
import org.fossify.clock.helpers.areAlarmsReadable
import org.fossify.clock.services.startStopwatchService
import org.fossify.clock.services.updateRunningTimers
import org.fossify.commons.extensions.isCredentialStorageAvailable

/**
 * Receiver responsible for rescheduling alarms and running timers in background.
 */
class RescheduleAlarmsReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        // Other apps can send anything here.
        if (intent.action !in ACTIONS) return
        val clockChanged = intent.action == Intent.ACTION_TIME_CHANGED
        goAsync {
            RestoreAgent.rescheduleWhenComplete(context, clockChanged) {
                if (!context.areAlarmsReadable()) return@rescheduleWhenComplete
                context.alarmController.rescheduleEnabledAlarms(clockChanged)
                // The rest follows with BOOT_COMPLETED, which comes when the phone is unlocked.
                if (!context.isCredentialStorageAvailable) return@rescheduleWhenComplete
                context.config.copyForLockedPhone()
                context.timerHelper.reconcile()
                updateRunningTimers(context)
                // Also after a boot, before the clock may be changed.
                Stopwatch.reanchor()
                // A restart or an update has ended the service. Otherwise the user may have swiped it away.
                if (intent.action in RESTARTS && Stopwatch.state == Stopwatch.State.RUNNING) {
                    startStopwatchService(context)
                }
            }
        }
    }

    private companion object {
        val RESTARTS = setOf(
            Intent.ACTION_BOOT_COMPLETED,
            Intent.ACTION_MY_PACKAGE_REPLACED,
            "android.intent.action.QUICKBOOT_POWERON",
            "com.htc.intent.action.QUICKBOOT_POWERON",
        )

        /** The same as in the manifest. */
        val ACTIONS = RESTARTS + setOf(
            Intent.ACTION_LOCKED_BOOT_COMPLETED,
            Intent.ACTION_TIMEZONE_CHANGED,
            Intent.ACTION_TIME_CHANGED,
            AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
        )
    }
}
