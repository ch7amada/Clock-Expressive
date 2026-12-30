package org.fossify.clock.services

import org.fossify.clock.models.Alarm

internal enum class AlarmCommand {
    START,
    STOP,
    SILENCE,
    RESUME,
    UNKNOWN,
}

internal sealed interface AlarmRingingDecision {
    /** Start ringing [alarm] from an idle state. */
    data class StartRinging(val alarm: Alarm) : AlarmRingingDecision

    /** Same alarm is already active; if [restartEffects] is true, restart sound/vibration/auto-dismiss. */
    data class KeepOrResumeActive(val alarm: Alarm, val restartEffects: Boolean) : AlarmRingingDecision

    /** Another alarm is currently active; [queued] is queued behind it. */
    data class Enqueued(val active: Alarm, val queued: Alarm, val queueSize: Int) : AlarmRingingDecision

    /** Silence sound/vibration while keeping [alarm] active (e.g., snooze duration picker open). */
    data class SilenceActive(val alarm: Alarm) : AlarmRingingDecision

    /** Active alarm [stoppedAlarmId] ended and [nextAlarm] was promoted from the queue. */
    data class AdvanceToNext(val stoppedAlarmId: Int, val nextAlarm: Alarm) : AlarmRingingDecision

    /** Active alarm [stoppedAlarmId] ended and no queued alarms remain; tear down and stopSelf. */
    data class StopAll(val stoppedAlarmId: Int) : AlarmRingingDecision

    /** Queued alarm [removedAlarmId] was stopped; [active] continues ringing. */
    data class RemovedFromQueue(val removedAlarmId: Int, val active: Alarm) : AlarmRingingDecision

    /** No active alarm in memory; clean up notifications/effects and stopSelf. */
    data object CleanupAndStop : AlarmRingingDecision

    /** Stale or invalid command while [activeAlarmId] is ringing; keep ringing unchanged. */
    data class IgnoreWhileActive(val activeAlarmId: Int) : AlarmRingingDecision
}

/**
 * Pure, unit-testable decision logic for [AlarmService].
 *
 * STOP, SILENCE, and RESUME (when already active) are always decided purely from the command
 * and alarm id without any database lookup, so deleting a one-shot alarm row or restarting the
 * service can never leave an alarm stuck ringing.
 */
internal class AlarmRingingStateMachine {
    private val queue = ArrayDeque<Alarm>()

    var activeAlarm: Alarm? = null
        private set

    var isSilenced: Boolean = false
        private set

    val queuedAlarms: List<Alarm>
        get() = queue.toList()

    fun hasQueuedAlarm(excludingId: Int = INVALID_ALARM_ID): Boolean =
        queue.any { it.id != excludingId }

    fun handleCommand(
        command: AlarmCommand,
        alarmId: Int,
        loadAlarm: (Int) -> Alarm?,
    ): AlarmRingingDecision = when (command) {
        AlarmCommand.STOP -> handleStop(alarmId)
        AlarmCommand.SILENCE -> handleSilence(alarmId)
        AlarmCommand.RESUME -> handleResume(alarmId, loadAlarm)
        AlarmCommand.START -> handleStart(alarmId, loadAlarm)
        AlarmCommand.UNKNOWN -> {
            val current = activeAlarm
            if (current == null) AlarmRingingDecision.CleanupAndStop else AlarmRingingDecision.IgnoreWhileActive(current.id)
        }
    }

    fun handleAutoDismiss(alarmId: Int): Pair<Alarm, AlarmRingingDecision>? {
        val current = activeAlarm ?: return null
        if (current.id != alarmId) return null
        return current to handleStop(alarmId)
    }

    fun clear() {
        activeAlarm = null
        isSilenced = false
        queue.clear()
    }

    private fun handleStop(alarmId: Int): AlarmRingingDecision {
        val current = activeAlarm
        if (alarmId == INVALID_ALARM_ID) {
            return if (current == null && queue.isEmpty()) {
                AlarmRingingDecision.CleanupAndStop
            } else {
                val stoppedId = current?.id ?: INVALID_ALARM_ID
                clear()
                AlarmRingingDecision.StopAll(stoppedId)
            }
        }

        if (current != null && current.id == alarmId) {
            val next = queue.removeFirstOrNull()
            return if (next != null) {
                activeAlarm = next
                isSilenced = false
                AlarmRingingDecision.AdvanceToNext(stoppedAlarmId = alarmId, nextAlarm = next)
            } else {
                activeAlarm = null
                isSilenced = false
                AlarmRingingDecision.StopAll(stoppedAlarmId = alarmId)
            }
        }

        val removedFromQueue = queue.removeAll { it.id == alarmId }
        if (removedFromQueue) {
            return if (current != null) {
                AlarmRingingDecision.RemovedFromQueue(removedAlarmId = alarmId, active = current)
            } else {
                AlarmRingingDecision.CleanupAndStop
            }
        }

        return if (current == null) {
            AlarmRingingDecision.CleanupAndStop
        } else {
            AlarmRingingDecision.IgnoreWhileActive(current.id)
        }
    }

    private fun handleSilence(alarmId: Int): AlarmRingingDecision {
        val current = activeAlarm ?: return AlarmRingingDecision.CleanupAndStop
        return if (alarmId == INVALID_ALARM_ID || current.id == alarmId) {
            isSilenced = true
            AlarmRingingDecision.SilenceActive(current)
        } else {
            AlarmRingingDecision.IgnoreWhileActive(current.id)
        }
    }

    private fun handleResume(alarmId: Int, loadAlarm: (Int) -> Alarm?): AlarmRingingDecision {
        val current = activeAlarm
        if (current != null) {
            return if (alarmId == INVALID_ALARM_ID || current.id == alarmId) {
                val wasSilenced = isSilenced
                isSilenced = false
                AlarmRingingDecision.KeepOrResumeActive(current, restartEffects = wasSilenced)
            } else {
                AlarmRingingDecision.IgnoreWhileActive(current.id)
            }
        }

        if (alarmId == INVALID_ALARM_ID) {
            return AlarmRingingDecision.CleanupAndStop
        }
        val loaded = loadAlarm(alarmId) ?: return AlarmRingingDecision.CleanupAndStop
        activeAlarm = loaded
        isSilenced = false
        return AlarmRingingDecision.StartRinging(loaded)
    }

    private fun handleStart(alarmId: Int, loadAlarm: (Int) -> Alarm?): AlarmRingingDecision {
        val current = activeAlarm
        if (alarmId == INVALID_ALARM_ID) {
            return if (current == null) AlarmRingingDecision.CleanupAndStop else AlarmRingingDecision.IgnoreWhileActive(current.id)
        }

        val loaded = loadAlarm(alarmId)
            ?: return if (current == null) AlarmRingingDecision.CleanupAndStop else AlarmRingingDecision.IgnoreWhileActive(current.id)

        if (current == null) {
            activeAlarm = loaded
            isSilenced = false
            return AlarmRingingDecision.StartRinging(loaded)
        }

        if (current.id == loaded.id) {
            val wasSilenced = isSilenced
            activeAlarm = loaded
            isSilenced = false
            return AlarmRingingDecision.KeepOrResumeActive(loaded, restartEffects = wasSilenced)
        }

        val existingIndex = queue.indexOfFirst { it.id == loaded.id }
        if (existingIndex >= 0) {
            queue[existingIndex] = loaded
        } else {
            queue.addLast(loaded)
        }
        return AlarmRingingDecision.Enqueued(active = current, queued = loaded, queueSize = queue.size)
    }

    companion object {
        const val INVALID_ALARM_ID = -1
    }
}
