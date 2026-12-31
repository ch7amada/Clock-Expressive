package org.fossify.clock.models

import androidx.annotation.Keep
import org.fossify.clock.helpers.Stopwatch.State
import kotlin.math.abs

/**
 * All fields are persisted by name, so do not rename them.
 *
 * @param accumulated time until the last start
 * @param startedAtElapsed last start on the monotonic clock, which is valid during boot [bootCount] only
 * @param startedAtWall last start on the wall clock, used only after a reboot
 * @param lapTotals total time at the end of each lap, in the order they were recorded
 */
@Keep
@kotlinx.serialization.Serializable
data class StopwatchData(
    val state: State = State.STOPPED,
    val accumulated: Long = 0,
    val startedAtElapsed: Long = 0,
    val startedAtWall: Long = 0,
    val bootCount: Int = 0,
    val lapTotals: List<Long> = emptyList(),
) {
    val laps: List<Lap>
        get() = lapTotals.mapIndexed { index, total ->
            Lap(id = index + 1, lapTime = total - (lapTotals.getOrNull(index - 1) ?: 0), totalTime = total)
        }.asReversed()

    fun totalTime(elapsed: Long) = accumulated + if (state == State.RUNNING) elapsed - startedAtElapsed else 0

    fun lapTime(elapsed: Long) = totalTime(elapsed) - (lapTotals.lastOrNull() ?: 0)

    fun withLap(elapsed: Long) = copy(lapTotals = lapTotals + totalTime(elapsed))

    fun toggled(clock: TimerClock) = if (state == State.RUNNING) {
        copy(state = State.PAUSED, accumulated = totalTime(clock.elapsed))
    } else {
        startedAt(clock)
    }

    /** What was stored before the process died. After a reboot only the wall clock knows how long it has been. */
    fun continued(clock: TimerClock) = when {
        state != State.RUNNING -> this
        bootCount == clock.bootCount && startedAtElapsed <= clock.elapsed -> this
        else -> copy(accumulated = accumulated + (clock.wall - startedAtWall).coerceAtLeast(0)).startedAt(clock)
    }

    /** Moves the start along with the wall clock when that was changed, as only a reboot may count for the time. */
    fun anchored(clock: TimerClock): StopwatchData {
        if (state != State.RUNNING || bootCount != clock.bootCount) return this
        val wall = clock.wall - (clock.elapsed - startedAtElapsed)
        return if (abs(wall - startedAtWall) < MAX_WALL_DRIFT) this else copy(startedAtWall = wall)
    }

    /** For another phone, whose boots are counted independently. Only the wall clock is left to tell the time. */
    fun withoutBoot() = copy(bootCount = 0)

    private fun startedAt(clock: TimerClock) = copy(
        state = State.RUNNING,
        startedAtElapsed = clock.elapsed,
        startedAtWall = clock.wall,
        bootCount = clock.bootCount,
    )
}
