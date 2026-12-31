package org.fossify.clock.helpers

import android.app.AlarmManager
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.AlarmManagerCompat
import org.fossify.clock.extensions.alarmManager
import org.fossify.clock.extensions.getOpenTimerTabIntent
import org.fossify.clock.extensions.timerHelper
import org.fossify.clock.models.TimerClock
import org.fossify.clock.receivers.TimerReceiver
import org.fossify.clock.services.isAppOnScreen
import org.fossify.clock.services.isBackgroundRestricted
import org.fossify.commons.extensions.showErrorToast

// AlarmManager moves everything that is closer than this to this distance.
private const val MIN_ALARM_DISTANCE = 5_000L
private const val WAKE_LOCK_MARGIN = 1_000L

// Enough for the broadcast of an exact alarm to arrive.
private const val ALARM_HEAD_START = 1_000L

// Up to Android 11 an app gets one "allow while idle" alarm in this time during Doze, even if it is exact. Since
// Android 12 exact ones have a quota of 72 per hour instead.
private const val OLD_DOZE_INTERVAL = 9 * 60_000L

/**
 * Whether only an alarm clock is on time in Doze. It shows an icon in the status bar and counts as the next alarm of
 * the device, so it is limited to a wake-up that may be too close to the previous one in Doze. The device neither is
 * in Doze nor gets there within that time as long as it is unlocked and turned on ([inUse]).
 */
internal fun needsAlarmClock(sdk: Int, inUse: Boolean, delay: Long) =
    sdk < Build.VERSION_CODES.S && !inUse && delay < OLD_DOZE_INTERVAL

/**
 * Calls [TimerHelper.reconcile] at one moment in the future. It is scheduled twice: as an exact alarm, which works in
 * Doze and after process death, and as a delayed message, which is on time even if exact alarms are not permitted. In
 * the background only the alarm permits [org.fossify.clock.services.AlarmService] to start, so the message lets it go
 * first.
 */
object TimerWakeUp {
    private val handler = Handler(Looper.getMainLooper())
    private var wakeLock: PowerManager.WakeLock? = null

    /** Replaces the previous wake-up. Null only cancels it. */
    fun schedule(context: Context, atElapsed: Long?) {
        handler.removeCallbacksAndMessages(null)
        wakeLock?.release()
        val alarmManager = context.alarmManager
        if (atElapsed == null) {
            cancel(context, getIntent(context, PendingIntent.FLAG_NO_CREATE))
            return
        }

        val appContext = context.applicationContext
        val delay = atElapsed - SystemClock.elapsedRealtime()
        if (delay < MIN_ALARM_DISTANCE) {
            // The alarm would be late, so stay awake for the message.
            val lock = wakeLock ?: context.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "clock:timer")
                .apply { setReferenceCounted(false) }
            lock.acquire(delay.coerceAtLeast(0) + WAKE_LOCK_MARGIN)
            wakeLock = lock
        }
        val headStart = if (alarmManager.isExact() && delay >= MIN_ALARM_DISTANCE) ALARM_HEAD_START else 0
        handler.postDelayed({
            handler.postDelayed({ appContext.timerHelper.reconcile() }, if (isAppOnScreen()) 0 else headStart)
        }, delay)
        setAlarm(context, atElapsed, getIntent(context, PendingIntent.FLAG_UPDATE_CURRENT)!!)
    }

    /**
     * Lets the service ring for a timer it was refused for, as soon as an exact alarm can permit it. There is no
     * message for this, as it would come first and be refused again, and [schedule] does not touch it. The system
     * forgets the intent when it is sent.
     */
    fun scheduleRetry(context: Context) {
        if (getRetryIntent(context, PendingIntent.FLAG_NO_CREATE) == null) {
            setAlarm(context, SystemClock.elapsedRealtime() + MIN_ALARM_DISTANCE, getRetryIntent(context)!!)
        }
    }

    fun cancelRetry(context: Context) = cancel(context, getRetryIntent(context, PendingIntent.FLAG_NO_CREATE))

    private fun cancel(context: Context, intent: PendingIntent?) {
        if (intent != null) {
            context.alarmManager.cancel(intent)
            intent.cancel()
        }
    }

    private fun AlarmManager.isExact() = Build.VERSION.SDK_INT < Build.VERSION_CODES.S || canScheduleExactAlarms()

    private fun setAlarm(context: Context, atElapsed: Long, intent: PendingIntent) {
        val alarmManager = context.alarmManager
        val delay = atElapsed - SystemClock.elapsedRealtime()
        try {
            val type = AlarmManager.ELAPSED_REALTIME_WAKEUP
            // Android holds back all other alarms of an app that the user restricted in the background.
            if (context.isBackgroundRestricted() || needsAlarmClock(Build.VERSION.SDK_INT, isInUse(context), delay)) {
                val showIntent = context.getOpenTimerTabIntent(INVALID_TIMER_ID)
                AlarmManagerCompat.setAlarmClock(alarmManager, System.currentTimeMillis() + delay, showIntent, intent)
            } else if (alarmManager.isExact()) {
                AlarmManagerCompat.setExactAndAllowWhileIdle(alarmManager, type, atElapsed, intent)
            } else {
                AlarmManagerCompat.setAndAllowWhileIdle(alarmManager, type, atElapsed, intent)
            }
        } catch (e: Exception) {
            context.showErrorToast(e)
        }
    }

    private fun isInUse(context: Context) = context.getSystemService(PowerManager::class.java).isInteractive &&
        !context.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun getRetryIntent(context: Context, flag: Int = 0) =
        getIntent(context, flag or PendingIntent.FLAG_ONE_SHOT, requestCode = 1)

    private fun getIntent(context: Context, flag: Int, requestCode: Int = 0): PendingIntent? =
        PendingIntent.getBroadcast(
            context,
            requestCode,
            // Other broadcasts, for example those after a boot, can block the background queue for a long time.
            Intent(context, TimerReceiver::class.java).addFlags(Intent.FLAG_RECEIVER_FOREGROUND),
            flag or PendingIntent.FLAG_IMMUTABLE,
        )
}

fun Context.readTimerClock() = TimerClock(
    elapsed = SystemClock.elapsedRealtime(),
    wall = System.currentTimeMillis(),
    // 0 marks timers without an end.
    bootCount = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, 0).takeIf { it != 0 } ?: -1,
)
