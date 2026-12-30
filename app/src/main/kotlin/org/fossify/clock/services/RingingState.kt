package org.fossify.clock.services

import org.fossify.clock.models.Alarm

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

    fun silence(alarmId: Int) = if (active?.id == alarmId) copy(silencedId = alarmId) else this

    fun resume(alarmId: Int) = copy(silencedId = silencedId.takeIf { it != alarmId })
}
