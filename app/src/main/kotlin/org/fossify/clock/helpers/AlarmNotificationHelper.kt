package org.fossify.clock.helpers

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import org.fossify.clock.R
import org.fossify.clock.activities.AlarmActivity
import org.fossify.clock.extensions.getFormattedTime
import org.fossify.clock.extensions.getOpenAlarmTabIntent
import org.fossify.clock.extensions.getSnoozePendingIntent
import org.fossify.clock.extensions.getStopAlarmPendingIntent
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.Reminder
import org.fossify.commons.extensions.notificationManager

/** Whether the user sees the notification of [reminder] while it rings. */
internal fun Context.canShowNotification(reminder: Reminder): Boolean {
    val channelId = if (reminder is Alarm) ALARM_NOTIFICATION_CHANNEL_ID else FINISHED_TIMERS_CHANNEL_ID
    val importance = notificationManager.getNotificationChannel(channelId)?.importance
    return notificationManager.areNotificationsEnabled() && importance != NotificationManager.IMPORTANCE_NONE
}

/**
 * Helper class to handle alarm notifications in the app.
 * This includes creating notification channels, building notifications for active alarms,
 * and posting notifications for missed alarms.
 */
class AlarmNotificationHelper(private val context: Context) {

    /**
     * Builds and returns the active alarm notification to be shown in the foreground service.
     */
    fun buildActiveAlarmNotification(alarm: Alarm): Notification {
        val channelId = ALARM_NOTIFICATION_CHANNEL_ID
        val channel = NotificationChannel(
            channelId,
            context.getString(org.fossify.commons.R.string.alarm),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            setBypassDnd(true)
            setSound(null, null)
        }

        context.notificationManager.createNotificationChannel(channel)

        val contentTitle = alarm.label.ifEmpty {
            context.getString(org.fossify.commons.R.string.alarm)
        }

        val contentText = context.getFormattedTime(
            passedSeconds = alarm.timeInMinutes * 60,
            showSeconds = false,
            makeAmPmSmaller = false
        )

        val reminderIntent = Intent(context, AlarmActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(ALARM_ID, alarm.id)
        }

        val pendingIntent = PendingIntent.getActivity(
            context, alarm.id, reminderIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val dismissIntent = context.getStopAlarmPendingIntent(alarm)
        val snoozeIntent = context.getSnoozePendingIntent(alarm)

        return NotificationCompat.Builder(context, channelId)
            .setContentTitle(contentTitle)
            .setContentText(contentText)
            .setSmallIcon(R.drawable.ic_alarm_vector)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setDefaults(NotificationCompat.DEFAULT_LIGHTS)
            .addAction(
                org.fossify.commons.R.drawable.ic_snooze_vector,
                context.getString(org.fossify.commons.R.string.snooze),
                snoozeIntent
            )
            .addAction(
                org.fossify.commons.R.drawable.ic_cross_vector,
                context.getString(org.fossify.commons.R.string.dismiss),
                dismissIntent
            )
            .setDeleteIntent(dismissIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setFullScreenIntent(pendingIntent, true)
            .build()
    }

    /**
     * Lets the system play silence for [notification], for which it pauses other sound until the notification is gone.
     * Android 15+ refuses the audio focus to services that were started in the background, as those of alarms are.
     */
    fun withSilentSound(notification: Notification): Notification {
        val channel = NotificationChannel(
            PAUSE_OTHER_SOUND_CHANNEL_ID,
            context.getString(org.fossify.commons.R.string.alarm),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            setBypassDnd(true)
            val name = context.resources.getResourceEntryName(R.raw.silence)
            setSound(
                "${ContentResolver.SCHEME_ANDROID_RESOURCE}://${context.packageName}/raw/$name".toUri(),
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
        }
        context.notificationManager.createNotificationChannel(channel)
        return Notification.Builder.recoverBuilder(context, notification)
            .setChannelId(PAUSE_OTHER_SOUND_CHANNEL_ID)
            .build()
            .apply { flags = flags or Notification.FLAG_INSISTENT }
    }

    /**
     * Keeps [notification] from covering the ringing screen, which shows the same. This is what
     * [NotificationCompat.Builder.setSilent] does: a group is to alert for it, but there is none.
     */
    fun withoutPopUp(notification: Notification): Notification =
        Notification.Builder.recoverBuilder(context, notification)
            .setGroup(NotificationCompat.GROUP_KEY_SILENT)
            .setGroupAlertBehavior(Notification.GROUP_ALERT_SUMMARY)
            .build()

    /**
     * Creates the missed alarm notification channel.
     */
    private fun createMissedAlarmNotificationChannel() {
        val channel = NotificationChannel(
            MISSED_ALARM_NOTIFICATION_CHANNEL_ID,
            context.getString(R.string.missed_alarm),
            NotificationManager.IMPORTANCE_DEFAULT
        ).apply {
            setSound(null, null)
        }

        context.notificationManager.createNotificationChannel(channel)
    }

    /**
     * Posts a notification for a missed alarm (auto-dismissed).
     */
    fun postMissedAlarmNotification(missedAlarm: Alarm) {
        createMissedAlarmNotificationChannel()
        val replacedTime = context.getFormattedTime(
            passedSeconds = missedAlarm.timeInMinutes * 60,
            showSeconds = false,
            makeAmPmSmaller = false
        )
        val contentIntent = context.getOpenAlarmTabIntent()
        val notification = NotificationCompat.Builder(context, MISSED_ALARM_NOTIFICATION_CHANNEL_ID)
            .setContentTitle(context.getString(R.string.missed_alarm))
            .setContentText(context.getString(R.string.alarm_timed_out))
            .setContentIntent(contentIntent)
            .setSubText(replacedTime)
            .setSmallIcon(R.drawable.ic_alarm_off_vector)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setShowWhen(false)
            .setAutoCancel(true)
            .build()

        context.notificationManager.notify(
            MISSED_ALARM_NOTIFICATION_TAG,
            missedAlarm.id,
            notification
        )
    }

    /**
     * Only for the moment between starting the service for an alarm that no longer exists and stopping it again.
     */
    fun buildPlaceholderNotification(): Notification {
        createMissedAlarmNotificationChannel()
        return NotificationCompat.Builder(context, MISSED_ALARM_NOTIFICATION_CHANNEL_ID)
            .setContentTitle(context.getString(org.fossify.commons.R.string.alarm))
            .setSmallIcon(R.drawable.ic_alarm_vector)
            .build()
    }
}
