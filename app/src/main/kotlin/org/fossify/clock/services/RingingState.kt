package org.fossify.clock.services

import kotlinx.coroutines.flow.MutableStateFlow
import org.fossify.clock.models.Alarm
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes

/** What [AlarmService] is doing. Only the service changes it, see [AlarmService.ringing] for everything else. */
internal val mutableRinging = MutableStateFlow(RingingState())

/**
 * Which alarms are ringing, oldest first. Only the first one is shown and heard; the others wait until it is
 * dismissed, snoozed or times out.
 *
 * Every command is decided from the alarm id alone. STOP in particular never depends on the database, where the
 * row of a one-shot alarm may already be gone.
 */
internal data class RingingState(
    val alarms: List<Alarm> = emptyList(),
    private val silencedId: Int? = null,
) {
    val active: Alarm? get() = alarms.firstOrNull()

    /** The alarm that should be heard, null while [active] is silenced to pick a snooze duration. */
    val audible: Alarm? get() = active?.takeIf { it.id != silencedId }

    /** Repeating this for a ringing alarm refreshes it in place. It never rings twice nor moves in the queue. */
    fun start(alarm: Alarm) = RingingState(
        alarms = if (alarms.any { it.id == alarm.id }) {
            alarms.map { if (it.id == alarm.id) alarm else it }
        } else {
            alarms + alarm
        },
        silencedId = silencedId.takeIf { it != alarm.id },
    )

    fun stop(alarmId: Int) = RingingState(
        alarms = alarms.filter { it.id != alarmId },
        silencedId = silencedId.takeIf { it != alarmId },
    )

    /**
     * A command [replayed] after the process died is outdated. The dialog that asked for silence is gone, so nobody
     * would end it.
     */
    fun silence(alarmId: Int, replayed: Boolean = false) =
        if (active?.id == alarmId && !replayed) copy(silencedId = alarmId) else this

    fun resume(alarmId: Int) = copy(silencedId = silencedId.takeIf { it != alarmId })

    /**
     * How long this may last: [ringingLimit] while an alarm is heard, after which it counts as missed, and
     * [MAX_SILENCE] while it is silenced, after which it is heard again. As the limit only runs while there is
     * sound, silence always ends with sound and never with a missed alarm.
     *
     * A call makes the alarm quiet, so a short limit must not run out before it ends.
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
