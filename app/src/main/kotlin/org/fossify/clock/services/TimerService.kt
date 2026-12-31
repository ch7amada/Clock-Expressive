package org.fossify.clock.services

import android.app.ActivityManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import org.fossify.clock.R
import org.fossify.clock.extensions.getOpenTimerTabIntent
import org.fossify.clock.extensions.hideNotification
import org.fossify.clock.extensions.timerHelper
import org.fossify.clock.helpers.TIMER_RUNNING_NOTIFICATION_ID
import org.fossify.clock.helpers.setChronometer
import org.fossify.clock.models.Timer
import org.fossify.clock.models.TimerEvent
import org.fossify.clock.models.TimerState
import org.fossify.commons.extensions.notificationManager
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode

/** Shows the running timers while the app is not on screen and keeps the process alive for them. */
class TimerService : Service() {
    companion object {
        internal var isRunning = false
            private set
    }

    private val bus = EventBus.getDefault()
    private var isStopping = false
    private var lastStartId = 0

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        bus.register(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        isStopping = false
        lastStartId = startId
        show(notificationBuilder(getString(R.string.timers_notification_msg)).build())
        if (isAppOnScreen()) {
            // The app came back before this service could receive the request to stop.
            stopService()
            return START_NOT_STICKY
        }
        updateNotification()
        return START_NOT_STICKY
    }

    private fun updateNotification() {
        timerHelper.getTimers { timers ->
            val runningTimers = timers.filter { it.state is TimerState.Running }
            Handler(Looper.getMainLooper()).post {
                when {
                    isStopping -> Unit
                    runningTimers.isEmpty() -> stopService()
                    else -> show(buildRunningTimersNotification(runningTimers))
                }
            }
        }
    }

    private fun show(notification: Notification) {
        try {
            startForeground(TIMER_RUNNING_NOTIFICATION_ID, notification)
        } catch (e: IllegalStateException) {
            // Android 12+ may refuse this in the background. The timers end on time without it.
            Log.w("TimerService", "Not allowed in the foreground", e)
            notificationManager.notify(TIMER_RUNNING_NOTIFICATION_ID, notification)
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onMessageEvent(event: TimerStopService) {
        stopService()
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onMessageEvent(event: TimerEvent.Refresh) {
        if (!isStopping) {
            updateNotification()
        }
    }

    private fun stopService() {
        isStopping = true
        stopForeground(STOP_FOREGROUND_REMOVE)
        hideNotification(TIMER_RUNNING_NOTIFICATION_ID)
        // Keeps the service if another start is already on its way.
        stopSelf(lastStartId)
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        bus.unregister(this)
    }
}

internal fun isAppOnScreen() = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

private fun Context.buildRunningTimersNotification(runningTimers: List<Timer>): Notification {
    val now = SystemClock.elapsedRealtime()
    val firstTimer = runningTimers.minBy { (it.state as TimerState.Running).remaining(now) }
    val contentText = if (firstTimer.label.isNotEmpty()) {
        getString(R.string.timer_single_notification_label_msg, firstTimer.label)
    } else {
        resources.getQuantityString(R.plurals.timer_notification_msg, runningTimers.size, runningTimers.size)
    }
    val remaining = (firstTimer.state as TimerState.Running).remaining(now)
    return notificationBuilder(contentText)
        .setContentIntent(getOpenTimerTabIntent(firstTimer.id!!))
        // Like in the app, a started second counts in full.
        .setChronometer(this, base = now + remaining + 999, countDown = true, text = contentText)
        .build()
}

private fun Context.notificationBuilder(contentText: String): NotificationCompat.Builder {
    val channelId = "simple_alarm_timer"
    val label = getString(R.string.timer)
    val importance = NotificationManager.IMPORTANCE_DEFAULT
    NotificationChannel(channelId, label, importance).apply {
        setSound(null, null)
        notificationManager.createNotificationChannel(this)
    }

    return NotificationCompat.Builder(this, channelId)
        .setContentTitle(label)
        .setContentText(contentText)
        .setSmallIcon(R.drawable.ic_hourglass_vector)
        .setPriority(Notification.PRIORITY_DEFAULT)
        .setSound(null)
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setAutoCancel(true)
        .setChannelId(channelId)
        // Without an own group the system may merge timer and stopwatch, which hides their times.
        .setGroup(channelId)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
}

fun startTimerService(context: Context) {
    Handler(Looper.getMainLooper()).post {
        try {
            check(!context.isBackgroundRestricted()) { "The user restricted this app in the background" }
            ContextCompat.startForegroundService(context, Intent(context, TimerService::class.java))
        } catch (e: IllegalStateException) {
            // The system refuses the service. The notification counts by itself and the timers end on time without it.
            Log.w("TimerService", "Start refused", e)
            showRunningTimersWithoutService(context)
        }
    }
}

internal fun Context.isBackgroundRestricted() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
    getSystemService(ActivityManager::class.java).isBackgroundRestricted

private fun showRunningTimersWithoutService(context: Context) = context.timerHelper.getTimers { timers ->
    val runningTimers = timers.filter { it.state is TimerState.Running }
    if (runningTimers.isNotEmpty() && !isAppOnScreen()) {
        context.notificationManager.notify(
            TIMER_RUNNING_NOTIFICATION_ID,
            context.buildRunningTimersNotification(runningTimers),
        )
    }
}

/**
 * Brings the notification of running timers in line with the database unless [TimerService] does it, for example after
 * a restart or an update of the app, or if the system refused the service.
 */
fun updateRunningTimers(context: Context) {
    if (TimerService.isRunning || isAppOnScreen()) return
    context.timerHelper.getTimers { timers ->
        if (timers.any { it.state is TimerState.Running }) {
            startTimerService(context)
        } else {
            context.hideNotification(TIMER_RUNNING_NOTIFICATION_ID)
        }
    }
}

object TimerStopService
