package org.fossify.clock.helpers

import kotlinx.serialization.json.Json
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.AlarmTimerBackup
import org.fossify.clock.models.Timer
import org.fossify.clock.models.TimerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.io.InputStream

class ReadBackupTest {
    private fun read(json: String) = readBackup(json.byteInputStream())

    private fun alarm(
        time: String = "420",
        days: String = "31",
        label: String = "\"Work\"",
        extra: String = "",
    ) = """{"id":1,"timeInMinutes":$time,"days":$days,"isEnabled":true,"vibrate":false,"soundTitle":"Default",
        "soundUri":"content://a","label":$label,"oneShot":false$extra}"""

    private fun timer(seconds: String = "300", state: String = IDLE, extra: String = "") =
        """{"id":7,"seconds":$seconds,"state":$state,"vibrate":false,"soundUri":"content://a","soundTitle":"Default",
        "label":"Tea","createdAt":1700000000000,"channelId":"c","oneShot":false$extra}"""

    private fun backup(alarms: String = "", timers: String = "") = """{"alarms":[$alarms],"timers":[$timers]}"""

    @Test
    fun `the released format is read completely`() {
        val backup = read(backup(alarm(), timer()))
        assertEquals(listOf(Alarm(1, 420, 31, true, false, "Default", "content://a", "Work")), backup.alarms)
        assertEquals(
            listOf(Timer(null, 300, TimerState.Idle, false, "content://a", "Default", "Tea", 1_700_000_000_000)),
            backup.timers,
        )
    }

    @Test
    fun `an export of this version is read completely`() {
        val alarms = listOf(Alarm(3, 0, 127, false, true, "", "silent", "Ünïcode ⏰", true))
        val timers = listOf(Timer(null, 359_999, TimerState.Paused(359_999_000, 5), true, "", "", "", 1))
        val exported = Json { encodeDefaults = true }.encodeToString(AlarmTimerBackup(alarms, timers))
        assertEquals(AlarmTimerBackup(alarms, timers), read(exported))
    }

    @Test
    fun `unknown keys are ignored`() {
        val alarm = alarm(extra = ""","volume":3""")
        val timer = timer(extra = ""","x":{}""")
        val json = """{"version":9,"alarms":[$alarm],"timers":[$timer],"clocks":[]}"""
        assertEquals(1, read(json).alarms.size)
        assertEquals(1, read(json).timers.size)
    }

    @Test
    fun `bad entries do not cost the good ones`() {
        val badAlarms = listOf(
            alarm(time = "1440"), alarm(time = "-1"), alarm(time = "99999999999"), alarm(time = "\"x\""),
            alarm(days = "128"), alarm(days = "-3"), alarm(label = "null"), "null", "5", "[]", "{}",
            alarm(label = "\"${"a".repeat(3_000_000)}\""),
        )
        val badTimers = listOf(
            timer(seconds = "0"), timer(seconds = "-5"), timer(seconds = "360000"),
            timer(state = "{\"type\":\"unknown\"}"), "null",
        )
        val backup = read(
            backup((badAlarms + alarm(time = "1439")).joinToString(), (badTimers + timer(seconds = "1")).joinToString())
        )
        assertEquals(listOf(1439), backup.alarms.map { it.timeInMinutes })
        assertEquals(listOf(1), backup.timers.map { it.seconds })
    }

    @Test
    fun `missing or wrong lists are empty`() {
        assertEquals(1, read("""{"alarms":[${alarm()}]}""").alarms.size)
        assertEquals(1, read("""{"alarms":{},"timers":[${timer()}]}""").timers.size)
        assertTrue(read("{}").run { alarms.isEmpty() && timers.isEmpty() })
    }

    @Test
    fun `other files are refused`() {
        listOf("", "[]", "null", "hello", """{"alarms":[""", "\u0000\u0001").forEach {
            assertThrows(it, Exception::class.java) { read(it) }
        }
    }

    @Test
    fun `files that are too large or nested too deeply are refused`() {
        val endless = object : InputStream() {
            override fun read() = ' '.code
        }
        assertThrows(IOException::class.java) { readBackup(endless) }
        val nested = """{"alarms":[${"[".repeat(2_000_000)}"""
        assertThrows(IOException::class.java) { read(nested) }
        assertEquals(10_000, read(backup(List(10_000) { alarm() }.joinToString())).alarms.size)
    }

    @Test
    fun `one-time alarms get a day that has their time`() {
        val times = listOf(0, 1439)
        val backup = read(backup(times.joinToString { alarm(time = "$it", days = "-1") }))
        backup.alarms.forEach {
            assertEquals(if (it.timeInMinutes > getCurrentDayMinutes()) TODAY_BIT else TOMORROW_BIT, it.days)
        }
    }

    @Test
    fun `timers never start by themselves`() {
        fun state(name: String, duration: Long, tick: Long): TimerState {
            val json = """{"type":"$STATE.$name","duration":$duration,"tick":$tick}"""
            return read(backup(timers = timer(state = json))).timers.single().state
        }
        assertEquals(TimerState.Paused(300_000, 120_000), state("Running", 300_000, 120_000))
        assertEquals(TimerState.Paused(300_000, 120_000), state("Paused", 300_000, 120_000))
        assertEquals(TimerState.Idle, state("Running", 300_000, 0))
        assertEquals(TimerState.Idle, state("Running", 300_000, 300_001))
        assertEquals(TimerState.Idle, state("Paused", Long.MAX_VALUE, Long.MAX_VALUE))
        assertEquals(TimerState.Idle, state("Paused", -1, -5))
        assertEquals(TimerState.Idle, state("Finished", 1, 1))
    }

    private companion object {
        const val STATE = "org.fossify.clock.models.TimerState"
        const val IDLE = """{"type":"$STATE.Idle"}"""
    }
}
