package org.fossify.clock.helpers

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.SystemClock
import android.util.Log
import org.fossify.clock.extensions.hideNotification
import org.fossify.clock.extensions.timerDb
import org.fossify.clock.models.Timer
import org.fossify.clock.models.TimerClock
import org.fossify.clock.models.TimerEvent
import org.fossify.clock.models.TimerState
import org.fossify.clock.services.mutableRinging
import org.fossify.clock.services.updateRunningTimers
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
    private val notificationHelper by lazy { TimerNotificationHelper(context) }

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

    /** Only ends the reminder. The timer may have been started again since the notification was shown. */
    fun dismissTimer(id: Int) = changeState(id) { state, _ ->
        if (state is TimerState.Finished) TimerState.Idle else state
    }

    fun deleteTimer(id: Int) = inBackground {
        synchronized(lock) {
            timerDao.deleteTimer(id)
            remindedIds -= id
            finishDueTimers()
        }
        EventBus.getDefault().post(TimerEvent.Refresh)
    }

    /** For timers restored from another phone, whose boots are counted independently. */
    fun forgetBoot() = inBackground {
        synchronized(lock) {
            timerDao.getTimers().forEach { timer ->
                (timer.state as? TimerState.Running)?.let { timerDao.updateState(timer.id!!, it.withoutBoot()) }
            }
        }
    }

    /** Finishes timers that are due and schedules the next wake-up. Safe to call at any time. */
    fun reconcile() = inBackground {
        val changed = synchronized(lock) { finishDueTimers() }
        if (changed) {
            EventBus.getDefault().post(TimerEvent.Refresh)
            updateRunningTimers(context)
        }
    }

    /** Makes finished timers quiet when an alarm starts to ring, and lets them be heard after it. */
    fun updateFinishedAlerts() = inBackground {
        synchronized(lock) {
            val ids = remindedIds + notificationHelper.getShownTimerIds()
            if (ids.isNotEmpty()) {
                timerDao.getTimers()
                    .filter { it.id in ids && it.state is TimerState.Finished }
                    .forEach { showFinishedNotification(it, it.id!!) }
            }
        }
    }

    private fun changeState(id: Int, change: (TimerState, TimerClock) -> TimerState) {
        val clock = context.readTimerClock()
        inBackground {
            val changed = synchronized(lock) {
                val timer = timerDao.getTimer(id) ?: return@synchronized false
                val state = change(timer.state, clock)
                when {
                    timer.oneShot && state is TimerState.Idle -> timerDao.deleteTimer(id)
                    state != timer.state -> timerDao.updateState(id, state)
                    else -> return@synchronized false
                }
                if (timer.state is TimerState.Finished) {
                    remindedIds -= id
                    context.hideNotification(id)
                }
                finishDueTimers()
                true
            }
            if (changed) {
                EventBus.getDefault().post(TimerEvent.Refresh)
            }
        }
    }

    private fun finishDueTimers(): Boolean {
        val clock = context.readTimerClock()
        var changed = false
        var nextEnd: Long? = null
        val timers = timerDao.getTimers()
        timers.forEach { timer ->
            val id = timer.id ?: return@forEach
            val state = timer.state as? TimerState.Running ?: return@forEach
            val running = state.anchored(clock)
            if (running.remaining(clock) == 0L) {
                if (!changed) {
                    notificationHelper.deleteUnusedChannels(timers)
                }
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
        // The next one may have become due while a notification was built.
        if (nextEnd?.let { it <= SystemClock.elapsedRealtime() } == true) return finishDueTimers()
        TimerWakeUp.schedule(context, nextEnd)
        return changed
    }

    private fun showFinishedNotification(timer: Timer, id: Int) {
        try {
            notificationHelper.showFinishedTimer(timer, id, quiet = mutableRinging.value.active != null)
            remindedIds += id
        } catch (e: Exception) {
            context.showErrorToast(e)
        }
    }

    companion object {
        private val lock = Any()

        /** Finished timers this process still reminds of. */
        private val remindedIds = mutableSetOf<Int>()

        // One thread keeps the actions of the user in order.
        private val executor = Executors.newSingleThreadExecutor()

        /** Waits for the changes that were asked for before. */
        fun awaitChanges() {
            executor.submit {}.get()
        }

        private fun inBackground(block: () -> Unit) =
            if (isOnMainThread()) executor.execute { attempt(block) } else attempt(block)

        /** Every process start gets here, also one for an alarm, which has to ring when the storage is full. */
        private fun attempt(block: () -> Unit) {
            try {
                block()
            } catch (e: SQLiteException) {
                Log.e("TimerHelper", "Timers are not available", e)
            }
        }
    }
}
