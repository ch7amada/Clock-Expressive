package org.fossify.clock

import android.app.Application
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import org.fossify.clock.extensions.timerHelper
import org.fossify.clock.helpers.Stopwatch
import org.fossify.clock.helpers.Stopwatch.State
import org.fossify.clock.services.StopwatchStopService
import org.fossify.clock.services.TimerStopService
import org.fossify.clock.services.startStopwatchService
import org.fossify.clock.services.startTimerService
import org.greenrobot.eventbus.EventBus

class App : Application(), DefaultLifecycleObserver {

    override fun onCreate() {
        super<Application>.onCreate()
        ProcessLifecycleOwner.get().lifecycle.addObserver(this)
        // Every process start, for example after a reboot, picks up the timers that were left running.
        timerHelper.reconcile()
    }

    override fun onStop(owner: LifecycleOwner) {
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
        EventBus.getDefault().post(TimerStopService)
        timerHelper.reconcile()
        if (Stopwatch.state == State.RUNNING) {
            EventBus.getDefault().post(StopwatchStopService)
        }
    }
}
