package org.fossify.clock.models

import com.google.gson.JsonParser
import kotlinx.serialization.json.Json
import org.fossify.clock.helpers.Converters
import org.fossify.clock.models.TimerState.Finished
import org.fossify.clock.models.TimerState.Idle
import org.fossify.clock.models.TimerState.Paused
import org.fossify.clock.models.TimerState.Running
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class TimerStateTest {
    private val start = TimerClock(elapsed = 50_000, wall = 1_000_000, bootCount = 7)
    private val started = Idle.started(10_000, start) as Running

    private fun after(millis: Long) = start.copy(elapsed = start.elapsed + millis, wall = start.wall + millis)

    @Test
    fun `remaining time follows the monotonic clock`() {
        assertEquals(10_000, started.remaining(start))
        assertEquals(6_544, started.remaining(after(3_456)))
        assertEquals(6_544, started.remaining(after(3_456).elapsed))
        assertEquals(1, started.remaining(after(9_999)))
        assertEquals(0, started.remaining(after(10_000)))
        assertEquals(0, started.remaining(after(99_000)))
    }

    @Test
    fun `wall clock changes do not affect a running timer`() {
        val clock = after(4_000)
        assertEquals(6_000, started.remaining(clock.copy(wall = 0)))
        assertEquals(6_000, started.remaining(clock.copy(wall = clock.wall + 86_400_000)))
    }

    @Test
    fun `a reboot continues with the wall clock`() {
        val rebooted = TimerClock(elapsed = 900, wall = start.wall + 4_000, bootCount = 8)
        assertEquals(6_000, started.remaining(rebooted))

        val anchored = started.anchored(rebooted)
        assertEquals(Running(10_000, 6_000, 6_900, start.wall + 10_000, 8), anchored)
        assertSame(anchored, anchored.anchored(rebooted))

        assertEquals(0, started.remaining(rebooted.copy(wall = start.wall + 60_000)))
        // A clock that was set back must not extend the timer.
        assertEquals(10_000, started.remaining(rebooted.copy(wall = 0)))
    }

    @Test
    fun `a timer restored on another phone only trusts the wall clock`() {
        val otherPhone = TimerClock(elapsed = 900_000_000, wall = start.wall + 4_000, bootCount = start.bootCount)
        val restored = started.withoutBoot()
        assertEquals(6_000, restored.remaining(otherPhone))
        assertEquals(Running(10_000, 6_000, 900_006_000, start.wall + 10_000, 7), restored.anchored(otherPhone))
        val old = Running(duration = 10_000, tick = 3_000)
        assertSame("rows of old versions have no end", old, old.withoutBoot())
    }

    @Test
    fun `a clock change before a reboot does not change the remaining time`() {
        listOf(-3_600_000L, 3_600_000L).forEach { change ->
            val changed = after(2_000).let { it.copy(wall = it.wall + change) }
            val corrected = started.anchored(changed)
            assertEquals(started.endsAtElapsed, corrected.endsAtElapsed)
            assertEquals(8_000, corrected.remaining(changed))

            val rebooted = TimerClock(elapsed = 900, wall = changed.wall + 3_000, bootCount = 8)
            assertEquals(5_000, corrected.anchored(rebooted).remaining(rebooted))
        }
    }

    @Test
    fun `clocks that drift apart cause no write`() {
        val clock = after(5_000)
        assertSame(started, started.anchored(clock.copy(wall = clock.wall + 999)))
        assertSame(started, started.anchored(clock.copy(wall = clock.wall - 999)))
    }

    @Test
    fun `remaining time is never negative`() {
        assertEquals(0, Running(10_000, -5).remaining(start))
        assertEquals(0, Running(10_000, -5).remaining(start.elapsed))
    }

    @Test
    fun `pausing and resuming keeps every millisecond and the full duration`() {
        val paused = started.paused(after(3_456))
        assertEquals(Paused(10_000, 6_544), paused)

        val later = after(500_000)
        val resumed = paused.started(6_544, later) as Running
        assertEquals(10_000, resumed.duration)
        assertEquals(6_544, resumed.remaining(later))
        assertEquals(0, resumed.remaining(later.elapsed + 6_544))
    }

    @Test
    fun `repeated actions do not change the state`() {
        val paused = started.paused(after(1_000))
        assertSame(paused, paused.paused(after(2_000)))
        assertSame(started, started.started(10_000, after(5_000)))
        assertSame(Idle, Idle.paused(start))
        assertSame(Finished, Finished.paused(start))
        // It is due and about to finish.
        assertSame(started, started.paused(after(10_000)))
    }

    @Test
    fun `a finished timer starts over`() {
        assertEquals(started, Finished.started(10_000, start))
    }

    @Test
    fun `rows of older versions resume with the time they had left`() {
        val row = """{"a":{"type":"Running","duration":300000,"tick":120500}}"""
        val old = Converters().jsonToTimerState(row) as Running
        assertEquals(120_500, old.remaining(start))
        assertEquals(120_500, old.remaining(start.elapsed))
        val anchored = old.anchored(start)
        assertEquals(300_000, anchored.duration)
        assertEquals(110_500, anchored.remaining(after(10_000)))

        assertEquals(
            Paused(5_000, 700),
            Converters().jsonToTimerState("""{"a":{"type":"Paused","duration":5000,"tick":700}}"""),
        )
        listOf("a", "state").forEach { name ->
            assertSame(Idle, Converters().jsonToTimerState("""{"$name":{"type":"Idle"}}"""))
            assertSame(Finished, Converters().jsonToTimerState("""{"$name":{"type":"Finished"}}"""))
        }
        listOf("garbage", "null", "{}", """{"b":{"type":"Paused"}}""", """{"a":null}""").forEach {
            assertSame(it, Idle, Converters().jsonToTimerState(it))
        }
    }

    @Test
    fun `states survive the database`() {
        val converters = Converters()
        listOf(started, Paused(10_000, 1), Idle, Finished).forEach {
            assertEquals(it, converters.jsonToTimerState(converters.timerStateToJson(it)))
        }
        // Released versions read this field name.
        assertEquals(setOf("a"), JsonParser.parseString(converters.timerStateToJson(Idle)).asJsonObject.keySet())
    }

    @Test
    fun `backups keep their format`() {
        val json = Json { encodeDefaults = true }
        val state = started.forBackup(after(2_500))
        val text = json.encodeToString(TimerState.serializer(), state)
        assertEquals("""{"type":"org.fossify.clock.models.TimerState.Running","duration":10000,"tick":7500}""", text)
        // Strict like the import, which rejects unknown fields.
        val imported = Json.decodeFromString(TimerState.serializer(), text) as Running
        assertEquals(7_500, imported.remaining(start))
    }

    @Test
    fun `old backups load`() {
        fun load(type: String, fields: String = "") = Json.decodeFromString(
            TimerState.serializer(),
            """{"type":"org.fossify.clock.models.TimerState.$type"$fields}""",
        )
        assertSame(Idle, load("Idle"))
        assertSame(Finished, load("Finished"))
        assertEquals(Paused(5_000, 700), load("Paused", ""","duration":5000,"tick":700"""))
        val running = load("Running", ""","duration":5000,"tick":700""") as Running
        assertEquals(700, running.anchored(start).remaining(start))
    }

    @Test
    fun `the text of a countdown changes when a second is over`() {
        assertEquals(1000, millisToNextSecond(10_000))
        assertEquals(999, millisToNextSecond(9_999))
        assertEquals(1, millisToNextSecond(9_001))
        assertEquals(1, millisToNextSecond(1))
        assertEquals(1000, millisToNextSecond(0))
    }
}
