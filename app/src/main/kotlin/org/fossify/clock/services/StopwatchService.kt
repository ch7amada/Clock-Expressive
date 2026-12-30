package org.fossify.clock.services

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import org.fossify.clock.R
import org.fossify.clock.extensions.getOpenStopwatchTabIntent
import org.fossify.clock.helpers.STOPWATCH_RUNNING_NOTIFICATION_ID
import org.fossify.clock.helpers.Stopwatch
import org.fossify.clock.helpers.Stopwatch.State
import org.fossify.clock.helpers.setChronometer
import org.fossify.commons.extensions.notificationManager
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode

class StopwatchService : Service() {
    private val bus = EventBus.getDefault()
    private var lastStartId = 0

    override fun onCreate() {
        super.onCreate()
        bus.register(this)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        lastStartId = startId
        try {
            startForeground(STOPWATCH_RUNNING_NOTIFICATION_ID, getNotification())
        } catch (e: IllegalStateException) {
            // Android 12+ may refuse this in the background. The stopwatch only keeps the moment it was started at.
            Log.w("StopwatchService", "Not allowed in the foreground", e)
            stopSelf(startId)
            return START_NOT_STICKY
        }
        if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            // The app came back before this service could receive the request to stop.
            stopForegroundService()
            return START_NOT_STICKY
        }
        Stopwatch.addStateListener(stateListener)
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        bus.unregister(this)
        Stopwatch.removeStateListener(stateListener)
        super.onDestroy()
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onMessageEvent(event: StopwatchStopService) {
        stopForegroundService()
    }

    private fun getNotification(): Notification {
        val channelId = "simple_alarm_stopwatch"
        val label = getString(R.string.stopwatch)
        val importance = NotificationManager.IMPORTANCE_DEFAULT
        NotificationChannel(channelId, label, importance).apply {
            setSound(null, null)
            notificationManager.createNotificationChannel(this)
        }

        return NotificationCompat.Builder(this, channelId)
            .setContentTitle(label)
            .setSmallIcon(R.drawable.ic_stopwatch_vector)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setSound(null)
            .setOngoing(true)
            .setAutoCancel(true)
            .setContentIntent(getOpenStopwatchTabIntent())
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            // Without an own group the system may merge timer and stopwatch, which hides their times.
            .setGroup(channelId)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setChronometer(
                context = this,
                base = SystemClock.elapsedRealtime() - Stopwatch.totalTime,
                countDown = false,
                text = label,
            )
            .build()
    }

    // The app is in the foreground whenever the stopwatch can be paused or reset.
    private val stateListener = Stopwatch.StateListener { state ->
        if (state != State.RUNNING) {
            stopForegroundService()
        }
    }

    private fun stopForegroundService() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        // Keeps the service if another start is already on its way.
        stopSelf(lastStartId)
    }
}

fun startStopwatchService(context: Context) {
    Handler(Looper.getMainLooper()).post {
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, StopwatchService::class.java)
            )
        } catch (e: IllegalStateException) {
            // The system refuses the service, for example because the user restricted the app in the background.
            Log.w("StopwatchService", "Start refused", e)
        }
    }
}

object StopwatchStopService
