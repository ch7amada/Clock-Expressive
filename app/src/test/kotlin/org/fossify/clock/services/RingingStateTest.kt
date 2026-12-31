package org.fossify.clock.services

import org.fossify.clock.models.Alarm
import org.fossify.clock.models.Timer
import org.fossify.clock.models.TimerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

class RingingStateTest {
    private val first = alarm(1)
    private val second = alarm(2)
    private val third = alarm(3)

    @Test
    fun `starts silent and empty`() {
        assertNull(RingingState().active)
        assertNull(RingingState().audible)
    }

    @Test
    fun `stop ends the alarm`() {
        val state = RingingState().start(first).stop(first.id)

        assertEquals(RingingState(), state)
    }

    @Test
    fun `stop that arrives before start or after a restart changes nothing`() {
        assertEquals(RingingState(), RingingState().stop(first.id))
        assertEquals(first, RingingState().stop(first.id).start(first).audible)
    }

    @Test
    fun `stop for another alarm keeps ringing`() {
        val state = RingingState().start(first)

        assertEquals(state, state.stop(second.id))
        assertEquals(state, state.stop(-1))
    }

    @Test
    fun `alarms due together ring one after the other`() {
        val state = RingingState().start(first).start(second).start(third)
        assertEquals(first, state.audible)

        val afterFirst = state.stop(first.id)
        assertEquals(second, afterFirst.audible)
        assertEquals(third, afterFirst.stop(second.id).audible)
        assertNull(afterFirst.stop(second.id).stop(third.id).active)
    }

    @Test
    fun `stop removes a waiting alarm without touching the ringing one`() {
        val state = RingingState().start(first).start(second).stop(second.id)

        assertEquals(RingingState().start(first), state)
    }

    @Test
    fun `repeated start neither duplicates nor reorders but takes over changes`() {
        val renamed = first.copy(label = "Renamed")
        val state = RingingState().start(first).start(second).start(renamed).start(second)

        assertEquals(listOf(renamed, second), state.alarms)
    }

    @Test
    fun `silence keeps the alarm active until it is resumed`() {
        val silenced = RingingState().start(first).silence(first.id)
        assertEquals(first, silenced.active)
        assertNull(silenced.audible)

        assertEquals(first, silenced.resume(first.id).audible)
        assertEquals(first, silenced.start(first).audible)
        assertNull(silenced.resume(second.id).audible)
    }

    @Test
    fun `silence never carries over to another alarm`() {
        val state = RingingState().start(first).start(second)

        assertEquals(second, state.silence(first.id).stop(first.id).audible)
        assertEquals(second, state.silence(second.id).stop(first.id).audible)
        assertNull(state.silence(first.id).start(third).audible)
    }

    @Test
    fun `an alarm silenced earlier is heard when it rings again`() {
        val state = RingingState().start(first).silence(first.id).stop(first.id).start(first)

        assertEquals(first, state.audible)
    }

    @Test
    fun `silence and resume without an active alarm do nothing`() {
        assertEquals(RingingState(), RingingState().silence(first.id))
        assertEquals(RingingState(), RingingState().resume(first.id))
    }

    @Test
    fun `silence for another alarm leaves the silenced one alone`() {
        val state = RingingState().start(first).start(second).silence(first.id)

        assertEquals(state, state.silence(second.id))
        assertEquals(state, state.silence(-1))
        assertEquals(state, state.silence(first.id))
    }

    @Test
    fun `silence replayed after a restart is ignored`() {
        val restarted = RingingState().start(first).silence(first.id, replayed = true)
        assertEquals(first, restarted.audible)

        assertNull(restarted.silence(first.id).audible)
    }

    @Test
    fun `the ringing limit only applies while there is sound`() {
        val ringing = RingingState().start(first)
        val limit = 10.seconds

        assertEquals(limit, ringing.timeout(limit))
        assertEquals(RingingState.MAX_SILENCE, ringing.silence(first.id).timeout(limit))
        assertEquals(limit, ringing.silence(first.id).resume(first.id).timeout(limit))
    }

    @Test
    fun `a call neither uses up a short limit nor extends silence`() {
        val ringing = RingingState().start(first)

        assertEquals(RingingState.MIN_LIMIT_IN_CALL, ringing.timeout(10.seconds, inCall = true))
        assertEquals(2.hours, ringing.timeout(2.hours, inCall = true))
        assertEquals(RingingState.MAX_SILENCE, ringing.silence(first.id).timeout(10.seconds, inCall = true))
    }

    @Test
    fun `timers finished together ring one after the other`() {
        val state = RingingState().start(timer(1)).start(timer(2)).start(timer(3))
        assertEquals(timer(1), state.audible)
        assertEquals(listOf(timer(2), timer(3)), state.waitingTimers)

        val afterFirst = state.stopTimer(1)
        assertEquals(timer(2), afterFirst.audible)
        assertEquals(listOf(timer(3)), afterFirst.waitingTimers)
        assertEquals(RingingState(), afterFirst.stopTimer(3).stopTimer(2))
    }

    @Test
    fun `an alarm goes before timers and none of them is lost`() {
        val state = RingingState().start(timer(1)).start(timer(2)).start(first).start(timer(3)).start(second)
        assertEquals(first, state.audible)
        assertEquals(listOf(timer(1), timer(2), timer(3)), state.waitingTimers)

        val afterAlarms = state.stop(first.id).stop(second.id)
        assertEquals(timer(1), afterAlarms.audible)
        assertEquals(listOf(timer(2), timer(3)), afterAlarms.waitingTimers)
    }

    @Test
    fun `an alarm and a timer with the same id are told apart`() {
        val state = RingingState().start(first).start(timer(first.id))

        assertNotEquals(first.key, timer(first.id).key)
        assertEquals(timer(first.id), state.stop(first.id).audible)
        assertEquals(first, state.stopTimer(first.id).audible)
        assertEquals(timer(first.id), state.silence(first.id).stop(first.id).audible)
        assertNull(state.silence(first.id).audible)
    }

    @Test
    fun `a timer cannot be silenced`() {
        val state = RingingState().start(timer(1))

        assertEquals(state, state.silence(1))
        assertEquals(10.seconds, state.timeout(10.seconds))
    }

    private fun timer(id: Int) = Timer(id, 60, TimerState.Finished, true, "", "", "Timer $id", 0)

    private fun alarm(id: Int) = Alarm(
        id = id,
        timeInMinutes = 420,
        days = 0,
        isEnabled = true,
        vibrate = true,
        soundTitle = "",
        soundUri = "",
        label = "Alarm $id",
        oneShot = true,
    )
}
