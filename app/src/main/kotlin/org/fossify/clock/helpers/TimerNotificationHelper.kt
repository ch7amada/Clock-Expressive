package org.fossify.clock.helpers

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import org.fossify.clock.R
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.getHideTimerPendingIntent
import org.fossify.clock.extensions.getOpenTimerTabIntent
import org.fossify.clock.models.Timer
import org.fossify.commons.extensions.getProperPrimaryColor
import org.fossify.commons.extensions.grantReadUriPermission
import org.fossify.commons.extensions.notificationManager
import org.fossify.commons.helpers.SILENT

private const val CHANNEL_PREFIX = "finished_timer_"

/** Until version 1.6 every timer had a channel of its own. */
private const val OLD_CHANNEL_PREFIX = "simple_timer_channel_"

/** Timers with the same sound and vibration share a channel. */
internal fun finishedTimerChannelId(soundUri: String, vibrate: Boolean) = "$CHANNEL_PREFIX${vibrate}_$soundUri"

internal fun isFinishedTimerChannel(id: String) = id.startsWith(CHANNEL_PREFIX) || id.startsWith(OLD_CHANNEL_PREFIX)

/** Whether [id] was created for a timer with [soundUri]. The ids in backups may belong to other timers here. */
internal fun isOldTimerChannel(id: String, soundUri: String) =
    id.startsWith("$OLD_CHANNEL_PREFIX${soundUri.takeUnless { it == SILENT }.orEmpty()}_")

/** Notifications of finished timers. The system plays their sound, so no service has to run for them. */
internal class TimerNotificationHelper(private val context: Context) {
    private val manager = context.notificationManager

    /** While an alarm rings, a timer only shows up [quiet]ly and waits until it can be heard. */
    fun showFinishedTimer(timer: Timer, id: Int, quiet: Boolean) {
        val dismissIntent = context.getHideTimerPendingIntent(id)
        val notification = NotificationCompat.Builder(context, getChannelId(timer))
            .setContentTitle(timer.label.ifEmpty { context.getString(R.string.timer) })
            .setContentText(context.getString(R.string.time_expired))
            .setSmallIcon(R.drawable.ic_hourglass_vector)
            .setContentIntent(context.getOpenTimerTabIntent(id))
            .setDefaults(Notification.DEFAULT_LIGHTS)
            .setCategory(Notification.CATEGORY_EVENT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(
                org.fossify.commons.R.drawable.ic_cross_vector,
                context.getString(org.fossify.commons.R.string.dismiss),
                dismissIntent,
            )
            // Also sent when the notification times out.
            .setDeleteIntent(dismissIntent)
            .setSilent(quiet)
            .setTimeoutAfter(if (quiet) 0 else config.timerMaxReminderSecs * 1000L)
            .build()
        if (!quiet) {
            notification.flags = notification.flags or Notification.FLAG_INSISTENT
        }
        // An update neither ends the sound of the previous notification nor starts one on every version.
        manager.cancel(id)
        manager.notify(id, notification)
    }

    /** The timers whose notification is there, also if another process showed it. */
    fun getShownTimerIds(): List<Int> =
        manager.activeNotifications.filter { isFinishedTimerChannel(it.notification.channelId) }.map { it.id }

    /** Android brings a deleted channel back as the user left it, should a timer need it again. */
    fun deleteUnusedChannels(timers: List<Timer>) {
        val channels = manager.notificationChannels.associateBy { it.id }.filterKeys(::isFinishedTimerChannel)
        val used = buildSet {
            timers.forEach { timer ->
                add(finishedTimerChannelId(timer.soundUri, timer.vibrate))
                channels[timer.channelId]?.takeIf { isChangedByUser(it, timer) }?.let { add(it.id) }
            }
            // A timer whose sound does not work may use these.
            fallbackSounds().forEach { sound ->
                add(finishedTimerChannelId(sound.toString(), vibrate = true))
                add(finishedTimerChannelId(sound.toString(), vibrate = false))
            }
            manager.activeNotifications.forEach { add(it.notification.channelId) }
        }
        (channels.keys - used).forEach(manager::deleteNotificationChannel)
    }

    private val config get() = context.config

    private fun getChannelId(timer: Timer): String {
        val ownChannel = timer.channelId?.let(manager::getNotificationChannel)
        if (ownChannel != null && isChangedByUser(ownChannel, timer)) return ownChannel.id

        if (timer.soundUri == SILENT) return createChannel(timer, null)
        context.grantReadUriPermission(timer.soundUri)
        // Nobody would notice if the system could not play the sound, so look for one that works.
        val sounds = sequence {
            yield(timer.soundUri.toUri())
            yieldAll(fallbackSounds())
            RingtoneManager.getValidRingtoneUri(context)?.let { yield(it) }
        }
        sounds.filter(::isPlayable).forEach { sound ->
            try {
                return createChannel(timer, sound)
            } catch (e: SecurityException) {
                // The system checks whether this app may share the sound.
                Log.w("TimerNotificationHelper", "Sound cannot be shared", e)
            }
        }
        return createChannel(timer.copy(vibrate = true), null)
    }

    private fun fallbackSounds() =
        listOf(Settings.System.DEFAULT_ALARM_ALERT_URI, Settings.System.DEFAULT_RINGTONE_URI)

    private fun createChannel(timer: Timer, sound: Uri?): String {
        val id = finishedTimerChannelId(sound?.toString() ?: SILENT, timer.vibrate)
        val name = context.getString(R.string.timer)
        val channel = NotificationChannel(id, name, NotificationManager.IMPORTANCE_HIGH).apply {
            setBypassDnd(true)
            enableLights(true)
            lightColor = context.getProperPrimaryColor()
            setSound(
                sound,
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build(),
            )
            enableVibration(timer.vibrate)
        }
        // Does nothing but update the name if the channel exists, so changes of the user stay.
        manager.createNotificationChannel(channel)
        return id
    }

    /** An old channel is only worth keeping if it is not how the app created it. */
    private fun isChangedByUser(channel: NotificationChannel, timer: Timer): Boolean {
        val sound = timer.soundUri.takeUnless { it == SILENT }.orEmpty()
        return isOldTimerChannel(channel.id, timer.soundUri) && (
            channel.importance != NotificationManager.IMPORTANCE_HIGH ||
                channel.shouldVibrate() != timer.vibrate ||
                channel.sound?.toString().orEmpty() != sound
            )
    }

    // The player throws many kinds of exceptions, and whatever is wrong, the timer needs another sound.
    @Suppress("TooGenericExceptionCaught")
    private fun isPlayable(sound: Uri): Boolean {
        val player = MediaPlayer()
        return try {
            player.setDataSource(context, sound)
            player.prepare()
            true
        } catch (e: Exception) {
            Log.w("TimerNotificationHelper", "Sound cannot be played", e)
            false
        } finally {
            player.release()
        }
    }
}
