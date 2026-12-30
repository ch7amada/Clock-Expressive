package org.fossify.clock.helpers

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import androidx.core.app.AlarmManagerCompat
import org.fossify.clock.extensions.alarmManager
import org.fossify.clock.extensions.timerHelper
import org.fossify.clock.models.TimerClock
import org.fossify.clock.receivers.TimerReceiver
import org.fossify.commons.extensions.showErrorToast

/**
 * Calls [TimerHelper.reconcile] at one moment in the future. It is scheduled twice: as an exact alarm, which works in
 * Doze and after process death, and as a delayed message, which is on time even if exact alarms are not permitted.
 */
object TimerWakeUp {
    private val handler = Handler(Looper.getMainLooper())

    /** Replaces the previous wake-up. Null only cancels it. */
    fun schedule(context: Context, atElapsed: Long?) {
        handler.removeCallbacksAndMessages(null)
        val alarmManager = context.alarmManager
        if (atElapsed == null) {
            getIntent(context, PendingIntent.FLAG_NO_CREATE)?.let(alarmManager::cancel)
            return
        }

        val appContext = context.applicationContext
        handler.postDelayed({ appContext.timerHelper.reconcile() }, atElapsed - SystemClock.elapsedRealtime())
        try {
            val intent = getIntent(context, PendingIntent.FLAG_UPDATE_CURRENT)!!
            val type = AlarmManager.ELAPSED_REALTIME_WAKEUP
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S || alarmManager.canScheduleExactAlarms()) {
                AlarmManagerCompat.setExactAndAllowWhileIdle(alarmManager, type, atElapsed, intent)
            } else {
                AlarmManagerCompat.setAndAllowWhileIdle(alarmManager, type, atElapsed, intent)
            }
        } catch (e: Exception) {
            context.showErrorToast(e)
        }
    }

    private fun getIntent(context: Context, flag: Int): PendingIntent? = PendingIntent.getBroadcast(
        context,
        0,
        Intent(context, TimerReceiver::class.java),
        flag or PendingIntent.FLAG_IMMUTABLE,
    )
}

fun Context.readTimerClock() = TimerClock(
    elapsed = SystemClock.elapsedRealtime(),
    wall = System.currentTimeMillis(),
    bootCount = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1),
)
