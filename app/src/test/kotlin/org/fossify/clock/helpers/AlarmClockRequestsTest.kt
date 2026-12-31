package org.fossify.clock.helpers

import android.provider.AlarmClock
import org.fossify.clock.models.Alarm
import org.fossify.commons.helpers.MONDAY_BIT
import org.fossify.commons.helpers.SUNDAY_BIT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class AlarmClockRequestsTest {
    private fun extras(vararg values: Pair<String, Any?>) = RequestExtras(mapOf(*values)::get)

    private fun alarm(
        id: Int,
        time: Int = 420,
        days: Int = 0,
        enabled: Boolean = true,
        label: String = "",
        sound: String = "default",
        snoozedUntil: Long = 0,
    ) = Alarm(id, time, days, enabled, false, "", sound, label, snoozedUntil = snoozedUntil)

    // Reading extras

    @Test
    fun `documented extras are read`() {
        val extras = extras(
            AlarmClock.EXTRA_HOUR to 18,
            AlarmClock.EXTRA_MINUTES to 5,
            AlarmClock.EXTRA_DAYS to arrayListOf(Calendar.MONDAY, Calendar.SUNDAY, Calendar.MONDAY),
            AlarmClock.EXTRA_MESSAGE to " Gym ",
            AlarmClock.EXTRA_VIBRATE to false,
            AlarmClock.EXTRA_SKIP_UI to true,
            AlarmClock.EXTRA_LENGTH to 86_400,
            AlarmClock.EXTRA_ALARM_SNOOZE_DURATION to 10,
        )
        assertEquals(18 * 60 + 5, extras.timeOfDay)
        assertEquals(MONDAY_BIT or SUNDAY_BIT, extras.days)
        assertEquals("Gym", extras.message)
        assertEquals(false, extras.vibrate)
        assertTrue(extras.skipUi)
        assertEquals(86_400, extras.timerSeconds)
        assertEquals(10, extras.snoozeMinutes)
        assertEquals(18 * 60, extras(AlarmClock.EXTRA_HOUR to 18).timeOfDay)
        assertEquals(MONDAY_BIT, extras(AlarmClock.EXTRA_DAYS to intArrayOf(Calendar.MONDAY)).days)
    }

    @Test
    fun `missing extras are not invented`() = assertNothingGiven(extras())

    @Test
    fun `extras that cannot be read count as missing`() =
        assertNothingGiven(RequestExtras { throw IllegalStateException("BadParcelableException") })

    @Test
    fun `extras of another type count as missing`() = assertNothingGiven(RequestExtras { Any() })

    private fun assertNothingGiven(extras: RequestExtras) {
        assertNull(extras.timeOfDay)
        assertEquals(0, extras.days)
        assertNull(extras.message)
        assertNull(extras.ringtone)
        assertNull(extras.vibrate)
        assertFalse(extras.skipUi)
        assertNull(extras.searchMode)
        assertNull(extras.timerSeconds)
        assertNull(extras.snoozeMinutes)
    }

    @Test
    fun `a time that does not exist is not replaced by another one`() {
        listOf(-1, 24, 99, Int.MAX_VALUE).forEach { assertNull(extras(AlarmClock.EXTRA_HOUR to it).timeOfDay) }
        listOf(-1, 60, "5").forEach {
            assertNull(extras(AlarmClock.EXTRA_HOUR to 7, AlarmClock.EXTRA_MINUTES to it).timeOfDay)
        }
        assertNull(extras(AlarmClock.EXTRA_MINUTES to 5).timeOfDay)
        listOf(Int.MIN_VALUE, -1, 0, 360_000).forEach { assertNull(extras(AlarmClock.EXTRA_LENGTH to it).timerSeconds) }
        listOf(-5, 0, 1441).forEach {
            assertNull(extras(AlarmClock.EXTRA_ALARM_SNOOZE_DURATION to it).snoozeMinutes)
        }
    }

    @Test
    fun `days that do not exist are left out`() {
        val days = arrayListOf<Any?>(0, 8, -1, null, "2", Calendar.SUNDAY)
        assertEquals(SUNDAY_BIT, extras(AlarmClock.EXTRA_DAYS to days).days)
    }

    @Test
    fun `texts are limited`() {
        val long = "a".repeat(2_000_000)
        assertEquals(MAX_TEXT_LENGTH, extras(AlarmClock.EXTRA_MESSAGE to long).message?.length)
        assertNull(extras(AlarmClock.EXTRA_RINGTONE to long).ringtone)
        assertNull(extras(AlarmClock.EXTRA_RINGTONE to " ").ringtone)
    }

    // Reusing an alarm

    private val seven = AlarmClock.EXTRA_HOUR to 7

    private fun same(
        alarms: List<Alarm>,
        extras: RequestExtras,
        sound: String? = null,
        ringing: List<Alarm> = emptyList(),
    ) = findSameAlarm(alarms, extras, sound, ringing)?.id

    @Test
    fun `the same alarm is found whether it is on or off`() {
        assertEquals(1, same(listOf(alarm(1, enabled = false)), extras(seven)))
        assertEquals(2, same(listOf(alarm(1, enabled = false), alarm(2, days = TODAY_BIT)), extras(seven)))
        val monday = AlarmClock.EXTRA_DAYS to arrayListOf(Calendar.MONDAY)
        assertEquals(3, same(listOf(alarm(1), alarm(3, days = MONDAY_BIT)), extras(seven, monday)))
    }

    @Test
    fun `an alarm that differs in what was asked for is not the same`() {
        assertNull(same(listOf(alarm(1, time = 421), alarm(2, days = 1), alarm(3, time = 1140)), extras(seven)))
        assertNull(same(listOf(alarm(1, label = "Gym")), extras(seven, AlarmClock.EXTRA_MESSAGE to "Work")))
        assertNull(same(listOf(alarm(1)), extras(seven, AlarmClock.EXTRA_VIBRATE to true)))
        assertNull(same(listOf(alarm(1)), extras(seven), sound = "other"))
        assertEquals(1, same(listOf(alarm(1, label = "Gym")), extras(seven)))
    }

    @Test
    fun `a one-time alarm that is about to turn itself off is not reused`() {
        val ringing = alarm(1)
        assertNull(same(listOf(ringing), extras(seven), ringing = listOf(ringing)))
        val snoozed = alarm(1, snoozedUntil = System.currentTimeMillis() + 60_000)
        assertNull(same(listOf(snoozed), extras(seven)))
    }

    // Dismissing

    private val alarms = listOf(
        alarm(1, time = 7 * 60, label = "Work"),
        alarm(2, time = 19 * 60, label = "Gym with Ann"),
        alarm(3, time = 7 * 60 + 30),
        alarm(4, time = 0),
        alarm(5, time = 12 * 60),
    )

    private fun dismissed(
        vararg values: Pair<String, Any?>,
        active: List<Alarm> = alarms,
        ringing: Alarm? = null,
        next: Set<Int> = emptySet(),
    ) = findAlarmsToDismiss(active, extras(*values), ringing, next).let { it.alarms.map(Alarm::id) to it.certain }

    private fun mode(mode: Any) = AlarmClock.EXTRA_ALARM_SEARCH_MODE to mode
    private val byTime = mode(AlarmClock.ALARM_SEARCH_MODE_TIME)
    private val byLabel = mode(AlarmClock.ALARM_SEARCH_MODE_LABEL)
    private val everything = listOf(1, 2, 3, 4, 5) to false

    @Test
    fun `without a search only a single alarm is dismissed at once`() {
        assertEquals(everything, dismissed())
        assertEquals(listOf(2) to true, dismissed(active = listOf(alarms[1])))
        assertEquals(emptyList<Int>() to false, dismissed(active = emptyList()))
        assertEquals(listOf(3) to true, dismissed(ringing = alarms[2]))
    }

    @Test
    fun `the next alarm is the ringing one or the one that rings next`() {
        val next = mode(AlarmClock.ALARM_SEARCH_MODE_NEXT)
        assertEquals(listOf(3) to true, dismissed(next, ringing = alarms[2], next = setOf(1)))
        assertEquals(listOf(1) to true, dismissed(next, next = setOf(1)))
        assertEquals(listOf(1, 2) to false, dismissed(next, next = setOf(1, 2)))
        assertEquals(everything, dismissed(next))
        assertEquals(listOf(1) to false, dismissed(next, active = listOf(alarms[0])))
    }

    @Test
    fun `all means all`() {
        val all = mode(AlarmClock.ALARM_SEARCH_MODE_ALL)
        assertEquals(listOf(1, 2, 3, 4, 5) to true, dismissed(all))
        assertEquals(emptyList<Int>() to true, dismissed(all, active = emptyList()))
    }

    @Test
    fun `an hour can mean both halves of the day`() {
        fun at(vararg values: Pair<String, Any?>) = dismissed(byTime, *values)
        assertEquals(listOf(1, 2, 3) to false, at(seven))
        assertEquals(listOf(1, 2) to false, at(seven, AlarmClock.EXTRA_MINUTES to 0))
        assertEquals(listOf(1) to true, at(seven, AlarmClock.EXTRA_MINUTES to 0, AlarmClock.EXTRA_IS_PM to false))
        assertEquals(listOf(2) to true, at(seven, AlarmClock.EXTRA_IS_PM to true))
        assertEquals(listOf(3) to true, at(AlarmClock.EXTRA_MINUTES to 30))
        assertEquals(listOf(2, 5) to false, at(AlarmClock.EXTRA_IS_PM to true))
        assertEquals(listOf(2) to true, at(AlarmClock.EXTRA_HOUR to 19))
        assertEquals(listOf(2) to true, at(AlarmClock.EXTRA_HOUR to 19, AlarmClock.EXTRA_IS_PM to true))
        assertEquals(listOf(4) to true, at(AlarmClock.EXTRA_HOUR to 0))
        assertEquals(listOf(4, 5) to false, at(AlarmClock.EXTRA_HOUR to 12))
        assertEquals(listOf(4) to true, at(AlarmClock.EXTRA_HOUR to 12, AlarmClock.EXTRA_IS_PM to false))
        assertEquals(listOf(5) to true, at(AlarmClock.EXTRA_HOUR to 12, AlarmClock.EXTRA_IS_PM to true))
        assertEquals(emptyList<Int>() to false, at(AlarmClock.EXTRA_HOUR to 3))
    }

    @Test
    fun `a label contains the words`() {
        assertEquals(listOf(2) to true, dismissed(byLabel, AlarmClock.EXTRA_MESSAGE to "gym"))
        assertEquals(emptyList<Int>() to false, dismissed(byLabel, AlarmClock.EXTRA_MESSAGE to "run"))
    }

    @Test
    fun `a search that says nothing leaves the choice to the user`() {
        val single = listOf(alarms[0])
        listOf(byTime, byLabel, mode("other")).forEach {
            assertEquals(everything, dismissed(it))
            assertEquals(listOf(1) to false, dismissed(it, active = single))
        }
        assertEquals(listOf(1) to false, dismissed(byTime, AlarmClock.EXTRA_HOUR to 99, active = single))
    }
}
