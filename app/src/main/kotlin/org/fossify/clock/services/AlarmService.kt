package org.fossify.clock.services

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioManager.STREAM_ALARM
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import androidx.core.net.toUri
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.fossify.clock.BuildConfig
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.dbHelper
import org.fossify.clock.helpers.ALARM_ID
import org.fossify.clock.helpers.ALARM_NOTIFICATION_ID
import org.fossify.clock.helpers.AlarmNotificationHelper
import org.fossify.clock.models.Alarm
import org.fossify.commons.extensions.notificationManager
import org.fossify.commons.helpers.SILENT
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * Sounds and vibrates for the first of the [ringing] alarms and shows its notification, which can dismiss or
 * snooze it and opens the ringing screen.
 */
class AlarmService : Service() {

    companion object {
        private const val INCREASE_VOLUME_DELAY = 300L
        private const val VIBRATION_PATTERN_TIMING = 500L

        /** Whoever falls asleep while choosing a snooze duration still has to be woken up. */
        private val MAX_SILENCE = 1.minutes

        const val ACTION_START_ALARM = "${BuildConfig.APPLICATION_ID}.START_ALARM"
        const val ACTION_STOP_ALARM = "${BuildConfig.APPLICATION_ID}.STOP_ALARM"
        const val ACTION_SILENCE_ALARM = "${BuildConfig.APPLICATION_ID}.SILENCE_ALARM"
        const val ACTION_RESUME_ALARM = "${BuildConfig.APPLICATION_ID}.RESUME_ALARM"

        private val mutableRinging = MutableStateFlow(RingingState())
        internal val ringing = mutableRinging.asStateFlow()
    }

    private var lastStartId = 0
    private var notificationId = ALARM_NOTIFICATION_ID
    private var mediaPlayer: MediaPlayer? = null
    private var gain = 1f
    private var vibrator: Vibrator? = null

    private lateinit var audioManager: AudioManager
    private lateinit var notificationHelper: AlarmNotificationHelper

    private val autoDismissHandler = Handler(Looper.getMainLooper())
    private val silenceHandler = Handler(Looper.getMainLooper())
    private val increaseVolumeHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        notificationHelper = AlarmNotificationHelper(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val alarmId = intent?.getIntExtra(ALARM_ID, -1) ?: -1
        val state = ringing.value
        when (intent?.action) {
            ACTION_START_ALARM -> startAlarm(alarmId)
            ACTION_STOP_ALARM -> update(state.stop(alarmId))
            ACTION_SILENCE_ALARM -> silence(alarmId)
            ACTION_RESUME_ALARM -> update(state.resume(alarmId))
            else -> update(state)
        }

        // If the process dies while an alarm rings, the system replays the commands and it rings again.
        return if (ringing.value.active != null) START_REDELIVER_INTENT else START_NOT_STICKY
    }

    private fun startAlarm(alarmId: Int) {
        val state = ringing.value
        val alarm = applicationContext.dbHelper.getAlarmWithId(alarmId)
        if (alarm == null && state.active == null) {
            // The alarm was deleted just before it was due. Android still crashes the app if a service started
            // with startForegroundService() ends without having called startForeground().
            startForeground(notificationId, notificationHelper.buildPlaceholderNotification())
        }
        update(if (alarm == null) state else state.start(alarm))
    }

    private fun silence(alarmId: Int) {
        update(ringing.value.silence(alarmId))
        silenceHandler.removeCallbacksAndMessages(null)
        silenceHandler.postDelayed({ update(ringing.value.resume(alarmId)) }, MAX_SILENCE.inWholeMilliseconds)
    }

    /** Brings notification, sound, vibration and auto-dismiss in line with [new]. */
    private fun update(new: RingingState) {
        val old = ringing.value
        mutableRinging.value = new

        if (new.audible?.id != old.audible?.id) {
            stopAlarmEffects()
        }

        val active = new.active
        if (active == null) {
            autoDismissHandler.removeCallbacksAndMessages(null)
            silenceHandler.removeCallbacksAndMessages(null)
            hideNotification()
            // A START that arrived in the meantime keeps the service alive.
            stopSelf(lastStartId)
            return
        }

        if (active.id != old.active?.id) {
            // The next alarm needs an id of its own to alert, an update of the current notification stays silent.
            val previousId = notificationId
            notificationId = if (previousId == ALARM_NOTIFICATION_ID) previousId + 1 else ALARM_NOTIFICATION_ID
            showNotification(notificationHelper.buildActiveAlarmNotification(active))
            notificationManager.cancel(previousId)
            startAutoDismiss(active)
        }
        if (new.audible != null && new.audible?.id != old.audible?.id) {
            startAlarmEffects(active)
        }
    }

    private fun showNotification(notification: Notification) {
        try {
            startForeground(notificationId, notification)
        } catch (_: IllegalStateException) {
            // Android 12+ may refuse this when it restarts the service after the process died. Ring anyway.
            notificationManager.notify(notificationId, notification)
        }
    }

    private fun hideNotification() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        notificationManager.cancel(notificationId)
    }

    private fun startAlarmEffects(alarm: Alarm) {
        if (alarm.soundUri != SILENT) {
            gain = 1f
            if (config.increaseVolumeGradually) {
                raiseVolume(
                    volume = audioManager.getStreamVolume(STREAM_ALARM),
                    startedAt = SystemClock.elapsedRealtime(),
                )
            }
            playFirstWorking(
                listOf(
                    { alarm.soundUri.toUri() },
                    { Settings.System.DEFAULT_ALARM_ALERT_URI },
                    { Settings.System.DEFAULT_RINGTONE_URI },
                    { RingtoneManager.getValidRingtoneUri(this) },
                ).iterator(),
            )
        }

        if (alarm.vibrate) {
            @Suppress("DEPRECATION")
            vibrator = getSystemService(VIBRATOR_SERVICE) as Vibrator
            vibrator?.vibrate(
                VibrationEffect.createWaveform(
                    longArrayOf(VIBRATION_PATTERN_TIMING, VIBRATION_PATTERN_TIMING),
                    0,
                ),
            )
        }
    }

    /** A sound may be deleted, unreadable or broken. The alarm then rings with the next one, also if it fails later. */
    private fun playFirstWorking(sounds: Iterator<() -> Uri?>) {
        mediaPlayer?.release()
        mediaPlayer = null
        while (mediaPlayer == null && sounds.hasNext()) {
            val player = MediaPlayer()
            try {
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                player.setDataSource(this, requireNotNull(sounds.next()()))
                player.isLooping = true
                player.setVolume(gain, gain)
                player.setOnErrorListener { _, _, _ ->
                    playFirstWorking(sounds)
                    true
                }
                player.prepare()
                player.start()
                mediaPlayer = player
            } catch (e: Exception) {
                e.printStackTrace()
                player.release()
            }
        }
    }

    /** Only turns up the player. The system volume belongs to the user and would stay changed if the process died. */
    private fun raiseVolume(volume: Int, startedAt: Long) {
        gain = gradualGain(
            volume = volume,
            maxVolume = audioManager.getStreamMaxVolume(STREAM_ALARM),
            elapsedMillis = SystemClock.elapsedRealtime() - startedAt,
        )
        mediaPlayer?.setVolume(gain, gain)
        if (gain < 1f) {
            increaseVolumeHandler.postDelayed({ raiseVolume(volume, startedAt) }, INCREASE_VOLUME_DELAY)
        }
    }

    private fun startAutoDismiss(alarm: Alarm) {
        autoDismissHandler.removeCallbacksAndMessages(null)
        autoDismissHandler.postDelayed({
            notificationHelper.postMissedAlarmNotification(alarm)
            alarmController.stopAlarm(alarm.id)
            // Ends the sound even if the STOP sent above could not be delivered.
            update(ringing.value.stop(alarm.id))
        }, config.alarmMaxReminderSecs.seconds.inWholeMilliseconds)
    }

    private fun stopAlarmEffects() {
        mediaPlayer?.release()
        mediaPlayer = null
        vibrator?.cancel()
        vibrator = null
        increaseVolumeHandler.removeCallbacksAndMessages(null)
    }

    override fun onDestroy() {
        super.onDestroy()
        update(RingingState())
    }

    override fun onBind(intent: Intent?) = null
}
