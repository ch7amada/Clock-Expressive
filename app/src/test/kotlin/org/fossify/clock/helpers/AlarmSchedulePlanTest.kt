package org.fossify.clock.helpers

import org.fossify.clock.models.Alarm
import org.fossify.commons.helpers.EVERY_DAY_BIT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

class AlarmSchedulePlanTest {

    private fun sampleAlarm(
        id: Int,
        timeInMinutes: Int = 420,
        days: Int = EVERY_DAY_BIT,
        isEnabled: Boolean = true,
        snoozedUntil: Long = 0L,
    ) = Alarm(
        id = id,
        timeInMinutes = timeInMinutes,
        days = days,
        isEnabled = isEnabled,
        vibrate = false,
        soundTitle = "Default",
        soundUri = "silent",
        label = "Alarm $id",
        oneShot = false,
        snoozedUntil = snoozedUntil,
    )

    private val zone = ZoneId.of("Europe/Berlin")

    /** On Monday 1 June 2026. */
    private fun at(time: String) =
        LocalDate.of(2026, 6, 1).atTime(LocalTime.parse(time)).atZone(zone).toInstant().toEpochMilli()

    private fun candidate(alarm: Alarm, wasEnabledInDb: Boolean = true) =
        DBHelper.RescheduleCandidate(alarm = alarm, wasEnabledInDb = wasEnabledInDb)

    @Test
    fun `planAlarmReschedule picks earliest alarm across 50 enabled alarms`() {
        val candidates = (1..50).map { id ->
            val alarm = sampleAlarm(id = id, timeInMinutes = (id * 23) % 1440, days = EVERY_DAY_BIT, isEnabled = true)
            DBHelper.RescheduleCandidate(
                alarm = alarm,
                wasEnabledInDb = true,
            )
        }

        val plan = planAlarmReschedule(candidates = candidates, nowMillis = at("08:00"), zone = zone)

        assertTrue(plan.hasEnabledAlarms)
        assertTrue(plan.changed.isEmpty())
        assertEquals(50, plan.toSchedule.size)
        assertEquals(21, plan.earliestUpcoming?.alarm?.id) // 21 * 23 = 483 minutes
        assertEquals(at("08:03"), plan.earliestUpcoming?.triggerTimeMillis)
    }

    @Test
    fun `planAlarmReschedule switches off and reports what was missed`() {
        val candidates = listOf(
            // Its day is over.
            candidate(sampleAlarm(id = 1, days = TODAY_BIT, isEnabled = false), wasEnabledInDb = true),
            // A snooze left behind by an alarm that is off.
            candidate(
                sampleAlarm(id = 2, days = TODAY_BIT, isEnabled = false, snoozedUntil = 1),
                wasEnabledInDb = false,
            ),
            // Its time is over.
            candidate(sampleAlarm(id = 3, timeInMinutes = 480, days = TODAY_BIT)),
            candidate(sampleAlarm(id = 4, timeInMinutes = 420, days = TODAY_BIT, snoozedUntil = at("07:10"))),
            // The snooze is over, but not the alarm.
            candidate(sampleAlarm(id = 5, timeInMinutes = 420, snoozedUntil = at("07:10"))),
            // Still to come.
            candidate(sampleAlarm(id = 6, timeInMinutes = 420, days = TODAY_BIT, snoozedUntil = at("09:10"))),
            candidate(sampleAlarm(id = 7, timeInMinutes = 480, days = TOMORROW_BIT)),
        )

        val plan = planAlarmReschedule(candidates, nowMillis = at("09:00"), zone = zone)

        assertEquals(
            mapOf(1 to false, 2 to false, 3 to false, 4 to false, 5 to true),
            plan.changed.associate { it.id to it.isEnabled },
        )
        assertTrue(plan.changed.all { it.snoozedUntil == 0L })
        assertEquals("newest first", listOf(3, 4, 5, 1), plan.missed.map { it.alarm.id })
        assertEquals(
            mapOf(5 to at("07:00") + DAY, 6 to at("09:10"), 7 to at("08:00") + DAY),
            plan.toSchedule.associate { it.alarm.id to it.triggerTimeMillis },
        )
        assertEquals(6, plan.earliestUpcoming?.alarm?.id)
    }

    @Test
    fun `an alarm that is only just due rings instead of being missed`() {
        val due = listOf(
            candidate(sampleAlarm(id = 1, timeInMinutes = 540, days = TODAY_BIT)),
            candidate(sampleAlarm(id = 2, timeInMinutes = 420, snoozedUntil = at("09:00"))),
        )
        val plan = planAlarmReschedule(due, nowMillis = at("09:00") + 30_000, zone = zone)

        assertTrue(plan.missed.isEmpty())
        assertTrue(plan.changed.isEmpty())
        assertEquals(listOf(at("09:00"), at("09:00")), plan.toSchedule.map { it.triggerTimeMillis })
        assertNull(plan.earliestUpcoming)
    }

    @Test
    fun `an alarm that rings or was jumped over by the clock is not touched`() {
        val candidates = listOf(
            candidate(sampleAlarm(id = 1, timeInMinutes = 420, days = TODAY_BIT)),
            candidate(sampleAlarm(id = 2, days = TODAY_BIT, isEnabled = false), wasEnabledInDb = true),
        )
        val plans = listOf(
            planAlarmReschedule(candidates, at("09:00"), zone, clockChanged = true),
            planAlarmReschedule(candidates, at("09:00"), zone, isHandled = { true }),
        )
        plans.forEach {
            assertTrue(it.missed.isEmpty())
            assertTrue(it.changed.isEmpty())
            assertTrue(it.toSchedule.isEmpty())
        }
    }

    @Test
    fun `selectEarliestScheduledAlarm breaks ties deterministically by id`() {
        val trigger = 1_900_000_000_000L
        val scheduled = listOf(
            ScheduledAlarm(sampleAlarm(id = 9), trigger),
            ScheduledAlarm(sampleAlarm(id = 3), trigger),
            ScheduledAlarm(sampleAlarm(id = 5), trigger + 1_000L),
        )

        val earliest = selectEarliestScheduledAlarm(scheduled)
        assertEquals(3, earliest?.alarm?.id)
    }

    @Test
    fun `selectUpcomingAlarm honors skips and snoozes`() {
        val seven = sampleAlarm(id = 1, timeInMinutes = 420)
        val half = sampleAlarm(id = 2, timeInMinutes = 450)
        val off = sampleAlarm(id = 3, timeInMinutes = 415, isEnabled = false)
        val today = LocalDate.of(2026, 6, 1).toEpochDay()
        fun upcoming(vararg alarms: Alarm) =
            selectUpcomingAlarm(alarms.toList(), at("06:50"), zone)?.let { it.alarm.id to it.triggerTimeMillis }

        assertEquals(1 to at("07:00"), upcoming(seven, half, off))
        assertEquals(2 to at("07:30"), upcoming(seven.copy(skippedDay = today), half, off))
        assertEquals(2 to at("06:55"), upcoming(seven, half.copy(snoozedUntil = at("06:55")), off))
        assertEquals("over", 1 to at("07:00"), upcoming(seven, half.copy(snoozedUntil = at("06:50")), off))
    }

    @Test
    fun `importing leaves out alarms that exist, whatever day a one-time alarm was meant for`() {
        val existing = listOf(
            sampleAlarm(id = 1, timeInMinutes = 420, days = TODAY_BIT, isEnabled = true),
            sampleAlarm(id = 2, timeInMinutes = 540, days = EVERY_DAY_BIT, isEnabled = false),
        )

        val nonRecurringOtherDay = sampleAlarm(id = 0, timeInMinutes = 420, days = TOMORROW_BIT, isEnabled = false)
            .copy(label = "Alarm 1")
        assertTrue(mergeImportedAlarms(listOf(nonRecurringOtherDay), existing, at("06:00"), zone).isEmpty())

        val distinctAlarm = sampleAlarm(id = 0, timeInMinutes = 600, days = EVERY_DAY_BIT, isEnabled = true)
            .copy(label = "New")
        assertEquals(
            listOf(distinctAlarm),
            mergeImportedAlarms(listOf(distinctAlarm), existing, at("06:00"), zone),
        )
    }

    private companion object {
        const val DAY = 24 * 60 * 60_000L
    }
}
