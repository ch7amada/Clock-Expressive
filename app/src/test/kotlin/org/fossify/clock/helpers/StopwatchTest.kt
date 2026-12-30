package org.fossify.clock.helpers

import org.fossify.clock.helpers.Stopwatch.State
import org.fossify.clock.models.Lap
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class StopwatchTest {
    private val realClock = Stopwatch.now
    private var time = 5_000L

    @Before
    fun setUp() {
        Stopwatch.now = { time }
        Stopwatch.reset()
    }

    @After
    fun tearDown() {
        Stopwatch.reset()
        Stopwatch.now = realClock
    }

    @Test
    fun `time runs only while the stopwatch does`() {
        assertEquals(State.STOPPED, Stopwatch.state)
        time += 100
        assertEquals(0, Stopwatch.totalTime)

        Stopwatch.toggle()
        time += 1_234
        assertEquals(State.RUNNING, Stopwatch.state)
        assertEquals(1_234, Stopwatch.totalTime)
        assertEquals(1_234, Stopwatch.lapTime)

        Stopwatch.toggle()
        time += 60_000
        assertEquals(State.PAUSED, Stopwatch.state)
        assertEquals(1_234, Stopwatch.totalTime)

        Stopwatch.toggle()
        time += 6
        assertEquals(1_240, Stopwatch.totalTime)
    }

    @Test
    fun `laps add up to the total across pauses`() {
        Stopwatch.toggle()
        time += 300
        Stopwatch.lap()
        time += 200
        Stopwatch.toggle()
        time += 9_999
        Stopwatch.toggle()
        time += 50
        assertEquals(250, Stopwatch.lapTime)
        Stopwatch.lap()

        assertEquals(listOf(Lap(2, 250, 550), Lap(1, 300, 300)), Stopwatch.laps)
        assertEquals(0, Stopwatch.lapTime)
        assertEquals(550, Stopwatch.totalTime)
    }

    @Test
    fun `laps are only recorded while running`() {
        Stopwatch.lap()
        Stopwatch.toggle()
        Stopwatch.toggle()
        Stopwatch.lap()
        assertEquals(emptyList<Lap>(), Stopwatch.laps)
    }

    @Test
    fun `a reset starts over and informs listeners`() {
        val states = mutableListOf<State>()
        val listener = Stopwatch.StateListener(states::add)
        Stopwatch.addStateListener(listener)
        Stopwatch.toggle()
        time += 700
        Stopwatch.lap()
        Stopwatch.reset()
        assertEquals(0, Stopwatch.totalTime)
        assertEquals(0, Stopwatch.lapTime)
        assertEquals(emptyList<Lap>(), Stopwatch.laps)

        Stopwatch.toggle()
        time += 10
        Stopwatch.lap()
        assertEquals(listOf(Lap(1, 10, 10)), Stopwatch.laps)

        Stopwatch.removeStateListener(listener)
        Stopwatch.toggle()
        assertEquals(listOf(State.STOPPED, State.RUNNING, State.STOPPED, State.RUNNING), states)
    }
}
