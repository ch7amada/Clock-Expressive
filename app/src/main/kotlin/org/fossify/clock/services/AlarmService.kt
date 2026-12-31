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
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import androidx.core.net.toUri
import kotlinx.coroutines.flow.asStateFlow
import org.fossify.clock.BuildConfig
import org.fossify.clock.activities.openRingingAlarm
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.dbHelper
import org.fossify.clock.extensions.timerHelper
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

        /** As loud as the alarm of AOSP's clock during a call. */
        private const val IN_CALL_GAIN = 0.125f
        private const val CALL_CHECK_DELAY = 1_000L
        private val CALL_MODES =
            setOf(AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION)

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
            // Right after a phone call the focus is still taken.
            .setAcceptsDelayedFocusGain(true)
            .build()

        internal val ringing = mutableRinging.asStateFlow()
    }

    private var lastStartId = 0
    private var isForeground = false
    private var notificationId = ALARM_NOTIFICATION_ID
    private var mediaPlayer: MediaPlayer? = null
    private var gain = 1f
    private var volumeToReach = 0
    private var risingSince = 0L
    private var inCall = false
    private var vibrator: Vibrator? = null

    private lateinit var audioManager: AudioManager
    private lateinit var notificationHelper: AlarmNotificationHelper
    private lateinit var wakeLock: PowerManager.WakeLock

    /** For everything that has to happen later while the current alarm is heard or silenced. */
    private val handler = Handler(Looper.getMainLooper())
    private val timeout = Runnable(::onTimeout)
    private val raiseVolume = Runnable(::updateVolume)
    private val checkCall = Runnable(::watchCall)

    /** An [AudioManager.OnModeChangedListener], which older versions do not have. */
    private var callListener: Any? = null

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        notificationHelper = AlarmNotificationHelper(this)
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:alarm")
            .apply { setReferenceCounted(false) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            callListener = AudioManager.OnModeChangedListener { updateCall() }
                .also { audioManager.addOnModeChangedListener(mainExecutor, it) }
        }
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
        val alarm = applicationContext.dbHelper.getAlarmToRing(alarmId)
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
            if (old.active != null) {
                timerHelper.updateFinishedAlerts()
            }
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
            if (!notificationHelper.canShowActiveAlarm()) {
                // The system only allows this while the app is open. Otherwise the alarm waits for that.
                openRingingAlarm()
            }
        }
        if (old.active == null) {
            timerHelper.updateFinishedAlerts()
        }
        if (new.audible?.id != old.audible?.id) {
            stopAlarmEffects()
            inCall = audioManager.mode in CALL_MODES
            startTimeout()
            new.audible?.let {
                pauseOtherSound(it)
                startAlarmEffects(it)
            }
        }
    }

    private fun startTimeout() {
        val duration = ringing.value.timeout(ringingLimit = config.alarmMaxReminderSecs.seconds, inCall = inCall)
        // Handlers stand still while the CPU sleeps, and silence would not keep it awake.
        wakeLock.acquire((duration + WAKE_LOCK_MARGIN).inWholeMilliseconds)
        handler.removeCallbacks(timeout)
        handler.postDelayed(timeout, duration.inWholeMilliseconds)
    }

    private fun onTimeout() {
        val state = ringing.value
        val alarm = state.active ?: return
        if (state.audible == null) {
            update(state.resume(alarm.id))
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

    /** Kept until the alarm ends, so that music does not start again while a snooze time is chosen. */
    private fun pauseOtherSound(alarm: Alarm) {
        if (alarm.soundUri == SILENT) {
            audioManager.abandonAudioFocusRequest(PAUSE_OTHER_SOUND)
        } else if (!inCall) {
            // Apps for calls over the internet may hang up when they lose the focus.
            audioManager.requestAudioFocus(PAUSE_OTHER_SOUND)
        }
    }

    /** During a call the alarm is quiet. Its limit starts again afterwards, so that no call can use it up. */
    private fun updateCall() {
        val state = ringing.value
        val wasInCall = inCall
        inCall = audioManager.mode in CALL_MODES
        if (inCall == wasInCall) return

        state.active?.let(::pauseOtherSound)
        if (state.audible != null) {
            startVolume()
            startTimeout()
        }
    }

    private fun watchCall() {
        updateCall()
        handler.postDelayed(checkCall, CALL_CHECK_DELAY)
    }

    private fun startAlarmEffects(alarm: Alarm) {
        if (alarm.soundUri != SILENT) {
            startVolume()
            if (callListener == null) {
                watchCall()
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

        // With the alarm volume at 0 a sound was wanted but is not heard.
        if (alarm.vibrate || alarm.soundUri != SILENT && audioManager.getStreamVolume(STREAM_ALARM) == 0) {
            vibrate()
        }
    }

    private fun vibrate() {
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
        if (mediaPlayer == null) {
            vibrate()
        }
    }

    private fun startVolume() {
        volumeToReach = audioManager.getStreamVolume(STREAM_ALARM)
        risingSince = SystemClock.elapsedRealtime()
        updateVolume()
    }

    /** Only turns up the player. The system volume belongs to the user and would stay changed if the process died. */
    private fun updateVolume() {
        handler.removeCallbacks(raiseVolume)
        gain = when {
            inCall -> IN_CALL_GAIN
            config.increaseVolumeGradually -> gradualGain(
                volume = volumeToReach,
                maxVolume = audioManager.getStreamMaxVolume(STREAM_ALARM),
                elapsedMillis = SystemClock.elapsedRealtime() - risingSince,
            )
            else -> 1f
        }
        mediaPlayer?.setVolume(gain, gain)
        if (gain < 1f && !inCall) {
            handler.postDelayed(raiseVolume, INCREASE_VOLUME_DELAY)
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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            audioManager.removeOnModeChangedListener(callListener as AudioManager.OnModeChangedListener)
        }
        update(RingingState())
        hideNotification()
    }

    override fun onBind(intent: Intent?) = null
}
