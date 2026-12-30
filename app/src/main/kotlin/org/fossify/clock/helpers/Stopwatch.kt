package org.fossify.clock.helpers

import android.os.SystemClock
import org.fossify.clock.models.Lap
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The stopwatch only keeps the moments it was started at. Whoever shows a time reads [totalTime] and [lapTime] as
 * often as needed, so a running stopwatch does no work by itself.
 */
object Stopwatch {
    internal var now: () -> Long = SystemClock::elapsedRealtime // replaced in tests
    private var startTime = 0L
    private var accumulatedTime = 0L
    private var lapStartTime = 0L
    private var accumulatedLapTime = 0L
    private var currentLap = 1

    private val stateListeners = CopyOnWriteArraySet<StateListener>()

    val laps = ArrayList<Lap>()
    var state = State.STOPPED
        private set(value) {
            field = value
            stateListeners.forEach {
                it.onStateChanged(value)
            }
        }

    val totalTime get() = accumulatedTime + if (state == State.RUNNING) now() - startTime else 0

    val lapTime get() = accumulatedLapTime + if (state == State.RUNNING) now() - lapStartTime else 0

    fun reset() {
        accumulatedTime = 0L
        accumulatedLapTime = 0L
        currentLap = 1
        laps.clear()
        state = State.STOPPED
    }

    fun toggle() {
        val now = now()
        if (state != State.RUNNING) {
            startTime = now
            lapStartTime = now
            state = State.RUNNING
        } else {
            accumulatedTime += now - startTime
            accumulatedLapTime += now - lapStartTime
            state = State.PAUSED
        }
    }

    fun lap() {
        if (state != State.RUNNING) return

        val now = now()
        val lapDuration = accumulatedLapTime + (now - lapStartTime)
        val totalDuration = accumulatedTime + (now - startTime)

        val lap = Lap(id = currentLap++, lapTime = lapDuration, totalTime = totalDuration)
        laps.add(0, lap)
        lapStartTime = now
        accumulatedLapTime = 0L
    }

    /**
     * Adds a listener, which gets the current state immediately. To avoid memory leaks it should be removed again.
     */
    fun addStateListener(listener: StateListener) {
        stateListeners.add(listener)
        listener.onStateChanged(state)
    }

    fun removeStateListener(listener: StateListener) {
        stateListeners.remove(listener)
    }


    enum class State {
        RUNNING,
        PAUSED,
        STOPPED
    }

    fun interface StateListener {
        fun onStateChanged(state: State)
    }
}
