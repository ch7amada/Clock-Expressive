package org.fossify.clock.services

import kotlinx.coroutines.flow.MutableStateFlow
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.Reminder
import org.fossify.clock.models.Timer
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** What [AlarmService] is doing. Only the service changes it, see [AlarmService.ringing] for everything else. */
internal val mutableRinging = MutableStateFlow(RingingState())

/**
 * Which alarms and finished timers are ringing, oldest first. Only one is shown and heard. The others wait until it is
 * dismissed, snoozed or times out, and timers also wait for all alarms.
 *
 * Every command is decided from the id alone. STOP in particular never depends on the database, where the row of a
 * one-shot alarm or timer may already be gone.
 */
internal data class RingingState(
    val alarms: List<Alarm> = emptyList(),
    val timers: List<Timer> = emptyList(),
    private val silencedId: Int? = null,
) {
    val active: Reminder? get() = alarms.firstOrNull() ?: timers.firstOrNull()

    /** What should be heard, null while the [active] alarm is silenced to pick a snooze duration. */
    val audible: Reminder? get() = active?.takeIf { it !is Alarm || it.id != silencedId }

    val waitingTimers: List<Timer> get() = if (alarms.isEmpty()) timers.drop(1) else timers

    /** Repeating this for a ringing alarm refreshes it in place. It never rings twice nor moves in the queue. */
    fun start(alarm: Alarm) = copy(
        alarms = alarms.withReminder(alarm),
        silencedId = silencedId.takeIf { it != alarm.id },
    )

    fun start(timer: Timer) = copy(timers = timers.withReminder(timer))

    private fun <T : Reminder> List<T>.withReminder(new: T) =
        if (any { it.id == new.id }) map { if (it.id == new.id) new else it } else this + new

    fun stop(alarmId: Int) = copy(
        alarms = alarms.filter { it.id != alarmId },
        silencedId = silencedId.takeIf { it != alarmId },
    )

    fun stopTimer(timerId: Int) = copy(timers = timers.filter { it.id != timerId })

    /**
     * A command [replayed] after the process died is outdated. The dialog that asked for silence is gone, so nobody
     * would end it.
     */
    fun silence(alarmId: Int, replayed: Boolean = false) =
        if (alarms.firstOrNull()?.id == alarmId && !replayed) copy(silencedId = alarmId) else this

    fun resume(alarmId: Int) = copy(silencedId = silencedId.takeIf { it != alarmId })

    /**
     * How long this may last: [ringingLimit] while something is heard, after which an alarm counts as missed, and
     * [MAX_SILENCE] while an alarm is silenced, after which it is heard again. As the limit only runs while there is
     * sound, silence always ends with sound and never with a missed alarm.
     *
     * A call makes the sound quiet, so a short limit must not run out before it ends.
     */
    fun timeout(ringingLimit: Duration, inCall: Boolean = false) = when {
        audible == null -> MAX_SILENCE
        inCall -> maxOf(ringingLimit, MIN_LIMIT_IN_CALL)
        else -> ringingLimit
    }

    companion object {
        /** Whoever falls asleep while choosing a snooze duration still has to be woken up. */
        val MAX_SILENCE = 1.minutes

        val MIN_LIMIT_IN_CALL = 30.minutes
    }
}
