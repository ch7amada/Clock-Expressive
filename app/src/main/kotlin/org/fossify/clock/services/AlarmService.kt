package org.fossify.clock.services

import android.app.Service
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.AudioManager.STREAM_ALARM
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import androidx.core.net.toUri
import org.fossify.clock.BuildConfig
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.dbHelper
import org.fossify.clock.helpers.ALARM_ID
import org.fossify.clock.helpers.ALARM_NOTIFICATION_ID
import org.fossify.clock.helpers.AlarmNotificationHelper
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.AlarmEvent
import org.fossify.commons.extensions.notificationManager
import org.fossify.commons.helpers.SILENT
import org.greenrobot.eventbus.EventBus
import kotlin.time.Duration.Companion.seconds

/**
 * Service responsible for sounding alarms and vibrations, showing active alarm notifications,
 * and queuing simultaneous alarms so each one is shown and handled in turn.
 */
class AlarmService : Service() {

    companion object {
        private const val DEFAULT_ALARM_VOLUME = 7
        private const val INCREASE_VOLUME_DELAY = 300L
        private const val MIN_ALARM_VOLUME_FOR_INCREASING_ALARMS = 1
        private const val VIBRATION_PATTERN_TIMING = 500L
        private const val VOLUME_INCREASE_STEP = 0.1f

        internal const val ALT_ALARM_NOTIFICATION_ID = ALARM_NOTIFICATION_ID + 1

        const val ACTION_START_ALARM = "${BuildConfig.APPLICATION_ID}.START_ALARM"
        const val ACTION_STOP_ALARM = "${BuildConfig.APPLICATION_ID}.STOP_ALARM"
        const val ACTION_SILENCE_ALARM = "${BuildConfig.APPLICATION_ID}.SILENCE_ALARM"
        const val ACTION_RESUME_ALARM = "${BuildConfig.APPLICATION_ID}.RESUME_ALARM"

        @Volatile
        private var activeStateMachine: AlarmRingingStateMachine? = null

        internal fun currentActiveAlarm(): Alarm? = activeStateMachine?.activeAlarm

        internal fun hasQueuedAlarm(excludingId: Int = AlarmRingingStateMachine.INVALID_ALARM_ID): Boolean =
            activeStateMachine?.hasQueuedAlarm(excludingId) == true

        internal fun parseCommand(action: String?): AlarmCommand = when (action) {
            null -> AlarmCommand.UNKNOWN
            ACTION_START_ALARM -> AlarmCommand.START
            ACTION_STOP_ALARM -> AlarmCommand.STOP
            ACTION_SILENCE_ALARM -> AlarmCommand.SILENCE
            ACTION_RESUME_ALARM -> AlarmCommand.RESUME
            else -> AlarmCommand.UNKNOWN
        }
    }

    private val stateMachine = AlarmRingingStateMachine()
    private var currentNotificationId = ALARM_NOTIFICATION_ID
    private var effectsPlaying = false
    private var initialAlarmVolume = DEFAULT_ALARM_VOLUME
    private var mediaPlayer: MediaPlayer? = null
    private var vibrator: Vibrator? = null

    private lateinit var audioManager: AudioManager
    private lateinit var notificationHelper: AlarmNotificationHelper

    private val autoDismissHandler = Handler(Looper.getMainLooper())
    private val increaseVolumeHandler = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(AUDIO_SERVICE) as AudioManager
        notificationHelper = AlarmNotificationHelper(this)
        activeStateMachine = stateMachine
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val command = parseCommand(intent?.action)
        val alarmId = intent?.getIntExtra(ALARM_ID, AlarmRingingStateMachine.INVALID_ALARM_ID)
            ?: AlarmRingingStateMachine.INVALID_ALARM_ID

        val decision = stateMachine.handleCommand(
            command = command,
            alarmId = alarmId,
            loadAlarm = { id -> applicationContext.dbHelper.getAlarmWithId(id) },
        )

        applyDecision(decision)
        return START_NOT_STICKY
    }

    private fun applyDecision(decision: AlarmRingingDecision) {
        when (decision) {
            is AlarmRingingDecision.StartRinging -> {
                currentNotificationId = ALARM_NOTIFICATION_ID
                startForeground(
                    currentNotificationId,
                    notificationHelper.buildActiveAlarmNotification(decision.alarm),
                )
                stopPlayerAndCleanup()
                startAlarmEffects(decision.alarm)
                startAutoDismiss(decision.alarm.id, config.alarmMaxReminderSecs)
            }

            is AlarmRingingDecision.KeepOrResumeActive -> {
                startForeground(
                    currentNotificationId,
                    notificationHelper.buildActiveAlarmNotification(decision.alarm),
                )
                if (decision.restartEffects || !effectsPlaying) {
                    stopPlayerAndCleanup()
                    startAlarmEffects(decision.alarm)
                    startAutoDismiss(decision.alarm.id, config.alarmMaxReminderSecs)
                }
            }

            is AlarmRingingDecision.Enqueued -> {
                // Keep the currently ringing alarm undisturbed until it is dismissed, snoozed, or times out.
            }

            is AlarmRingingDecision.SilenceActive -> {
                stopSoundAndVibration()
            }

            is AlarmRingingDecision.AdvanceToNext -> {
                stopPlayerAndCleanup()
                val previousId = currentNotificationId
                currentNotificationId = if (previousId == ALARM_NOTIFICATION_ID) {
                    ALT_ALARM_NOTIFICATION_ID
                } else {
                    ALARM_NOTIFICATION_ID
                }
                startForeground(
                    currentNotificationId,
                    notificationHelper.buildActiveAlarmNotification(decision.nextAlarm),
                )
                notificationManager.cancel(previousId)
                startAlarmEffects(decision.nextAlarm)
                startAutoDismiss(decision.nextAlarm.id, config.alarmMaxReminderSecs)
                EventBus.getDefault().post(AlarmEvent.ActiveChanged(decision.nextAlarm.id))
            }

            is AlarmRingingDecision.StopAll -> {
                stopPlayerAndCleanup()
                clearAllAlarmNotifications()
                EventBus.getDefault().post(AlarmEvent.AllStopped)
                stopSelf()
            }

            is AlarmRingingDecision.RemovedFromQueue -> {
                // Queued alarm was cancelled/dismissed externally; active alarm continues.
            }

            AlarmRingingDecision.CleanupAndStop -> {
                stopPlayerAndCleanup()
                clearAllAlarmNotifications()
                EventBus.getDefault().post(AlarmEvent.AllStopped)
                stopSelf()
            }

            is AlarmRingingDecision.IgnoreWhileActive -> {
                // Stale command for a non-active alarm while another alarm is ringing.
            }
        }
    }

    private fun startAlarmEffects(alarm: Alarm) {
        effectsPlaying = true
        if (alarm.soundUri != SILENT) {
            try {
                val audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()

                mediaPlayer = MediaPlayer().apply {
                    setAudioAttributes(audioAttributes)
                    setDataSource(this@AlarmService, alarm.soundUri.toUri())
                    isLooping = true
                    prepare()
                    start()
                }

                if (config.increaseVolumeGradually) {
                    initialAlarmVolume = audioManager.getStreamVolume(STREAM_ALARM)
                    scheduleVolumeIncrease(
                        lastVolume = MIN_ALARM_VOLUME_FOR_INCREASING_ALARMS.toFloat(),
                        maxVolume = initialAlarmVolume.toFloat(),
                        delay = 0,
                    )
                }
            } catch (e: Exception) {
                e.printStackTrace()
                mediaPlayer?.release()
                mediaPlayer = null
            }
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

    // Revisit this. We are directly changing the system alarm volume here.
    private fun scheduleVolumeIncrease(lastVolume: Float, maxVolume: Float, delay: Long) {
        increaseVolumeHandler.postDelayed({
            val newVolume = (lastVolume + VOLUME_INCREASE_STEP).coerceAtMost(maxVolume)
            audioManager.setStreamVolume(STREAM_ALARM, newVolume.toInt(), 0)
            if (newVolume < maxVolume) {
                scheduleVolumeIncrease(newVolume, maxVolume, INCREASE_VOLUME_DELAY)
            }
        }, delay)
    }

    private fun resetVolumeToInitialValue() {
        if (config.increaseVolumeGradually && initialAlarmVolume != DEFAULT_ALARM_VOLUME) {
            audioManager.setStreamVolume(STREAM_ALARM, initialAlarmVolume, 0)
        }

        initialAlarmVolume = DEFAULT_ALARM_VOLUME
    }

    private fun startAutoDismiss(alarmId: Int, durationSecs: Int) {
        autoDismissHandler.removeCallbacksAndMessages(null)
        autoDismissHandler.postDelayed({
            val outcome = stateMachine.handleAutoDismiss(alarmId) ?: return@postDelayed
            val (missedAlarm, decision) = outcome
            notificationHelper.postMissedAlarmNotification(missedAlarm)
            applyDecision(decision)
            alarmController.stopAlarm(alarmId)
        }, durationSecs.seconds.inWholeMilliseconds)
    }

    private fun stopSoundAndVibration() {
        effectsPlaying = false
        mediaPlayer?.let { player ->
            try {
                player.stop()
            } catch (_: IllegalStateException) {
                // MediaPlayer may not have started or may already be stopped.
            }
            player.release()
        }
        mediaPlayer = null
        vibrator?.cancel()
        vibrator = null
        increaseVolumeHandler.removeCallbacksAndMessages(null)
        resetVolumeToInitialValue()
    }

    private fun stopPlayerAndCleanup() {
        stopSoundAndVibration()
        autoDismissHandler.removeCallbacksAndMessages(null)
    }

    private fun clearAllAlarmNotifications() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        notificationManager.cancel(ALARM_NOTIFICATION_ID)
        notificationManager.cancel(ALT_ALARM_NOTIFICATION_ID)
    }

    override fun onDestroy() {
        super.onDestroy()
        stateMachine.clear()
        if (activeStateMachine === stateMachine) {
            activeStateMachine = null
        }
        stopPlayerAndCleanup()
        clearAllAlarmNotifications()
    }

    override fun onBind(intent: Intent?) = null
}
