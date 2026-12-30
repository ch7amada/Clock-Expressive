package org.fossify.clock.helpers

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import org.fossify.clock.R
import org.fossify.clock.activities.AlarmActivity
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.getHideTimerPendingIntent
import org.fossify.clock.extensions.getOpenTimerTabIntent
import org.fossify.clock.models.Timer
import org.fossify.commons.extensions.notificationManager
import org.fossify.commons.helpers.SILENT

private const val CHANNEL_ID = "finished_timers"
private const val FALLBACK_CHANNEL_PREFIX = "timer_fallback_"

/** Until version 1.6 the system rang, with a channel for every timer. Later test versions had shared ones. */
private const val OLD_CHANNEL_PREFIX = "simple_timer_channel_"
private const val OLD_SHARED_CHANNEL_PREFIX = "finished_timer_"

internal fun isOldTimerChannel(id: String) =
    id.startsWith(OLD_CHANNEL_PREFIX) || id.startsWith(OLD_SHARED_CHANNEL_PREFIX)

/** Whether [id] was created for a timer with [soundUri]. The ids in backups may belong to other timers here. */
internal fun isChannelForSound(id: String, soundUri: String) =
    id.startsWith("$OLD_CHANNEL_PREFIX${soundUri.takeUnless { it == SILENT }.orEmpty()}_")

/** What an old channel with these settings sounded like. A channel of low importance neither sounds nor vibrates. */
internal fun Timer.withChannelSettings(importance: Int, sound: String?, vibrates: Boolean): Timer {
    val alerts = importance >= NotificationManager.IMPORTANCE_DEFAULT
    return copy(soundUri = sound?.takeIf { alerts && it.isNotEmpty() } ?: SILENT, vibrate = alerts && vibrates)
}

/** Notifications of finished timers. They are silent, as [org.fossify.clock.services.AlarmService] rings. */
internal class TimerNotificationHelper(private val context: Context) {
    private val manager = context.notificationManager

    /** Only the timer that [isRinging] pops up, or opens the ringing screen if the phone is locked. */
    fun buildFinishedTimer(timer: Timer, isRinging: Boolean): Notification {
        createChannel(CHANNEL_ID)
        val builder = notificationBuilder(timer, CHANNEL_ID).setSilent(!isRinging)
        if (isRinging) {
            val intent = Intent(context, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            builder.setFullScreenIntent(
                PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE),
                true,
            )
        }
        return builder.build()
    }

    /**
     * For the case that Android refuses the service. The system then plays the sound, but not reliably: not during a
     * call, nor within a second of another sound of this app.
     */
    fun showFallback(timer: Timer) {
        val hasSound = timer.soundUri != SILENT
        val channelId = "$FALLBACK_CHANNEL_PREFIX${hasSound}_${timer.vibrate}"
        createChannel(channelId) {
            if (hasSound) {
                setSound(
                    Settings.System.DEFAULT_ALARM_ALERT_URI,
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
            }
            enableVibration(timer.vibrate)
        }
        val notification = notificationBuilder(timer, channelId)
            .setTimeoutAfter(context.config.timerMaxReminderSecs * 1000L)
            .build()
        notification.flags = notification.flags or Notification.FLAG_INSISTENT
        manager.notify(timer.id!!, notification)
    }

    /** Deletes the old channels. What the user changed there moves to the timers, which are returned with it. */
    fun replaceOldChannels(timers: List<Timer>, save: (Timer) -> Unit): List<Timer> {
        val channels = manager.notificationChannels.filter { isOldTimerChannel(it.id) }.associateBy { it.id }
        if (channels.isEmpty()) return timers
        val updatedTimers = timers.map { timer ->
            val channel = channels[timer.channelId]?.takeIf { isChannelForSound(it.id, timer.soundUri) }
                ?: return@map timer
            val updated = timer.withChannelSettings(
                importance = channel.importance,
                sound = channel.sound?.toString(),
                vibrates = channel.shouldVibrate(),
            )
            if (updated.soundUri == timer.soundUri) updated else updated.copy(soundTitle = getSoundTitle(updated))
        }
        (updatedTimers - timers).forEach(save)
        channels.keys.forEach(manager::deleteNotificationChannel)
        return updatedTimers
    }

    private fun getSoundTitle(timer: Timer) = if (timer.soundUri == SILENT) {
        context.getString(org.fossify.commons.R.string.no_sound)
    } else {
        // A missing title is no reason not to ring.
        runCatching { RingtoneManager.getRingtone(context, timer.soundUri.toUri()).getTitle(context) }
            .getOrNull().orEmpty()
    }

    private fun notificationBuilder(timer: Timer, channelId: String): NotificationCompat.Builder {
        val id = timer.id!!
        val dismissIntent = context.getHideTimerPendingIntent(id)
        return NotificationCompat.Builder(context, channelId)
            .setContentTitle(timer.label.ifEmpty { context.getString(R.string.timer) })
            .setContentText(context.getString(R.string.time_expired))
            .setSmallIcon(R.drawable.ic_hourglass_vector)
            .setContentIntent(context.getOpenTimerTabIntent(id))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_LIGHTS)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(
                org.fossify.commons.R.drawable.ic_cross_vector,
                context.getString(org.fossify.commons.R.string.dismiss),
                dismissIntent,
            )
            // Also sent when the notification times out.
            .setDeleteIntent(dismissIntent)
    }

    private fun createChannel(id: String, setUp: NotificationChannel.() -> Unit = {}) {
        val name = context.getString(R.string.time_expired)
        val channel = NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
            setBypassDnd(true)
            setSound(null, null)
            setUp()
        }
        // Does nothing but update the name if the channel exists, so changes of the user stay.
        manager.createNotificationChannel(channel)
    }
}
