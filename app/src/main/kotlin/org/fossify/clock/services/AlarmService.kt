package org.fossify.clock.services

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioManager.STREAM_ALARM
import android.media.MediaPlayer
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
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
import kotlin.time.Duration.Companion.seconds

/**
 * Sounds and vibrates for the first of the [ringing] alarms and shows its notification, which can dismiss or
 * snooze it and opens the ringing screen.
 */
class AlarmService : Service() {

    companion object {
        private const val INCREASE_VOLUME_DELAY = 300L
        private const val VIBRATION_PATTERN_TIMING = 500L

        /** The wake lock is always released earlier. This only bounds it if something goes wrong. */
        private val WAKE_LOCK_MARGIN = 10.seconds

        const val ACTION_START_ALARM = "${BuildConfig.APPLICATION_ID}.START_ALARM"
        const val ACTION_STOP_ALARM = "${BuildConfig.APPLICATION_ID}.STOP_ALARM"
        const val ACTION_SILENCE_ALARM = "${BuildConfig.APPLICATION_ID}.SILENCE_ALARM"
        const val ACTION_RESUME_ALARM = "${BuildConfig.APPLICATION_ID}.RESUME_ALARM"

        /** Lets sound and vibration through where the system mutes everything but alarms. */
        private val ALARM_AUDIO = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_ALARM)
            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
            .build()

        /** Pauses music and videos, which go on when the focus is given back. */
        private val PAUSE_OTHER_SOUND = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
            .setAudioAttributes(ALARM_AUDIO)
            // The alarm rings on whatever other apps do, so there is nothing to react to.
            .setOnAudioFocusChangeListener {}
            .build()

        private val mutableRinging = MutableStateFlow(RingingState())
        internal val ringing = mutableRinging.asStateFlow()
    }

    private var lastStartId = 0
    private var isForeground = false
    private var notificationId = ALARM_NOTIFICATION_ID
    private var mediaPlayer: MediaPlayer? = null
    private var gain = 1f
    private var vibrator: Vibrator? = null

    private lateinit var audioManager: AudioManager
    private lateinit var notificationHelper: AlarmNotificationHelper
    private lateinit var wakeLock: PowerManager.WakeLock

    /** For everything that has to happen later while the current alarm is heard or silenced. */
    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        notificationHelper = AlarmNotificationHelper(this)
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:alarm")
            .apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val alarmId = intent?.getIntExtra(ALARM_ID, -1) ?: -1
        val state = ringing.value
        when (intent?.action) {
            ACTION_START_ALARM -> startAlarm(alarmId)
            ACTION_STOP_ALARM -> update(state.stop(alarmId))
            ACTION_SILENCE_ALARM -> update(state.silence(alarmId, replayed = flags != 0))
            ACTION_RESUME_ALARM -> update(state.resume(alarmId))
            else -> update(state)
        }

        // If the process dies while an alarm rings, the system replays the commands and it rings again.
        return if (ringing.value.active != null) START_REDELIVER_INTENT else START_NOT_STICKY
    }

    private fun startAlarm(alarmId: Int) {
        val state = ringing.value
        val alarm = applicationContext.dbHelper.getAlarmWithId(alarmId)
        val new = if (alarm == null) state else state.start(alarm)
        if (!isForeground && new.active?.id == state.active?.id) {
            // Android crashes the app if startForegroundService() is not followed by startForeground(), even when
            // there is nothing new to show because the alarm was deleted just before it was due.
            showNotification(
                state.active?.let(notificationHelper::buildActiveAlarmNotification)
                    ?: notificationHelper.buildPlaceholderNotification(),
            )
        }
        update(new)
    }

    /** Brings notification, sound, vibration, timeout and wake lock in line with [new]. */
    private fun update(new: RingingState) {
        val old = ringing.value
        mutableRinging.value = new

        val active = new.active
        if (active == null) {
            stopAlarmEffects()
            audioManager.abandonAudioFocusRequest(PAUSE_OTHER_SOUND)
            wakeLock.release()
            // If another START is on its way, the service has to stay in the foreground for it. After a restart
            // Android may not let it come back.
            if (stopSelfResult(lastStartId)) {
                hideNotification()
            }
            return
        }

        if (active.id != old.active?.id) {
            // The next alarm needs an id of its own to alert, an update of the current notification stays silent.
            val previousId = notificationId
            notificationId = if (previousId == ALARM_NOTIFICATION_ID) previousId + 1 else ALARM_NOTIFICATION_ID
            showNotification(notificationHelper.buildActiveAlarmNotification(active))
            notificationManager.cancel(previousId)
            // Kept until the alarm ends, so that music does not start again while a snooze time is chosen.
            if (active.soundUri == SILENT) {
                audioManager.abandonAudioFocusRequest(PAUSE_OTHER_SOUND)
            } else {
                audioManager.requestAudioFocus(PAUSE_OTHER_SOUND)
            }
        }
        if (new.audible?.id != old.audible?.id) {
            val timeout = new.timeout(ringingLimit = config.alarmMaxReminderSecs.seconds)
            // Handlers stand still while the CPU sleeps, and silence would not keep it awake.
            wakeLock.acquire((timeout + WAKE_LOCK_MARGIN).inWholeMilliseconds)
            stopAlarmEffects()
            new.audible?.let(::startAlarmEffects)
            handler.postDelayed({ onTimeout(new) }, timeout.inWholeMilliseconds)
        }
    }

    private fun onTimeout(state: RingingState) {
        val alarm = state.active ?: return
        if (state.audible == null) {
            update(ringing.value.resume(alarm.id))
        } else {
            notificationHelper.postMissedAlarmNotification(alarm)
            alarmController.stopAlarm(alarm.id)
            // Ends the sound even if the STOP sent above could not be delivered.
            update(ringing.value.stop(alarm.id))
        }
    }

    private fun showNotification(notification: Notification) {
        try {
            startForeground(notificationId, notification)
            isForeground = true
        } catch (_: IllegalStateException) {
            // Android 12+ may refuse this when it restarts the service after the process died. Ring anyway.
            notificationManager.notify(notificationId, notification)
        }
    }

    private fun hideNotification() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        isForeground = false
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
            @Suppress("DEPRECATION")
            vibrator?.vibrate(
                VibrationEffect.createWaveform(
                    longArrayOf(VIBRATION_PATTERN_TIMING, VIBRATION_PATTERN_TIMING),
                    0,
                ),
                ALARM_AUDIO,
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
                player.setAudioAttributes(ALARM_AUDIO)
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
            handler.postDelayed({ raiseVolume(volume, startedAt) }, INCREASE_VOLUME_DELAY)
        }
    }

    private fun stopAlarmEffects() {
        handler.removeCallbacksAndMessages(null)
        mediaPlayer?.release()
        mediaPlayer = null
        vibrator?.cancel()
        vibrator = null
    }

    override fun onDestroy() {
        super.onDestroy()
        update(RingingState())
        hideNotification()
    }

    override fun onBind(intent: Intent?) = null
}
