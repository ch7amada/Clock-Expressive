package org.fossify.clock.helpers

import android.content.Context
import android.database.sqlite.SQLiteException
import android.os.SystemClock
import android.util.Log
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.hideNotification
import org.fossify.clock.extensions.timerDb
import org.fossify.clock.models.Timer
import org.fossify.clock.models.TimerClock
import org.fossify.clock.models.TimerEvent
import org.fossify.clock.models.TimerState
import org.fossify.clock.services.AlarmService
import org.fossify.clock.services.updateRunningTimers
import org.fossify.commons.extensions.isCredentialStorageAvailable
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.helpers.isOnMainThread
import org.greenrobot.eventbus.EventBus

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
        callback(orElse(emptyList()) { timerDao.getTimers() })
    }

    fun getRunningTimers(callback: (timers: List<Timer>) -> Unit) = inBackground {
        val timers = if (context.config.mayHaveRunningTimers) orElse(emptyList()) { timerDao.getTimers() } else emptyList()
        callback(timers.filter { it.state is TimerState.Running })
    }

    fun tryGetTimer(timerId: Int, callback: (timer: Timer?) -> Unit) = inBackground {
        callback(orElse(null) { timerDao.getTimer(timerId) })
    }

    fun findTimers(seconds: Int, label: String, callback: (timers: List<Timer>) -> Unit) = inBackground {
        callback(orElse(emptyList()) { timerDao.findTimers(seconds, label) })
    }

    /**
     * Stores the settings of [timer]. An existing timer keeps its state, which may have changed since it was read.
     * The id is -1 if that failed.
     */
    fun insertOrUpdateTimer(timer: Timer, callback: (id: Long) -> Unit = {}) = inBackground {
        val id = write(-1L) {
            if (timer.state is TimerState.Running) {
                context.config.mayHaveRunningTimers = true
            }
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
        EventBus.getDefault().post(TimerEvent.Refresh)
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
        write(Unit) {
            if (timerDao.getTimer(id)?.state is TimerState.Finished) {
                stopRinging(id)
            }
            timerDao.deleteTimer(id)
            finishDueTimers()
        }
        EventBus.getDefault().post(TimerEvent.Refresh)
    }

    /** For timers restored from another phone, whose boots are counted independently. */
    fun forgetBoot() = inBackground {
        synchronized(lock) {
            // The settings may still be those from before the restore.
            context.config.mayHaveRunningTimers = true
            timerDao.getTimers().forEach { timer ->
                (timer.state as? TimerState.Running)?.let { timerDao.updateState(timer.id!!, it.withoutBoot()) }
            }
        }
    }

    /** Finishes timers that are due and schedules the next wake-up. Safe to call at any time. */
    fun reconcile() = inBackground {
        // After a restart they wait until the phone is unlocked.
        if (!context.isCredentialStorageAvailable) return@inBackground
        val changed = write(false) { context.config.mayHaveRunningTimers && finishDueTimers() }
        if (changed) {
            EventBus.getDefault().post(TimerEvent.Refresh)
            updateRunningTimers(context)
        }
    }

    private fun changeState(id: Int, change: (TimerState, TimerClock) -> TimerState) {
        val clock = context.readTimerClock()
        inBackground {
            val changed = write(false) {
                val timer = timerDao.getTimer(id) ?: return@write false
                val state = change(timer.state, clock)
                if (state is TimerState.Running) {
                    context.config.mayHaveRunningTimers = true
                }
                when {
                    timer.oneShot && state is TimerState.Idle -> timerDao.deleteTimer(id)
                    state != timer.state -> timerDao.updateState(id, state)
                    else -> return@write false
                }
                if (timer.state is TimerState.Finished) {
                    stopRinging(id)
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
        var unsaved = false
        var nextEnd: Long? = null
        var timers = timerDao.getTimers()
        if (timers.any { (it.state as? TimerState.Running)?.remaining(clock) == 0L }) {
            timers = orElse(timers) { notificationHelper.replaceOldChannels(timers, timerDao::insertOrUpdateTimer) }
        }
        val refused = ringForRefused(timers).toMutableSet()
        timers.forEach { timer ->
            val id = timer.id ?: return@forEach
            val state = timer.state as? TimerState.Running ?: return@forEach
            val running = state.anchored(clock)
            if (running.remaining(clock) == 0L) {
                // Ring before storing the result, so that a timer is rather repeated than lost if the process dies.
                if (!AlarmService.startTimer(context, timer)) {
                    notificationHelper.showFallback(timer)
                    refused += id.toString()
                    context.config.refusedTimers = refused
                    TimerWakeUp.scheduleRetry(context)
                }
                val saved = orElse(false) {
                    timerDao.updateState(id, TimerState.Finished)
                    true
                }
                if (!saved) unsaved = true
                changed = true
            } else {
                nextEnd = minOf(nextEnd ?: Long.MAX_VALUE, running.endsAtElapsed)
                if (running != state) {
                    orElse(Unit) { timerDao.updateState(id, running) }
                    changed = true
                }
            }
        }
        // The next one may have become due while the service was started.
        if (nextEnd?.let { it <= SystemClock.elapsedRealtime() } == true) return finishDueTimers() || changed
        TimerWakeUp.schedule(context, nextEnd)
        context.config.mayHaveRunningTimers = nextEnd != null || unsaved || refused.isNotEmpty()
        return changed
    }

    private inline fun <T> write(fallback: T, block: () -> T): T = orElse(fallback) { synchronized(lock, block) }

    /** A database that is damaged or has no space left must neither end the app nor keep other timers from ringing. */
    private inline fun <T> orElse(fallback: T, block: () -> T): T = try {
        block()
    } catch (e: SQLiteException) {
        context.showErrorToast(e)
        fallback
    }

    /** The service takes over from the notification as soon as it is allowed, which it is after an exact alarm. */
    private fun ringForRefused(timers: List<Timer>): Set<String> {
        val waiting = context.config.refusedTimers
        val refused = timers.filter { timer ->
            when {
                timer.id.toString() !in waiting || timer.state !is TimerState.Finished -> false
                AlarmService.startTimer(context, timer) -> {
                    context.hideNotification(timer.id!!)
                    false
                }
                else -> true
            }
        }.map { it.id.toString() }.toSet()
        if (refused != waiting) {
            context.config.refusedTimers = refused
            if (refused.isEmpty()) TimerWakeUp.cancelRetry(context)
        }
        return refused
    }

    /** Does not ask whether it rings, as the command to ring may still be on its way. */
    private fun stopRinging(id: Int) {
        AlarmService.stopTimer(context, id)
        context.hideNotification(id)
    }

    companion object {
        private val lock = Any()

        // One thread keeps the actions of the user in order.
        private val executor = newSerialExecutor("TimerHelper")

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
