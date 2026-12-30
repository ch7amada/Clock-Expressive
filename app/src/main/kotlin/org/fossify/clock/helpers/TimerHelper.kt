package org.fossify.clock.helpers

import android.content.Context
import android.os.SystemClock
import org.fossify.clock.extensions.getOpenTimerTabIntent
import org.fossify.clock.extensions.getTimerNotification
import org.fossify.clock.extensions.hideNotification
import org.fossify.clock.extensions.timerDb
import org.fossify.clock.models.Timer
import org.fossify.clock.models.TimerClock
import org.fossify.clock.models.TimerEvent
import org.fossify.clock.models.TimerState
import org.fossify.commons.extensions.notificationManager
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.helpers.isOnMainThread
import org.greenrobot.eventbus.EventBus
import java.util.concurrent.Executors

/**
 * Stores timers and makes sure that running ones finish on time.
 *
 * The database is written on state changes only. Between them a [TimerWakeUp] is scheduled for the timer that ends
 * first, which leads to [reconcile].
 */
class TimerHelper(val context: Context) {
    private val timerDao by lazy { context.timerDb }

    fun getTimers(callback: (timers: List<Timer>) -> Unit) = inBackground {
        callback(timerDao.getTimers())
    }

    fun tryGetTimer(timerId: Int, callback: (timer: Timer?) -> Unit) = inBackground {
        callback(timerDao.getTimer(timerId))
    }

    fun findTimers(seconds: Int, label: String, callback: (timers: List<Timer>) -> Unit) = inBackground {
        callback(timerDao.findTimers(seconds, label))
    }

    /** Stores the settings of [timer]. An existing timer keeps its state, which may have changed since it was read. */
    fun insertOrUpdateTimer(timer: Timer, callback: (id: Long) -> Unit = {}) = inBackground {
        val id = synchronized(lock) {
            val existing = timer.id?.let(timerDao::getTimer)
            val id = timerDao.insertOrUpdateTimer(
                when {
                    // New timers of other apps' intents arrive with this placeholder.
                    timer.id == INVALID_TIMER_ID -> if (existing == null) timer.copy(id = null) else timer
                    existing != null -> timer.copy(state = existing.state)
                    else -> timer
                }
            )
            if (existing == null && timer.state is TimerState.Running) {
                finishDueTimers()
            }
            id
        }
        callback(id)
    }

    fun startTimer(id: Int, duration: Long) = changeState(id) { state, clock -> state.started(duration, clock) }

    fun pauseTimer(id: Int) = changeState(id) { state, clock -> state.paused(clock) }

    fun resetTimer(id: Int) = changeState(id) { _, _ -> TimerState.Idle }

    fun deleteTimer(id: Int) = inBackground {
        synchronized(lock) {
            timerDao.deleteTimer(id)
            finishDueTimers()
        }
        EventBus.getDefault().post(TimerEvent.Refresh)
    }

    /** Finishes timers that are due and schedules the next wake-up. Safe to call at any time. */
    fun reconcile() = inBackground {
        val changed = synchronized(lock) { finishDueTimers() }
        if (changed) {
            EventBus.getDefault().post(TimerEvent.Refresh)
        }
    }

    private fun changeState(id: Int, change: (TimerState, TimerClock) -> TimerState) {
        val clock = context.readTimerClock()
        inBackground {
            synchronized(lock) {
                val timer = timerDao.getTimer(id) ?: return@synchronized
                val state = change(timer.state, clock)
                when {
                    timer.oneShot && state is TimerState.Idle -> timerDao.deleteTimer(id)
                    state != timer.state -> timerDao.updateState(id, state)
                    else -> return@synchronized
                }
                if (timer.state is TimerState.Finished) {
                    context.hideNotification(id)
                }
                finishDueTimers()
            }
            EventBus.getDefault().post(TimerEvent.Refresh)
        }
    }

    private fun finishDueTimers(): Boolean {
        var changed = false
        do {
            val (nextEnd, anyChange) = finishTimersDueNow()
            changed = changed || anyChange
            // Others may have become due while a notification was built.
            val isDue = nextEnd != null && nextEnd <= SystemClock.elapsedRealtime()
            if (!isDue) TimerWakeUp.schedule(context, nextEnd)
        } while (isDue)
        return changed
    }

    /** Returns when the next timer ends and whether a timer was changed. */
    private fun finishTimersDueNow(): Pair<Long?, Boolean> {
        val clock = context.readTimerClock()
        var changed = false
        var nextEnd: Long? = null
        timerDao.getTimers().forEach { timer ->
            val id = timer.id ?: return@forEach
            val state = timer.state as? TimerState.Running ?: return@forEach
            val running = state.anchored(clock)
            if (running.remaining(clock) == 0L) {
                // Ring before storing the result, so that a timer is rather repeated than lost if the process dies.
                showFinishedNotification(timer, id)
                timerDao.updateState(id, TimerState.Finished)
                changed = true
            } else {
                nextEnd = minOf(nextEnd ?: Long.MAX_VALUE, running.endsAtElapsed)
                if (running != state) {
                    timerDao.updateState(id, running)
                    changed = true
                }
            }
        }
        return nextEnd to changed
    }

    private fun showFinishedNotification(timer: Timer, id: Int) {
        try {
            val notification = context.getTimerNotification(timer, context.getOpenTimerTabIntent(id))
            context.notificationManager.notify(id, notification)
        } catch (e: Exception) {
            context.showErrorToast(e)
        }
    }

    companion object {
        private val lock = Any()

        // One thread keeps the actions of the user in order.
        private val executor = Executors.newSingleThreadExecutor()

        private fun inBackground(block: () -> Unit) = if (isOnMainThread()) executor.execute(block) else block()
    }
}
