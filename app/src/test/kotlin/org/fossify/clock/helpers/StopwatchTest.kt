package org.fossify.clock.helpers

import kotlinx.serialization.json.Json
import org.fossify.clock.helpers.Stopwatch.State
import org.fossify.clock.models.Lap
import org.fossify.clock.models.StopwatchData
import org.fossify.clock.models.TimerClock
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

class StopwatchTest {
    private val realClock = Stopwatch.now
    private var time = 5_000L
    private var wall = 1_800_000_000_000L
    private var boot = 3
    private var stored: StopwatchData? = null
    private var writes = 0

    private val storage = object : Stopwatch.Storage {
        override fun load() = stored
        override fun save(data: StopwatchData) {
            stored = data
            writes++
        }

        override fun clock() = TimerClock(time, wall, boot)
    }

    private fun pass(millis: Long) {
        time += millis
        wall += millis
    }

    private fun restartProcess() {
        stored = stored?.let { Json.decodeFromString(Json.encodeToString(it)) }
        Stopwatch.use(storage)
    }

    @Before
    fun setUp() {
        Stopwatch.now = { time }
        Stopwatch.use(storage)
    }

    @After
    fun tearDown() {
        Stopwatch.use(null)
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

    @Test
    fun `a running stopwatch and its laps survive the process`() {
        Stopwatch.toggle()
        pass(300)
        Stopwatch.lap()
        pass(200)

        restartProcess()
        pass(1_000)

        assertEquals(State.RUNNING, Stopwatch.state)
        assertEquals(1_500, Stopwatch.totalTime)
        assertEquals(1_200, Stopwatch.lapTime)
        assertEquals(listOf(Lap(1, 300, 300)), Stopwatch.laps)
        Stopwatch.lap()
        assertEquals(listOf(Lap(2, 1_200, 1_500), Lap(1, 300, 300)), Stopwatch.laps)
    }

    @Test
    fun `a paused stopwatch survives the process and a reboot`() {
        Stopwatch.toggle()
        pass(700)
        Stopwatch.toggle()

        pass(60_000)
        boot++
        time = 40
        restartProcess()

        assertEquals(State.PAUSED, Stopwatch.state)
        assertEquals(700, Stopwatch.totalTime)
        Stopwatch.toggle()
        pass(5)
        assertEquals(705, Stopwatch.totalTime)
    }

    @Test
    fun `a running stopwatch goes on during a reboot`() {
        pass(1_000_000)
        Stopwatch.toggle()
        pass(10_000)
        Stopwatch.lap()
        pass(90_000)
        boot++
        time = 20_000
        restartProcess()

        assertEquals(100_000, Stopwatch.totalTime)
        pass(500)
        assertEquals(100_500, Stopwatch.totalTime)
        assertEquals(90_500, Stopwatch.lapTime)

        // Nothing was written since, so another restart has to give the same time.
        restartProcess()
        assertEquals(100_500, Stopwatch.totalTime)
        Stopwatch.toggle()
        assertEquals(100_500, Stopwatch.totalTime)
    }

    @Test
    fun `another phone only trusts the wall clock`() {
        pass(1_000)
        Stopwatch.toggle()
        pass(60_000)
        // It has been running for longer, but happens to have been started as often.
        time = 9_000_000
        stored = stored?.withoutBoot()
        restartProcess()
        assertEquals(60_000, Stopwatch.totalTime)
        pass(500)
        Stopwatch.toggle()
        assertEquals(60_500, Stopwatch.totalTime)
    }

    @Test
    fun `a wall clock that went back during a reboot takes no time away`() {
        Stopwatch.toggle()
        pass(4_000)
        Stopwatch.toggle()
        Stopwatch.toggle()
        boot++
        time = 10
        wall -= 86_400_000
        restartProcess()
        assertEquals(4_000, Stopwatch.totalTime)
    }

    private fun reboot() {
        boot++
        time = 20_000
        restartProcess()
    }

    @Test
    fun `a changed wall clock does not count as time after a reboot`() {
        for (change in listOf(7_200_000, -7_200_000)) {
            Stopwatch.reset()
            Stopwatch.toggle()
            pass(10_000)
            Stopwatch.lap()
            wall += change
            restartProcess()
            Stopwatch.reanchor()
            assertEquals(10_000, Stopwatch.totalTime)

            pass(5_000)
            reboot()
            assertEquals(15_000, Stopwatch.totalTime)
            assertEquals(5_000, Stopwatch.lapTime)

            // The process ends between the two again.
            restartProcess()
            wall += change
            restartProcess()
            Stopwatch.reanchor()
            pass(1_000)
            reboot()
            assertEquals(16_000, Stopwatch.totalTime)
        }
    }

    @Test
    fun `a wall clock that is changed after a reboot does not count as time if nobody has looked before`() {
        Stopwatch.toggle()
        pass(10_000)
        reboot()
        Stopwatch.reanchor() // boot completed
        pass(5_000)
        restartProcess()
        wall += 7_200_000
        Stopwatch.reanchor() // clock changed
        assertEquals(15_000, Stopwatch.totalTime)
    }

    @Test
    fun `a small correction of the wall clock is not stored`() {
        Stopwatch.toggle()
        pass(10_000)
        wall += 900
        Stopwatch.reanchor()
        assertEquals(1, writes)
        wall += 200
        Stopwatch.reanchor()
        assertEquals(2, writes)
        assertEquals(10_000, Stopwatch.totalTime)
    }

    @Test
    fun `a stopwatch that does not run ignores the wall clock`() {
        wall += 7_200_000
        Stopwatch.reanchor()
        assertEquals(0, writes)
        Stopwatch.toggle()
        pass(700)
        Stopwatch.toggle()
        wall += 7_200_000
        Stopwatch.reanchor()
        assertEquals(2, writes)
        reboot()
        assertEquals(700, Stopwatch.totalTime)
    }

    @Test
    fun `a reset survives the process`() {
        Stopwatch.toggle()
        pass(700)
        Stopwatch.reset()
        restartProcess()
        assertEquals(State.STOPPED, Stopwatch.state)
        assertEquals(0, Stopwatch.totalTime)
    }

    @Test
    fun `it is stored with actions only`() {
        Stopwatch.toggle()
        repeat(100) {
            pass(100)
            Stopwatch.totalTime
            Stopwatch.lapTime
        }
        assertEquals(1, writes)
        Stopwatch.lap()
        Stopwatch.toggle()
        Stopwatch.reset()
        assertEquals(4, writes)
    }
}
