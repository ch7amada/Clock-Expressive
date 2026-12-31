package org.fossify.clock.helpers

import org.fossify.clock.models.Alarm
import org.fossify.clock.models.TimerClock
import org.fossify.clock.services.AlarmService
import org.fossify.commons.helpers.EVERY_DAY_BIT
import org.fossify.commons.helpers.MONDAY_BIT
import org.fossify.commons.helpers.SUNDAY_BIT
import org.fossify.commons.helpers.TUESDAY_BIT
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Follows alarms through the day on a phone that can be turned off, travel and run out of storage. */
class AlarmControllerScheduleTest {
    private var zone = ZoneId.of("Europe/Berlin")

    /** The wall clock. Time passes by assigning it, [setClock] changes it while no time passes. */
    private var now = at("2026-06-01T06:55") // a Monday
        set(value) {
            elapsed += value - field
            field = value
        }
    private var elapsed = 0L
    private var bootCount = 1
    private val rows = LinkedHashMap<Int, Row>()
    private var isStorageFull = false
    private var isUnreadable = false

    /** What AlarmManager holds. It loses everything when the phone is turned off. */
    private val scheduled = HashMap<Int, Long>()
    private val scheduledSnoozes = HashSet<Int>()
    private var upcoming: Long? = null
    private val ringing = LinkedHashSet<Int>()
    private val missed = ArrayList<Int>()
    private var controller = newController()

    private data class Row(val alarm: Alarm, val savedOn: LocalDate, val snooze: TimerClock? = null)

    @After
    fun everythingShowsTheSameNextAlarm() {
        val inAlarmManager = scheduled.values.filter { it > now }.minOrNull()
        assertEquals("app and widget", inAlarmManager, controller.getNextScheduledAlarm()?.triggerTimeMillis)
        assertEquals("notification", inAlarmManager, upcoming)
        val inList = selectUpcomingAlarm(Store().getAlarms(), now, zone)?.triggerTimeMillis
        assertEquals("highlight in the list", inAlarmManager, inList)
    }

    // Skipping

    @Test
    fun `skipping an alarm of a single weekday schedules next week`() {
        val id = add("07:00", MONDAY_BIT)
        controller.skipNextOccurrence(id)
        assertRings(id, "2026-06-08T07:00")

        now = at("2026-06-08T07:00")
        ring(id)
        assertRings(id, "2026-06-15T07:00")
    }

    @Test
    fun `skipping just before midnight skips the ring just after it`() {
        now = at("2026-06-01T23:55")
        val daily = add("00:05", EVERY_DAY_BIT)
        val tuesdays = add("00:05", TUESDAY_BIT)
        controller.skipNextOccurrence(daily)
        controller.skipNextOccurrence(tuesdays)
        assertRings(daily, "2026-06-03T00:05")
        assertRings(tuesdays, "2026-06-09T00:05")
    }

    @Test
    fun `a skip survives reboot, midnight, and changes of clock and zone`() {
        val id = add("07:00", EVERY_DAY_BIT)
        controller.skipNextOccurrence(id)
        killProcess()
        controller.rescheduleEnabledAlarmsAsync()
        assertRings(id, "2026-06-02T07:00")
        reboot()
        assertRings(id, "2026-06-02T07:00")
        travelTo("America/New_York")
        assertRings(id, "2026-06-02T07:00")
        setClock("2026-06-01T05:00")
        assertRings(id, "2026-06-02T07:00")
    }

    @Test
    fun `skipping twice only skips one ring`() {
        val id = add("07:00", EVERY_DAY_BIT)
        controller.skipNextOccurrence(id)
        controller.skipNextOccurrence(id)
        assertRings(id, "2026-06-02T07:00")

        now = at("2026-06-01T07:00")
        controller.skipNextOccurrence(id)
        assertRings(id, "2026-06-03T07:00")
    }

    @Test
    fun `skipping a snoozed alarm only drops the snooze`() {
        val id = add("06:50", EVERY_DAY_BIT, savedAt = "2026-06-01T06:00")
        val once = add("06:50", TODAY_BIT, savedAt = "2026-06-01T06:00")
        listOf(id, once).forEach {
            controller.snoozeAlarm(it, 10)
            controller.skipNextOccurrence(it)
        }
        assertRings(id, "2026-06-02T06:50")
        assertOff(once)
    }

    @Test
    fun `dismissing the notification of a ring late or twice does not skip another ring`() {
        val id = add("06:55", EVERY_DAY_BIT, savedAt = "2026-06-01T06:00")
        controller.skipNextOccurrence(id, ringAt = at("2026-06-01T06:55"))
        assertRings(id, "2026-06-01T06:55")
        ring(id)
        controller.skipNextOccurrence(id, ringAt = at("2026-06-01T06:55"))
        assertRings(id, "2026-06-02T06:55")

        controller.snoozeAlarm(id, 10)
        repeat(2) { controller.skipNextOccurrence(id, ringAt = at("2026-06-01T07:05")) }
        assertRings(id, "2026-06-02T06:55")
    }

    @Test
    fun `turning an alarm off and on or saving it brings a skipped ring back`() {
        val id = add("07:00", MONDAY_BIT)
        controller.skipNextOccurrence(id)
        controller.setAlarmEnabled(id, false)
        assertOff(id)
        controller.setAlarmEnabled(id, true)
        assertRings(id, "2026-06-01T07:00")

        controller.skipNextOccurrence(id)
        controller.saveAlarm(alarm(id).copy(label = "Work"))
        assertRings(id, "2026-06-01T07:00")
    }

    // Snoozing

    @Test
    fun `a snooze of a repeating alarm survives process death, reboot and update`() {
        val id = add("06:55", EVERY_DAY_BIT, savedAt = "2026-06-01T06:00")
        ring(id)
        controller.snoozeAlarm(id, 10)
        killProcess()
        controller.rescheduleEnabledAlarmsAsync()
        assertRings(id, "2026-06-01T07:05")
        reboot()
        assertRings(id, "2026-06-01T07:05")

        now = at("2026-06-01T07:05")
        ring(id)
        assertRings(id, "2026-06-02T06:55")
        assertEquals(0L, alarm(id).snoozedUntil)
    }

    @Test
    fun `a snooze keeps its moment when the zone changes while other rings move`() {
        val snoozed = add("06:55", EVERY_DAY_BIT, savedAt = "2026-06-01T06:00")
        val other = add("08:00", EVERY_DAY_BIT)
        ring(snoozed)
        controller.snoozeAlarm(snoozed, 10)
        travelTo("Europe/London")
        assertEquals(now + 10 * MINUTE, scheduled[snoozed])
        assertRings(other, "2026-06-01T08:00")
    }

    @Test
    fun `a snooze longer than a day does not swallow the ring in between`() {
        val id = add("06:55", EVERY_DAY_BIT, savedAt = "2026-06-01T06:00")
        ring(id)
        controller.snoozeAlarm(id, 30 * 60)
        assertRings(id, "2026-06-02T06:55")
        now = at("2026-06-02T06:55")
        ring(id)
        assertRings(id, "2026-06-02T12:55")
        controller.stopAlarm(id)
        assertRings(id, "2026-06-02T12:55")
    }

    @Test
    fun `a one-time alarm can be snoozed past midnight and is off afterwards`() {
        now = at("2026-06-01T23:00")
        val id = add("23:55", TODAY_BIT)
        now = at("2026-06-01T23:55")
        ring(id)
        now = at("2026-06-02T00:01")
        controller.rescheduleEnabledAlarmsAsync()
        assertTrue(missed.isEmpty())
        controller.snoozeAlarm(id, 10)
        reboot()
        assertRings(id, "2026-06-02T00:11")
        now = at("2026-06-02T00:11")
        ring(id)
        controller.stopAlarm(id)
        assertOff(id)
    }

    @Test
    fun `a repeating alarm turned off while ringing cannot be snoozed any more`() {
        val id = add("06:55", MONDAY_BIT, savedAt = "2026-06-01T06:00")
        ring(id)
        controller.setAlarmEnabled(id, false)
        controller.snoozeAlarm(id, 10)
        assertOff(id)
    }

    @Test
    fun `a snooze takes as long as chosen and rings once if the clock is set forward`() {
        listOf(true, false).forEach { isAlarmManagerFirst ->
            listOf("2026-06-01T06:57:01", "2026-06-01T07:05:20", "2026-06-01T12:00", "2026-06-03T12:00").forEach {
                now = at("2026-06-01T06:55")
                val id = add("06:55", EVERY_DAY_BIT, savedAt = "2026-06-01T06:00")
                val once = add("06:55", TODAY_BIT, savedAt = "2026-06-01T06:00")
                listOf(id, once).forEach { alarm ->
                    ring(alarm)
                    controller.snoozeAlarm(alarm, 10)
                }
                now += MINUTE
                setClock(it, isAlarmManagerFirst)
                val end = now + 9 * MINUTE
                assertTrue(ringing.isEmpty())
                assertEquals(end, scheduled[id])
                assertEquals(end, scheduled[once])

                now = end
                listOf(id, once).forEach { alarm ->
                    ring(alarm)
                    assertTrue(alarm in ringing)
                    controller.stopAlarm(alarm)
                }
                assertTrue(scheduled.getValue(id) > now + 10 * MINUTE)
                assertOff(once)
                controller.setAlarmEnabled(id, false)
            }
        }
        assertTrue(missed.isEmpty())
    }

    @Test
    fun `a snooze that a correction of the clock makes ring moments early rings once`() {
        val once = add("06:55", TODAY_BIT, savedAt = "2026-06-01T06:00")
        ring(once)
        controller.snoozeAlarm(once, 10)
        now = at("2026-06-01T07:04:59")
        setClock("2026-06-01T07:05:01")
        assertTrue(once in ringing)
        controller.stopAlarm(once)
        assertOff(once)
    }

    @Test
    fun `an alarm does not ring again if the clock is corrected right after it rang`() {
        val id = add("06:55", EVERY_DAY_BIT, savedAt = "2026-06-01T06:00")
        val once = add("06:55", TODAY_BIT, savedAt = "2026-06-01T06:00")
        val next = add("06:56", TODAY_BIT)
        ring(id)
        ring(once)
        setClock("2026-06-01T06:54:58")
        controller.stopAlarm(id)
        controller.stopAlarm(once)
        controller.rescheduleEnabledAlarmsAsync()
        assertRings(id, "2026-06-02T06:55")
        assertOff(once)
        assertRings(next, "2026-06-01T06:56")
        now = at("2026-06-01T06:55:10")
    }

    // Editing

    @Test
    fun `dismissing the old ring keeps the newly saved time of a one-time alarm`() {
        now = at("2026-06-01T10:00")
        val id = add("10:00", TODAY_BIT, savedAt = "2026-06-01T09:00")
        ring(id)
        controller.saveAlarm(alarm(id).copy(timeInMinutes = 23 * 60 + 50))
        controller.stopAlarm(id)
        assertRings(id, "2026-06-01T23:50")

        now = at("2026-06-01T23:50")
        ring(id)
        controller.stopAlarm(id)
        assertOff(id)
    }

    @Test
    fun `dismissing the old ring keeps an alarm that was made one-time or saved again unchanged`() {
        val id = add("06:55", EVERY_DAY_BIT, savedAt = "2026-06-01T06:00")
        ring(id)
        controller.saveAlarm(alarm(id).copy(days = 0))
        controller.stopAlarm(id)
        assertRings(id, "2026-06-02T06:55")
    }

    @Test
    fun `snoozing the old ring of an edited alarm keeps both`() {
        val id = add("06:55", TODAY_BIT, savedAt = "2026-06-01T06:00")
        ring(id)
        controller.saveAlarm(alarm(id).copy(timeInMinutes = 9 * 60))
        controller.snoozeAlarm(id, 10)
        assertRings(id, "2026-06-01T07:05")
        now = at("2026-06-01T07:05")
        ring(id)
        controller.stopAlarm(id)
        assertRings(id, "2026-06-01T09:00")
    }

    @Test
    fun `a new time replaces a snooze, a new label does not`() {
        val id = add("06:55", EVERY_DAY_BIT, savedAt = "2026-06-01T06:00")
        ring(id)
        controller.snoozeAlarm(id, 10)
        controller.saveAlarm(alarm(id).copy(label = "Work", snoozedUntil = 0))
        assertRings(id, "2026-06-01T07:05")
        controller.saveAlarm(alarm(id).copy(timeInMinutes = 8 * 60, snoozedUntil = 0))
        assertRings(id, "2026-06-01T08:00")
    }

    @Test
    fun `a new label does not give a snoozed one-time alarm another day`() {
        listOf("06:55" to "2026-06-01T06:57", "23:55" to "2026-06-02T00:01").forEach { (time, editedAt) ->
            now = at("2026-06-01T06:00")
            val id = add(time, TODAY_BIT)
            now = at("2026-06-01T$time")
            ring(id)
            controller.snoozeAlarm(id, 10)
            now = at(editedAt)
            // The editor does not know about the snooze.
            controller.saveAlarm(alarm(id).copy(label = "Work", days = 0, snoozedUntil = 0, skippedDay = 0))
            assertEquals(at("2026-06-01T$time") + 10 * MINUTE, scheduled[id])
            now = scheduled.getValue(id)
            ring(id)
            controller.stopAlarm(id)
            assertOff(id)
        }
    }

    @Test
    fun `an alarm saved after midnight for the time chosen before does not lose a day`() {
        now = at("2026-06-02T00:01")
        val id = add("23:00", EVERY_DAY_BIT)
        // The editor had decided on "tomorrow" at 23:55.
        controller.saveAlarm(alarm(id).copy(timeInMinutes = 10, days = TOMORROW_BIT))
        assertRings(id, "2026-06-02T00:10")
    }

    // Undoing a deletion

    private fun deleteAndRestore(id: Int, restoredAt: String? = null): Int {
        val alarm = alarm(id)
        val deletedAt = now
        controller.deleteAlarms(listOf(alarm))
        assertNull(scheduled[id])
        restoredAt?.let { now = at(it) }
        var restored = 0
        controller.restoreAlarms(listOf(alarm), deletedAt) { restored = it.single() }
        assertEquals(alarm.isEnabled, scheduled[restored] != null)
        assertEquals(id, restored)
        return restored
    }

    @Test
    fun `an undone alarm keeps its state, snooze and skip`() {
        val off = add("09:00", EVERY_DAY_BIT)
        controller.setAlarmEnabled(off, false)
        assertOff(deleteAndRestore(off))

        val skipped = add("07:00", MONDAY_BIT)
        controller.skipNextOccurrence(skipped)
        assertRings(deleteAndRestore(skipped), "2026-06-08T07:00")

        listOf(EVERY_DAY_BIT, TODAY_BIT).forEach { days ->
            val snoozed = add("06:55", days, savedAt = "2026-06-01T06:00")
            ring(snoozed)
            controller.snoozeAlarm(snoozed, 10)
            assertRings(deleteAndRestore(snoozed), "2026-06-01T07:05")
        }
    }

    @Test
    fun `an undone alarm whose time came meanwhile rings at once`() {
        val once = add("07:00", TODAY_BIT)
        now = at("2026-06-01T06:59")
        val restored = deleteAndRestore(once, restoredAt = "2026-06-01T07:00")
        assertEquals(now, scheduled[restored])
        ring(restored)
        controller.stopAlarm(restored)
        assertOff(restored)

        now = at("2026-06-02T06:59")
        val daily = deleteAndRestore(add("07:00", EVERY_DAY_BIT), restoredAt = "2026-06-02T07:00")
        assertEquals(now, scheduled[daily])
        ring(daily)
        controller.stopAlarm(daily)
        assertRings(daily, "2026-06-03T07:00")
        assertTrue(missed.isEmpty())
    }

    @Test
    fun `a repeating alarm undone after it rang does not ring again`() {
        val id = add("06:50", EVERY_DAY_BIT)
        assertRings(deleteAndRestore(id, restoredAt = "2026-06-01T06:56"), "2026-06-02T06:50")
        val skipped = add("07:00", EVERY_DAY_BIT)
        controller.skipNextOccurrence(skipped)
        assertRings(deleteAndRestore(skipped, restoredAt = "2026-06-01T07:01"), "2026-06-02T07:00")
    }

    @Test
    fun `a snooze that ends right after the last ring still rings if it was undone`() {
        listOf(EVERY_DAY_BIT, TODAY_BIT).forEach { days ->
            now = at("2026-06-01T06:00")
            val id = add("06:55", days)
            now = at("2026-06-01T06:55")
            ring(id)
            controller.snoozeAlarm(id, 1)
            now += MINUTE - 1
            deleteAndRestore(id, restoredAt = "2026-06-01T06:56")
            assertEquals("due now", now, scheduled[id])
            ring(id)
            controller.stopAlarm(id)
            if (days == EVERY_DAY_BIT) assertRings(id, "2026-06-02T06:55") else assertOff(id)
        }
        assertTrue(missed.isEmpty())
    }

    @Test
    fun `an alarm that is due when undone rings although AlarmManager delivered it while it was deleted`() {
        val id = add("07:00", EVERY_DAY_BIT)
        val deleted = alarm(id)
        now = at("2026-06-01T06:59:59")
        val deletedAt = now
        controller.deleteAlarms(listOf(deleted))
        now = at("2026-06-01T07:00")
        controller.onAlarmTriggered(id)
        ringing.clear() // the service finds no row
        now += 3_000
        controller.restoreAlarms(listOf(deleted), deletedAt) { assertEquals(listOf(id), it) }
        assertRings(id, "2026-06-01T07:00")
        ring(id)
        controller.stopAlarm(id)
        assertRings(id, "2026-06-02T07:00")
    }

    @Test
    fun `an undone alarm leaves another one alone that has its id`() {
        val id = add("07:00", EVERY_DAY_BIT)
        val deleted = alarm(id)
        controller.deleteAlarms(listOf(deleted))
        val other = add("08:00", EVERY_DAY_BIT)
        assertEquals(id, other)
        var restored = 0
        controller.restoreAlarms(listOf(deleted), now) { restored = it.single() }
        assertTrue(restored != id)
        assertRings(restored, "2026-06-01T07:00")
        assertRings(other, "2026-06-01T08:00")
    }

    @Test
    fun `an alarm undone after midnight does not lose a day`() {
        now = at("2026-06-01T23:59")
        val id = add("07:00", TOMORROW_BIT)
        assertRings(deleteAndRestore(id, restoredAt = "2026-06-02T00:00"), "2026-06-02T07:00")
    }

    // Turned off phones

    @Test
    fun `a one-time alarm that passed while the phone was off is off and reported`() {
        val id = add("08:00", TODAY_BIT)
        val daily = add("08:00", EVERY_DAY_BIT)
        now = at("2026-06-01T09:00")
        reboot()
        assertOff(id)
        assertEquals(listOf(id), missed)
        assertRings(daily, "2026-06-02T08:00")

        reboot()
        assertEquals("only once", listOf(id), missed)
    }

    @Test
    fun `an alarm due a moment ago rings after a reboot`() {
        val id = add("08:00", TODAY_BIT)
        now = at("2026-06-01T08:00") + MINUTE / 2
        reboot()
        assertEquals(at("2026-06-01T08:00"), scheduled[id])
        ring(id)
        controller.stopAlarm(id)
        assertOff(id)
        assertTrue(missed.isEmpty())
    }

    @Test
    fun `an alarm due a moment ago rings also if the clock is set before the boot has completed`() {
        val id = add("08:00", TODAY_BIT)
        now = at("2026-06-01T08:00") + MINUTE / 5
        killProcess()
        scheduled.clear()
        controller.rescheduleEnabledAlarms(clockChanged = true)
        assertEquals(at("2026-06-01T08:00"), scheduled[id])
        now += MINUTE
        ring(id)
        controller.stopAlarm(id)
        assertOff(id)
        assertTrue(missed.isEmpty())
    }

    @Test
    fun `only the newest missed alarms are reported`() {
        now = at("2026-06-01T00:00")
        val ids = (1..200).map { add("${it / 60}:${it % 60}", TODAY_BIT) }
        now = at("2026-06-02T09:00")
        reboot()
        ids.forEach(::assertOff)
        assertEquals("the last one is shown at the top", listOf(196, 197, 198, 199, 200), missed)
    }

    @Test
    fun `flying over the date line keeps a one-time alarm on and scheduled`() {
        zone = ZoneId.of("Asia/Tokyo")
        now = at("2026-12-31T05:00")
        val id = add("08:00", TODAY_BIT)
        travelTo("America/Los_Angeles")
        assertRings(id, "2026-12-31T08:00")
        assertTrue(alarm(id).isEnabled)
        assertEquals("the row has a new day", LocalDate.of(2026, 12, 30), rows.getValue(id).savedOn)
    }

    @Test
    fun `a one-time alarm jumped over by a zone change is off and reported`() {
        val id = add("08:00", TODAY_BIT)
        val daily = add("08:00", EVERY_DAY_BIT)
        val late = add("23:00", TODAY_BIT)
        now = at("2026-06-01T07:30")
        travelTo("Europe/Moscow")
        assertOff(id)
        assertEquals(listOf(id), missed)
        assertRings(daily, "2026-06-02T08:00")

        now = at("2026-06-01T22:30")
        travelTo("Asia/Tokyo") // where it is already tomorrow
        assertOff(late)
        assertEquals(listOf(id, late), missed)
    }

    @Test
    fun `alarms jumped over by setting the clock ring at once`() {
        val today = add("08:00", TODAY_BIT)
        val daily = add("08:00", EVERY_DAY_BIT)
        setClock("2026-06-03T09:00")
        assertEquals(setOf(today, daily), ringing)
        controller.stopAlarm(today)
        assertOff(today)
        assertRings(daily, "2026-06-04T08:00")
        assertTrue(missed.isEmpty())
    }

    @Test
    fun `an enabled one-time alarm of a backup is scheduled whatever its day was`() {
        controller.importAlarms(listOf(alarm("06:00", TODAY_BIT), alarm("09:00", TOMORROW_BIT)))
        assertRings(1, "2026-06-02T06:00")
        assertRings(2, "2026-06-01T09:00")
    }

    // More alarms than Android allows

    /** 1200 alarms, of which 60 ring at 07:00. */
    private fun importTooMany() {
        val alarms = (0 until 1140).map { alarm("${it / 60}:${it % 60}", EVERY_DAY_BIT) } +
            (1..60).map { alarm("07:00", EVERY_DAY_BIT).copy(label = "$it") }
        assertEquals(1200, controller.importAlarms(alarms.shuffled(Random(1))))
        assertSoonestAreScheduled()
    }

    private fun assertSoonestAreScheduled() {
        val rings = Store().getEnabledAlarms().map { getNextRing(it, now, zone)!! }.sorted()
        assertEquals(rings.take(MAX_SCHEDULED_ALARMS), scheduled.values.sorted())
    }

    @Test
    fun `the soonest of too many alarms are scheduled and the others follow`() {
        importTooMany()
        assertEquals(0, controller.importAlarms(Store().getAlarms()))
        // Until 07:05, with 61 alarms at 07:00.
        repeat(10) {
            now = scheduled.values.min()
            val due = scheduled.filterValues { it == now }.keys.toList()
            // AlarmManager forgets all of them at once, but tells about them one after another.
            due.forEach(scheduled::remove)
            due.forEach { controller.onAlarmTriggered(it) }
            assertSoonestAreScheduled()
            due.forEach(controller::stopAlarm)
            now += MINUTE / 2
            controller.snoozeAlarm(due.first(), 60)
            assertSoonestAreScheduled()
        }

        val latest = Store().getEnabledAlarms().maxBy { getNextRing(it, now, zone)!! }
        assertNull(scheduled[latest.id])
        controller.saveAlarm(latest.copy(timeInMinutes = 7 * 60 + 10))
        assertRings(latest.id, "2026-06-01T07:10")
        assertSoonestAreScheduled()
        controller.setAlarmEnabled(latest.id, false)
        assertSoonestAreScheduled()
        val deleted = Store().getEnabledAlarms().takeLast(200)
        controller.deleteAlarms(deleted)
        assertSoonestAreScheduled()
        controller.restoreAlarms(deleted, deletedAt = now) { assertEquals(200, it.toSet().size) }
        assertSoonestAreScheduled()
    }

    @Test
    fun `a ring in a new process keeps others that are due at the same moment`() {
        importTooMany()
        killProcess()
        now = at("2026-06-01T07:00")
        val due = scheduled.filterValues { it == now }.keys.toList()
        assertEquals(61, due.size)
        ring(due.first())
        due.drop(1).forEach { assertEquals(now, scheduled[it]) }
        due.drop(1).forEach(::ring)
        assertSoonestAreScheduled()
    }

    @Test
    fun `too many alarms are scheduled again after a reboot`() {
        importTooMany()
        now = at("2026-06-01T12:00")
        reboot()
        assertSoonestAreScheduled()
    }

    // Daylight saving time

    @Test
    fun `an alarm in the repeated hour rings once`() {
        now = millis("2026-10-25T01:00+02:00")
        val daily = add("02:30", EVERY_DAY_BIT)
        val once = add("02:30", TODAY_BIT)
        now = millis("2026-10-25T02:30+02:00") + 6000
        ring(daily)
        ring(once)
        controller.stopAlarm(once)
        assertRings(daily, "2026-10-26T02:30")
        assertOff(once)
    }

    @Test
    fun `an alarm set for the second pass of the repeated hour rings in it`() {
        now = millis("2026-10-25T02:10+01:00")
        val id = add("09:00", SUNDAY_BIT)
        controller.saveAlarm(alarm(id).copy(timeInMinutes = 150, days = 0))
        assertEquals(millis("2026-10-25T02:30+01:00"), scheduled[id])
        now = millis("2026-10-25T02:30+01:00")
        ring(id)
        controller.stopAlarm(id)
        assertOff(id)
    }

    // Full storage

    @Test
    fun `alarms ring, snooze and stop with a full storage`() {
        val id = add("06:55", EVERY_DAY_BIT, savedAt = "2026-06-01T06:00")
        val later = add("07:00", EVERY_DAY_BIT)
        isStorageFull = true
        ring(id)
        assertRings(id, "2026-06-02T06:55")
        controller.snoozeAlarm(id, 3)
        assertEquals(at("2026-06-01T06:58"), scheduled[id])

        controller.skipNextOccurrence(later)
        controller.deleteAlarms(listOf(alarm(later)))
        assertRings(later, "2026-06-01T07:00")
        controller.stopAlarm(id)
        scheduled[id] = at("2026-06-02T06:55")
    }

    @Test
    fun `an alarm that cannot be read rings and can be snoozed`() {
        val id = add("06:55", EVERY_DAY_BIT, savedAt = "2026-06-01T06:00")
        isUnreadable = true
        ring(id)
        assertTrue(id in ringing)
        controller.snoozeAlarm(id, 10)
        assertEquals(at("2026-06-01T07:05"), scheduled[id])
        now = at("2026-06-01T07:05")
        ring(id)
        assertTrue(id in ringing)

        isUnreadable = false
        controller.rescheduleEnabledAlarmsAsync()
        assertRings(id, "2026-06-02T06:55")
    }

    private fun millis(moment: String) = ZonedDateTime.parse(moment).toInstant().toEpochMilli()

    private fun at(moment: String) = LocalDateTime.parse(moment).atZone(zone).toInstant().toEpochMilli()

    private fun assertRings(id: Int, moment: String) {
        val scheduledFor = scheduled[id]?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDateTime() }
        assertEquals(LocalDateTime.parse(moment), scheduledFor)
    }

    private fun assertOff(id: Int) {
        assertNull(scheduled[id])
        assertFalse(alarm(id).isEnabled)
    }

    private fun alarm(id: Int) = Store().getAlarmWithId(id)!!

    private fun alarm(time: String, days: Int) = Alarm(
        id = 0,
        timeInMinutes = time.substringBefore(':').toInt() * 60 + time.substringAfter(':').toInt(),
        days = days,
        isEnabled = true,
        vibrate = false,
        soundTitle = "",
        soundUri = "silent",
        label = "",
    )

    private fun add(time: String, days: Int, savedAt: String? = null): Int {
        val id = rows.size + 1
        val present = now
        savedAt?.let { now = at(it) }
        rows[id] = Row(alarm(time, days).copy(id = id), today())
        controller.scheduleNextOccurrence(alarm(id))
        now = present
        return id
    }

    private fun today() = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()

    /** AlarmManager forgets an alarm when it goes off. */
    private fun ring(id: Int) {
        assertTrue(scheduled.remove(id)!! <= now)
        controller.onAlarmTriggered(id, isSnooze = id in scheduledSnoozes)
    }

    private fun killProcess() {
        ringing.clear()
        controller = newController()
    }

    private fun reboot() {
        killProcess()
        elapsed = 0
        bootCount++
        scheduled.clear()
        upcoming = null
        controller.rescheduleEnabledAlarms()
    }

    private fun travelTo(id: String) {
        zone = ZoneId.of(id)
        controller.rescheduleEnabledAlarms()
    }

    /** AlarmManager rings what was jumped over, which our receivers may learn before or after the change itself. */
    private fun setClock(moment: String, isAlarmManagerFirst: Boolean = true) {
        val before = elapsed
        now = at(moment)
        elapsed = before
        val jumpedOver = scheduled.filterValues { it <= now }.keys
        val snoozes = scheduledSnoozes.toSet()
        fun ringJumpedOver() = jumpedOver.forEach {
            if (scheduled.getValue(it) <= now) scheduled.remove(it)
            controller.onAlarmTriggered(it, isSnooze = it in snoozes)
        }
        if (isAlarmManagerFirst) ringJumpedOver()
        controller.rescheduleEnabledAlarms(clockChanged = true)
        if (!isAlarmManagerFirst) ringJumpedOver()
    }

    private fun newController() = AlarmController(
        store = Store(),
        scheduler = Scheduler(),
        executor = DirectExecutor(),
        isMainThread = { true },
        env = AlarmClockEnv(nowMillis = { now }, zone = { zone }),
    )

    /** Handles days of one-time alarms like [DBHelper]. */
    private inner class Store : AlarmStore {
        private fun read(row: Row) = row.alarm.copy().also { alarm ->
            row.snooze?.let {
                val clock = TimerClock(elapsed, now, bootCount)
                alarm.snoozedUntil = getSnoozeEnd(it.wall, it.elapsed, it.bootCount, clock)
            }
            refreshNonRecurringAlarm(alarm, today().toEpochDay() - row.savedOn.toEpochDay(), now, zone)
        }

        private fun row(alarm: Alarm, savedOn: LocalDate) = Row(
            alarm = alarm,
            savedOn = savedOn,
            snooze = alarm.snoozedUntil.takeIf { it > 0 }?.let { TimerClock(elapsed + it - now, it, bootCount) },
        )

        private fun update(id: Int, change: (Alarm) -> Alarm): Boolean {
            if (isStorageFull || isUnreadable) return false
            rows[id] = rows.getValue(id).let { row(change(it.alarm), it.savedOn) }
            return true
        }

        override fun getAlarms() = if (isUnreadable) emptyList() else rows.values.map(::read)
        override fun getAlarmWithId(id: Int) = if (isUnreadable) null else rows[id]?.let(::read)
        override fun getEnabledAlarms() = getAlarms().filter { it.isEnabled }
        override fun getAlarmsForReschedule() = rows.values
            .filter { it.alarm.isEnabled || it.alarm.snoozedUntil > 0 }
            .map {
                DBHelper.RescheduleCandidate(
                    alarm = read(it),
                    wasEnabledInDb = it.alarm.isEnabled,
                    savedOn = it.savedOn.toEpochDay(),
                    isOutdated = !it.alarm.isRecurring() && it.savedOn > today() ||
                        it.alarm.snoozedUntil != read(it).snoozedUntil,
                )
            }

        override fun saveAlarm(alarm: Alarm): Int {
            if (isStorageFull) return -1
            val id = alarm.id.takeIf { it > 0 } ?: ((rows.keys.maxOrNull() ?: 0) + 1)
            rows[id] = row(alarm.copy(id = id), today())
            return id
        }

        override fun saveAlarms(alarms: List<Alarm>) = alarms.map(::saveAlarm)

        override fun restoreAlarms(alarms: List<Alarm>) =
            alarms.map { saveAlarm(if (it.id in rows) it.copy(id = 0) else it) }

        override fun updateAlarms(alarms: List<Alarm>) = alarms.all { saveAlarm(it) != -1 }

        override fun setSnooze(id: Int, until: Long) =
            update(id) { it.copy(isEnabled = it.isEnabled || until > 0, snoozedUntil = until) }

        override fun setSkippedDay(id: Int, epochDay: Long) = update(id) { it.copy(skippedDay = epochDay) }
        override fun deleteAlarms(alarms: List<Alarm>): Boolean {
            if (!isStorageFull) alarms.forEach { rows.remove(it.id) }
            return !isStorageFull
        }

        override fun replaceSoundUri(deletedUri: String, defaultTitle: String, defaultUri: String) = Unit
    }

    private inner class Scheduler : AlarmSchedulerGateway {
        override fun scheduleAlarmClocks(alarms: List<ScheduledAlarm>) = alarms.forEach { (alarm, trigger) ->
            scheduled[alarm.id] = trigger
            if (trigger == alarm.snoozedUntil) scheduledSnoozes += alarm.id else scheduledSnoozes -= alarm.id
            assertTrue("too many for Android", scheduled.size <= 495)
        }

        override fun cancelAlarmClock(alarm: Alarm) {
            scheduled.remove(alarm.id)
        }

        override fun scheduleUpcomingAlarm(alarm: Alarm, triggerTimeMillis: Long) {
            upcoming = triggerTimeMillis
        }

        override fun cancelUpcomingAlarm() {
            upcoming = null
        }

        override fun notifyObservers(updateWidgets: Boolean, refreshUi: Boolean) = Unit
        override fun showRemainingTimeToast(toastRequest: Int, remainingMillis: Long) = Unit
        override fun sendServiceAction(action: String, alarmId: Int) {
            if (action == AlarmService.ACTION_START_ALARM) ringing.add(alarmId) else ringing.remove(alarmId)
        }

        override fun isRinging(alarmId: Int) = alarmId in ringing
        override fun postMissedNotification(alarm: Alarm) {
            missed.add(alarm.id)
        }

        override fun postToMain(action: () -> Unit) = action()
    }

    private class DirectExecutor : AbstractExecutorService() {
        override fun execute(command: Runnable) = command.run()
        override fun shutdown() = Unit
        override fun shutdownNow() = emptyList<Runnable>()
        override fun isShutdown() = false
        override fun isTerminated() = false
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
