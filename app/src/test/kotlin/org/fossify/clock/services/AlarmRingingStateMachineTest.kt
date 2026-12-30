package org.fossify.clock.services

import org.fossify.clock.models.Alarm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlarmRingingStateMachineTest {

    private fun alarm(id: Int, oneShot: Boolean = true, label: String = "Alarm $id") = Alarm(
        id = id,
        timeInMinutes = 420,
        days = 0,
        isEnabled = true,
        vibrate = true,
        soundTitle = "Default",
        soundUri = "content://alarm/$id",
        label = label,
        oneShot = oneShot,
    )

    @Test
    fun stopDoesNotConsultDatabaseAndStopsEvenWhenRowDeleted() {
        val sm = AlarmRingingStateMachine()
        val first = alarm(1, oneShot = true)

        assertEquals(
            AlarmRingingDecision.StartRinging(first),
            sm.handleCommand(AlarmCommand.START, first.id) { first },
        )

        var dbLookupCalled = false
        val stopDecision = sm.handleCommand(AlarmCommand.STOP, first.id) {
            dbLookupCalled = true
            null
        }

        assertFalse("STOP must never query the database", dbLookupCalled)
        assertEquals(AlarmRingingDecision.StopAll(first.id), stopDecision)
        assertNull(sm.activeAlarm)
        assertTrue(sm.queuedAlarms.isEmpty())
    }

    @Test
    fun stopAfterServiceRestartCleansUpWithoutDbLookup() {
        val sm = AlarmRingingStateMachine()
        var dbLookupCalled = false

        val decision = sm.handleCommand(AlarmCommand.STOP, 42) {
            dbLookupCalled = true
            null
        }

        assertFalse(dbLookupCalled)
        assertEquals(AlarmRingingDecision.CleanupAndStop, decision)
        assertNull(sm.activeAlarm)
    }

    @Test
    fun stopWithInvalidIdStopsActiveAndClearsQueue() {
        val sm = AlarmRingingStateMachine()
        val a = alarm(1)
        val b = alarm(2)

        sm.handleCommand(AlarmCommand.START, a.id) { a }
        sm.handleCommand(AlarmCommand.START, b.id) { b }

        val decision = sm.handleCommand(AlarmCommand.STOP, AlarmRingingStateMachine.INVALID_ALARM_ID) {
            error("STOP must not call loadAlarm")
        }

        assertEquals(AlarmRingingDecision.StopAll(a.id), decision)
        assertNull(sm.activeAlarm)
        assertTrue(sm.queuedAlarms.isEmpty())
    }

    @Test
    fun twoSimultaneousAlarmsQueueAndAdvanceOnStop() {
        val sm = AlarmRingingStateMachine()
        val a = alarm(10, label = "First")
        val b = alarm(20, label = "Second")

        assertEquals(
            AlarmRingingDecision.StartRinging(a),
            sm.handleCommand(AlarmCommand.START, a.id) { a },
        )
        assertEquals(
            AlarmRingingDecision.Enqueued(active = a, queued = b, queueSize = 1),
            sm.handleCommand(AlarmCommand.START, b.id) { b },
        )
        assertEquals(a, sm.activeAlarm)
        assertTrue(sm.hasQueuedAlarm(excludingId = a.id))

        // Dismiss first (even if one-shot DB row is already deleted) -> promotes second.
        val advance = sm.handleCommand(AlarmCommand.STOP, a.id) { error("No DB lookup on STOP") }
        assertEquals(AlarmRingingDecision.AdvanceToNext(stoppedAlarmId = a.id, nextAlarm = b), advance)
        assertEquals(b, sm.activeAlarm)
        assertFalse(sm.hasQueuedAlarm(excludingId = b.id))

        // Dismiss second -> stops everything.
        val stopAll = sm.handleCommand(AlarmCommand.STOP, b.id) { error("No DB lookup on STOP") }
        assertEquals(AlarmRingingDecision.StopAll(stoppedAlarmId = b.id), stopAll)
        assertNull(sm.activeAlarm)
    }

    @Test
    fun duplicateStartForQueuedAlarmDoesNotDuplicateQueueEntry() {
        val sm = AlarmRingingStateMachine()
        val a = alarm(1)
        val b1 = alarm(2, label = "Old")
        val b2 = alarm(2, label = "Updated")

        sm.handleCommand(AlarmCommand.START, a.id) { a }
        sm.handleCommand(AlarmCommand.START, b1.id) { b1 }
        val secondEnqueue = sm.handleCommand(AlarmCommand.START, b2.id) { b2 }

        assertEquals(AlarmRingingDecision.Enqueued(active = a, queued = b2, queueSize = 1), secondEnqueue)
        assertEquals(listOf(b2), sm.queuedAlarms)
    }

    @Test
    fun stopForQueuedAlarmRemovesItWithoutStoppingActiveAlarm() {
        val sm = AlarmRingingStateMachine()
        val a = alarm(1)
        val b = alarm(2)

        sm.handleCommand(AlarmCommand.START, a.id) { a }
        sm.handleCommand(AlarmCommand.START, b.id) { b }

        val decision = sm.handleCommand(AlarmCommand.STOP, b.id) { error("No DB lookup on STOP") }
        assertEquals(AlarmRingingDecision.RemovedFromQueue(removedAlarmId = b.id, active = a), decision)
        assertEquals(a, sm.activeAlarm)
        assertTrue(sm.queuedAlarms.isEmpty())
    }

    @Test
    fun staleStopDoesNotStopDifferentActiveAlarm() {
        val sm = AlarmRingingStateMachine()
        val a = alarm(1)
        val b = alarm(2)

        sm.handleCommand(AlarmCommand.START, a.id) { a }
        sm.handleCommand(AlarmCommand.START, b.id) { b }
        sm.handleCommand(AlarmCommand.STOP, a.id) { null }

        // Duplicate STOP for alarm A arrives after B became active.
        val stale = sm.handleCommand(AlarmCommand.STOP, a.id) { error("No DB lookup on STOP") }
        assertEquals(AlarmRingingDecision.IgnoreWhileActive(b.id), stale)
        assertEquals(b, sm.activeAlarm)
    }

    @Test
    fun autoDismissStopsSingleAlarmAndAdvancesQueuedAlarm() {
        val sm = AlarmRingingStateMachine()
        val a = alarm(1, oneShot = true)
        val b = alarm(2, oneShot = true)

        sm.handleCommand(AlarmCommand.START, a.id) { a }
        sm.handleCommand(AlarmCommand.START, b.id) { b }

        val firstOutcome = sm.handleAutoDismiss(a.id)
        assertNotNull(firstOutcome)
        assertEquals(a, firstOutcome!!.first)
        assertEquals(AlarmRingingDecision.AdvanceToNext(a.id, b), firstOutcome.second)
        assertEquals(b, sm.activeAlarm)

        // Late auto-dismiss callback for A is ignored.
        assertNull(sm.handleAutoDismiss(a.id))

        val secondOutcome = sm.handleAutoDismiss(b.id)
        assertNotNull(secondOutcome)
        assertEquals(b, secondOutcome!!.first)
        assertEquals(AlarmRingingDecision.StopAll(b.id), secondOutcome.second)
        assertNull(sm.activeAlarm)
    }

    @Test
    fun silenceAndResumePreserveActiveAlarmWithoutDbLookup() {
        val sm = AlarmRingingStateMachine()
        val a = alarm(7)

        sm.handleCommand(AlarmCommand.START, a.id) { a }

        val silence = sm.handleCommand(AlarmCommand.SILENCE, a.id) { error("No DB lookup") }
        assertEquals(AlarmRingingDecision.SilenceActive(a), silence)
        assertTrue(sm.isSilenced)
        assertEquals(a, sm.activeAlarm)

        val resume = sm.handleCommand(AlarmCommand.RESUME, a.id) { error("No DB lookup") }
        assertEquals(AlarmRingingDecision.KeepOrResumeActive(a, restartEffects = true), resume)
        assertFalse(sm.isSilenced)

        // STOP while silenced still stops immediately.
        sm.handleCommand(AlarmCommand.SILENCE, a.id) { error("No DB lookup") }
        val stop = sm.handleCommand(AlarmCommand.STOP, a.id) { error("No DB lookup") }
        assertEquals(AlarmRingingDecision.StopAll(a.id), stop)
        assertFalse(sm.isSilenced)
        assertNull(sm.activeAlarm)
    }

    @Test
    fun unknownCommandOrNullIntentCleansUpWhenIdleAndIgnoresWhenActive() {
        val sm = AlarmRingingStateMachine()
        assertEquals(
            AlarmRingingDecision.CleanupAndStop,
            sm.handleCommand(AlarmCommand.UNKNOWN, AlarmRingingStateMachine.INVALID_ALARM_ID) { null },
        )

        val a = alarm(3)
        sm.handleCommand(AlarmCommand.START, a.id) { a }
        assertEquals(
            AlarmRingingDecision.IgnoreWhileActive(a.id),
            sm.handleCommand(AlarmCommand.UNKNOWN, AlarmRingingStateMachine.INVALID_ALARM_ID) { null },
        )
    }
}
