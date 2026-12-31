package org.fossify.clock

import android.app.Application
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.hideNotification
import org.fossify.clock.extensions.timerHelper
import org.fossify.clock.helpers.Stopwatch
import org.fossify.clock.helpers.Stopwatch.State
import org.fossify.clock.helpers.TIMER_RUNNING_NOTIFICATION_ID
import org.fossify.clock.helpers.getReadablePreferences
import org.fossify.clock.services.StopwatchStopService
import org.fossify.clock.services.TimerStopService
import org.fossify.clock.services.startStopwatchService
import org.fossify.clock.services.startTimerService
import org.fossify.commons.extensions.isCredentialStorageAvailable
import org.greenrobot.eventbus.EventBus

private const val RECONCILE_DELAY = 1_000L

class App : Application(), DefaultLifecycleObserver {

    override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
        baseContext.getReadablePreferences(name, mode)

    override fun onCreate() {
        super<Application>.onCreate()
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        Stopwatch.init(this)
        // Every process start, for example after a reboot, picks up the timers that were left running. If one is due,
        // the broadcast that starts the process goes first, as only that may start the service that rings.
        Handler(Looper.getMainLooper()).postDelayed({ timerHelper.reconcile() }, RECONCILE_DELAY)
    }

    override fun onStop(owner: LifecycleOwner) {
        // Only the ringing screen can be shown before that, and it has nothing to do with timers and the stopwatch.
        if (!isCredentialStorageAvailable) return
        config.copyForLockedPhone()
        timerHelper.getRunningTimers { timers ->
            if (timers.isNotEmpty()) {
                startTimerService(this)
            }
        }
        if (Stopwatch.state == State.RUNNING) {
            startStopwatchService(this)
        }
    }

    override fun onStart(owner: LifecycleOwner) {
        if (!isCredentialStorageAvailable) return
        EventBus.getDefault().post(TimerStopService)
        // It may have been shown without the service.
        hideNotification(TIMER_RUNNING_NOTIFICATION_ID)
        timerHelper.reconcile()
        if (Stopwatch.state == State.RUNNING) {
            EventBus.getDefault().post(StopwatchStopService)
        }
    }
}
