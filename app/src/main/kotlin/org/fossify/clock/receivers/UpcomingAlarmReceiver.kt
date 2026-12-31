package org.fossify.clock.receivers

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import org.fossify.clock.R
import org.fossify.clock.extensions.UPCOMING_NOTICE_MS
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.formatAlarmTriggerTime
import org.fossify.clock.extensions.getOpenAlarmTabIntent
import org.fossify.clock.extensions.getSkipUpcomingAlarmPendingIntent
import org.fossify.clock.extensions.goAsync
import org.fossify.clock.extensions.timerHelper
import org.fossify.clock.helpers.ALARM_ID
import org.fossify.clock.helpers.UPCOMING_ALARM_CHANNEL_ID
import org.fossify.clock.helpers.UPCOMING_ALARM_NOTIFICATION_ID
import org.fossify.commons.extensions.notificationManager

/**
 * Receiver responsible for showing a notification that allows users to skip an upcoming alarm.
 * This notification appears 10 minutes before (hardcoded) the alarm is scheduled to trigger.
 */
class UpcomingAlarmReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val alarmId = intent.getIntExtra(ALARM_ID, -1)
        if (alarmId == -1) {
            return
        }

        goAsync {
            showUpcomingAlarmNotification(context, alarmId)
            // On old versions this alarm can delay the one of a timer, see needsAlarmClock.
            context.timerHelper.reconcile()
        }
    }

    private fun showUpcomingAlarmNotification(context: Context, alarmId: Int) {
        // The alarm may have been turned off or skipped, or have rung, since this was scheduled.
        val ringAt = context.alarmController.getNextScheduledAlarm()
            ?.takeIf { it.alarm.id == alarmId }?.triggerTimeMillis ?: return
        if (ringAt - System.currentTimeMillis() > UPCOMING_NOTICE_MS + MINUTE_MILLIS) return
        val alarmString = context.formatAlarmTriggerTime(ringAt)
        val notificationManager = context.notificationManager
        NotificationChannel(
            UPCOMING_ALARM_CHANNEL_ID,
            context.getString(R.string.upcoming_alarm),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            setBypassDnd(true)
            setSound(null, null)
            notificationManager.createNotificationChannel(this)
        }

        val contentIntent = context.getOpenAlarmTabIntent()
        val dismissIntent = context.getSkipUpcomingAlarmPendingIntent(
            alarmId = alarmId,
            notificationId = UPCOMING_ALARM_NOTIFICATION_ID,
            ringAt = ringAt,
        )

        val notification = NotificationCompat.Builder(context, UPCOMING_ALARM_CHANNEL_ID)
            .setContentTitle(context.getString(R.string.upcoming_alarm))
            .setContentText(alarmString)
            .setSmallIcon(R.drawable.ic_alarm_vector)
            .setPriority(Notification.PRIORITY_LOW)
            .addAction(
                0,
                context.getString(org.fossify.commons.R.string.dismiss),
                dismissIntent,
            )
            .setContentIntent(contentIntent)
            .setSound(null)
            .setAutoCancel(true)
            .setChannelId(UPCOMING_ALARM_CHANNEL_ID)
            .build()

        notificationManager.notify(UPCOMING_ALARM_NOTIFICATION_ID, notification)
    }

    private companion object {
        const val MINUTE_MILLIS = 60_000L
    }
}
