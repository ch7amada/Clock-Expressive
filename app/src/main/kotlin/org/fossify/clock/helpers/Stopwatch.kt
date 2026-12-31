package org.fossify.clock.helpers

import android.content.Context
import android.os.SystemClock
import org.fossify.clock.extensions.config
import org.fossify.clock.models.Lap
import org.fossify.clock.models.StopwatchData
import org.fossify.clock.models.TimerClock
import java.util.concurrent.CopyOnWriteArraySet

/**
 * The stopwatch only keeps the moments it was started at. Whoever shows a time reads [totalTime] and [lapTime] as
 * often as needed, so a running stopwatch does no work by itself. It is stored with every action of the user and read
 * once per process.
 */
object Stopwatch {
    internal var now: () -> Long = SystemClock::elapsedRealtime // replaced in tests
    private var storage: Storage? = null
    private var loaded: StopwatchData? = null

    private val stateListeners = CopyOnWriteArraySet<StateListener>()

    private var data: StopwatchData
        get() = loaded ?: (storage?.run { load()?.continued(clock()) } ?: StopwatchData()).also { loaded = it }
        set(value) {
            loaded = value
            storage?.save(value)
        }

    /** All laps, the latest one first. */
    val laps: List<Lap> get() = data.laps

    val state get() = data.state

    val totalTime get() = data.totalTime(now())

    val lapTime get() = data.lapTime(now())

    fun init(context: Context) = use(ConfigStorage(context))

    /** Whatever is in [storage] replaces the current state as soon as somebody asks for it. */
    internal fun use(storage: Storage?) {
        this.storage = storage
        loaded = null
    }

    fun reset() = changeState(StopwatchData())

    fun toggle() = changeState(data.toggled(storage?.clock() ?: TimerClock(now(), 0, 0)))

    fun lap() {
        if (state == State.RUNNING) {
            data = data.withLap(now())
        }
    }

    private fun changeState(changed: StopwatchData) {
        data = changed
        stateListeners.forEach { it.onStateChanged(changed.state) }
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

    internal interface Storage {
        fun load(): StopwatchData?
        fun save(data: StopwatchData)
        fun clock(): TimerClock
    }

    private class ConfigStorage(private val context: Context) : Storage {
        override fun load() = context.config.stopwatch
        override fun save(data: StopwatchData) {
            context.config.stopwatch = data.takeIf { it.state != State.STOPPED }
        }

        override fun clock() = context.readTimerClock()
    }
}
