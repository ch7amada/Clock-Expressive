package org.fossify.clock.helpers

import org.fossify.clock.models.Alarm
import org.fossify.commons.helpers.EVERY_DAY_BIT
import org.fossify.commons.helpers.MONDAY_BIT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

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

    @Test
    fun `planAlarmReschedule picks earliest alarm across 50 enabled alarms`() {
        val candidates = (1..50).map { id ->
            val alarm = sampleAlarm(id = id, timeInMinutes = (id * 23) % 1440, days = EVERY_DAY_BIT, isEnabled = true)
            DBHelper.RescheduleCandidate(
                alarm = alarm,
                wasEnabledInDb = true,
                hadPendingSnoozeInDb = false,
            )
        }

        val baseTime = 1_800_000_000_000L
        val plan = planAlarmReschedule(
            candidates = candidates,
            currentDayMinutes = 600,
            nextTriggerTimeMillis = { alarm ->
                // Make alarm #17 the earliest trigger even though it is not last in DB order.
                if (alarm.id == 17) baseTime + 60_000L else baseTime + (alarm.id + 10) * 60_000L
            },
        )

        assertTrue(plan.hasEnabledAlarms)
        assertTrue(plan.expiredToDisable.isEmpty())
        assertEquals(50, plan.toSchedule.size)
        assertEquals(17, plan.earliestUpcoming?.alarm?.id)
        assertEquals(baseTime + 60_000L, plan.earliestUpcoming?.triggerTimeMillis)
    }

    @Test
    fun `planAlarmReschedule only disables newly expired or stale-snoozed non-recurring alarms`() {
        val alreadyDisabled = DBHelper.RescheduleCandidate(
            alarm = sampleAlarm(id = 1, days = TODAY_BIT, isEnabled = false),
            wasEnabledInDb = false,
            hadPendingSnoozeInDb = false,
        )
        val newlyExpired = DBHelper.RescheduleCandidate(
            alarm = sampleAlarm(id = 2, days = TODAY_BIT, isEnabled = false),
            wasEnabledInDb = true,
            hadPendingSnoozeInDb = false,
        )
        val staleSnoozeOnDisabled = DBHelper.RescheduleCandidate(
            alarm = sampleAlarm(id = 3, days = TODAY_BIT, isEnabled = false, snoozedUntil = 1L),
            wasEnabledInDb = false,
            hadPendingSnoozeInDb = true,
        )
        val disabledRecurring = DBHelper.RescheduleCandidate(
            alarm = sampleAlarm(id = 4, days = MONDAY_BIT, isEnabled = false),
            wasEnabledInDb = true,
            hadPendingSnoozeInDb = false,
        )

        val plan = planAlarmReschedule(
            candidates = listOf(alreadyDisabled, newlyExpired, staleSnoozeOnDisabled, disabledRecurring),
            currentDayMinutes = 700,
            nextTriggerTimeMillis = { 2_000_000_000_000L },
        )

        assertFalse(plan.hasEnabledAlarms)
        assertTrue(plan.toSchedule.isEmpty())
        assertNull(plan.earliestUpcoming)
        assertEquals(listOf(2, 3), plan.expiredToDisable.map { it.id })
    }

    @Test
    fun `planAlarmReschedule skips past today one-time alarms unless snoozed`() {
        val futureSnooze = System.currentTimeMillis() + 300_000L
        val pastToday = DBHelper.RescheduleCandidate(
            alarm = sampleAlarm(id = 1, timeInMinutes = 300, days = TODAY_BIT, isEnabled = true),
            wasEnabledInDb = true,
            hadPendingSnoozeInDb = false,
        )
        val pastTodaySnoozed = DBHelper.RescheduleCandidate(
            alarm = sampleAlarm(
                id = 2,
                timeInMinutes = 300,
                days = TODAY_BIT,
                isEnabled = true,
                snoozedUntil = futureSnooze,
            ),
            wasEnabledInDb = true,
            hadPendingSnoozeInDb = true,
        )
        val futureToday = DBHelper.RescheduleCandidate(
            alarm = sampleAlarm(id = 3, timeInMinutes = 900, days = TODAY_BIT, isEnabled = true),
            wasEnabledInDb = true,
            hadPendingSnoozeInDb = false,
        )
        val tomorrow = DBHelper.RescheduleCandidate(
            alarm = sampleAlarm(id = 4, timeInMinutes = 100, days = TOMORROW_BIT, isEnabled = true),
            wasEnabledInDb = true,
            hadPendingSnoozeInDb = false,
        )

        val plan = planAlarmReschedule(
            candidates = listOf(pastToday, pastTodaySnoozed, futureToday, tomorrow),
            currentDayMinutes = 600,
            nextTriggerTimeMillis = { alarm ->
                when (alarm.id) {
                    2 -> futureSnooze
                    3 -> futureSnooze + 1_000_000L
                    4 -> futureSnooze + 5_000_000L
                    else -> 1L
                }
            },
        )

        assertTrue(plan.hasEnabledAlarms)
        assertEquals(listOf(2, 3, 4), plan.toSchedule.map { it.alarm.id })
        assertEquals(2, plan.earliestUpcoming?.alarm?.id)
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
    fun `refreshNonRecurringAlarm translates tomorrow to today and expires past days`() {
        val tomorrowToToday = sampleAlarm(id = 1, days = TOMORROW_BIT, isEnabled = true)
        refreshNonRecurringAlarm(tomorrowToToday, daysSinceSaved = 1L)
        assertTrue(tomorrowToToday.isEnabled)
        assertEquals(TODAY_BIT, tomorrowToToday.days)

        val expiredToday = sampleAlarm(id = 2, days = TODAY_BIT, isEnabled = true)
        refreshNonRecurringAlarm(expiredToday, daysSinceSaved = 1L)
        assertFalse(expiredToday.isEnabled)

        val expiredTomorrow = sampleAlarm(id = 3, days = TOMORROW_BIT, isEnabled = true)
        refreshNonRecurringAlarm(expiredTomorrow, daysSinceSaved = 2L)
        assertFalse(expiredTomorrow.isEnabled)

        val snoozedPastMidnight = sampleAlarm(
            id = 4,
            days = TODAY_BIT,
            isEnabled = true,
            snoozedUntil = System.currentTimeMillis() + 600_000L,
        )
        refreshNonRecurringAlarm(snoozedPastMidnight, daysSinceSaved = 1L)
        assertTrue(snoozedPastMidnight.isEnabled)
        assertEquals(TODAY_BIT, snoozedPastMidnight.days)
    }
}
