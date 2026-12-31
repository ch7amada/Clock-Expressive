package org.fossify.clock.models

import androidx.annotation.Keep
import kotlinx.serialization.Transient
import kotlin.math.abs

private const val NOT_ANCHORED = 0
private const val UNKNOWN_BOOT = Int.MIN_VALUE
internal const val MAX_WALL_DRIFT = 1000L // small enough to ignore, so that it causes no writes

/**
 * A running timer is stored once, with the moment it ends, and its remaining time is derived from that.
 * All fields are persisted by name, so do not rename them.
 */
@Keep
@kotlinx.serialization.Serializable
sealed class TimerState {
    @Keep
    @kotlinx.serialization.Serializable
    object Idle : TimerState()

    /**
     * @param duration full length of the timer
     * @param tick time that was left at the last start, or when a row without an end was written
     * @param endsAtElapsed end on the monotonic clock, which is valid during boot [bootCount] only
     * @param endsAtWall end on the wall clock, used only after a reboot and corrected when that clock is changed
     *
     * The end only makes sense on this device, so backups omit it and keep their original format.
     */
    @Keep
    @kotlinx.serialization.Serializable
    data class Running(
        val duration: Long,
        val tick: Long,
        @Transient val endsAtElapsed: Long = 0,
        @Transient val endsAtWall: Long = 0,
        @Transient val bootCount: Int = NOT_ANCHORED,
    ) : TimerState() {
        fun remaining(clock: TimerClock): Long = when (bootCount) {
            clock.bootCount, NOT_ANCHORED -> remaining(clock.elapsed)
            else -> (endsAtWall - clock.wall).coerceAtMost(tick).coerceAtLeast(0)
        }

        /** Remaining time of a timer that was anchored during the current boot. */
        fun remaining(elapsed: Long): Long =
            (if (bootCount == NOT_ANCHORED) tick else endsAtElapsed - elapsed).coerceAtMost(tick).coerceAtLeast(0)

        /** Leaves only the wall clock to tell the end of a timer that was anchored on another device. */
        fun withoutBoot(): Running = if (bootCount == NOT_ANCHORED) this else copy(bootCount = UNKNOWN_BOOT)

        /** Fixes the end of rows from older versions, backups and previous boots, or after a wall clock change. */
        fun anchored(clock: TimerClock): Running {
            if (bootCount == clock.bootCount) {
                val wall = clock.wall + endsAtElapsed - clock.elapsed
                return if (abs(wall - endsAtWall) < MAX_WALL_DRIFT) this else copy(endsAtWall = wall)
            }
            val remaining = remaining(clock)
            return Running(
                duration = duration,
                tick = remaining,
                endsAtElapsed = clock.elapsed + remaining,
                endsAtWall = clock.wall + remaining,
                bootCount = clock.bootCount,
            )
        }
    }

    @Keep
    @kotlinx.serialization.Serializable
    data class Paused(val duration: Long, val tick: Long) : TimerState()

    @Keep
    @kotlinx.serialization.Serializable
    object Finished : TimerState()

    /** Starts an idle or finished timer with [duration], or resumes a paused one. */
    fun started(duration: Long, clock: TimerClock): TimerState = when (this) {
        is Running -> anchored(clock)
        is Paused -> Running(this.duration, tick).anchored(clock)
        is Idle, is Finished -> Running(duration, duration).anchored(clock)
    }

    /** A timer that is not running, or that is already due, stays as it is. */
    fun paused(clock: TimerClock): TimerState {
        val remaining = (this as? Running)?.remaining(clock) ?: 0
        return if (this is Running && remaining > 0) Paused(duration, remaining) else this
    }

    /** The state as it should appear in a backup, where [Running.tick] is all there is to resume from. */
    fun forBackup(clock: TimerClock): TimerState =
        if (this is Running) Running(duration, remaining(clock)) else this
}

/** Time until a countdown, which shows started seconds in full, changes its text. */
fun millisToNextSecond(remaining: Long): Long = if (remaining > 0) (remaining - 1) % 1000 + 1 else 1000

/** One reading of the clocks a timer can be measured with. [bootCount], never 0, tells the boot of [elapsed]. */
data class TimerClock(val elapsed: Long, val wall: Long, val bootCount: Int)
