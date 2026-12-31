package org.fossify.clock.helpers

import org.fossify.clock.models.Alarm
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

/** Follows alarms through the day on a phone that can be turned off, travel and run out of storage. */
class AlarmControllerScheduleTest {
    private var zone = ZoneId.of("Europe/Berlin")
    private var now = at("2026-06-01T06:55") // a Monday
    private val rows = LinkedHashMap<Int, Row>()
    private var isStorageFull = false

    /** What AlarmManager holds. It loses everything when the phone is turned off. */
    private val scheduled = HashMap<Int, Long>()
    private var upcoming: Long? = null
    private val ringing = LinkedHashSet<Int>()
    private val missed = ArrayList<Int>()
    private var controller = newController()

    private data class Row(val alarm: Alarm, val savedOn: LocalDate)

    @After
    fun everythingShowsTheSameNextAlarm() {
        val inAlarmManager = scheduled.values.filter { it > now }.minOrNull()
        assertEquals("app and widget", inAlarmManager, controller.getNextScheduledTriggerMillis())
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
    fun `a repeating alarm turned off while ringing can still be snoozed once`() {
        val id = add("06:55", MONDAY_BIT, savedAt = "2026-06-01T06:00")
        ring(id)
        controller.setAlarmEnabled(id, false)
        controller.snoozeAlarm(id, 10)
        controller.rescheduleEnabledAlarmsAsync()
        assertEquals(at("2026-06-01T07:05"), scheduled.remove(id))
        assertFalse(alarm(id).isEnabled)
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
    fun `an alarm jumped over by a zone change still rings at its moment`() {
        val id = add("08:00", TODAY_BIT)
        val moment = scheduled.getValue(id)
        now = at("2026-06-01T07:30")
        travelTo("Europe/Moscow")
        assertEquals(moment, scheduled[id])
        assertTrue(missed.isEmpty())
        now = moment
        ring(id)
        controller.stopAlarm(id)
        assertOff(id)
    }

    @Test
    fun `an enabled one-time alarm of a backup is scheduled whatever its day was`() {
        controller.importAlarms(listOf(alarm("06:00", TODAY_BIT), alarm("09:00", TOMORROW_BIT)))
        assertRings(1, "2026-06-02T06:00")
        assertRings(2, "2026-06-01T09:00")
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
        controller.onAlarmTriggered(id)
    }

    private fun killProcess() {
        ringing.clear()
        controller = newController()
    }

    private fun reboot() {
        killProcess()
        scheduled.clear()
        upcoming = null
        controller.rescheduleEnabledAlarms()
    }

    private fun travelTo(id: String) {
        zone = ZoneId.of(id)
        controller.rescheduleEnabledAlarms(clockChanged = true)
    }

    private fun setClock(moment: String) {
        now = at(moment)
        controller.rescheduleEnabledAlarms(clockChanged = true)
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
        private fun read(row: Row) = row.alarm.copy().also {
            refreshNonRecurringAlarm(it, today().toEpochDay() - row.savedOn.toEpochDay(), now, zone)
        }

        private fun update(id: Int, change: (Alarm) -> Alarm): Boolean {
            if (isStorageFull) return false
            rows[id] = rows.getValue(id).let { it.copy(alarm = change(it.alarm)) }
            return true
        }

        override fun getAlarms() = rows.values.map(::read)
        override fun getAlarmWithId(id: Int) = rows[id]?.let(::read)
        override fun getEnabledAlarms() = getAlarms().filter { it.isEnabled }
        override fun getAlarmsForReschedule() = rows.values
            .filter { it.alarm.isEnabled || it.alarm.snoozedUntil > 0 }
            .map {
                DBHelper.RescheduleCandidate(
                    alarm = read(it),
                    wasEnabledInDb = it.alarm.isEnabled,
                    isOutdated = !it.alarm.isRecurring() && it.savedOn > today(),
                )
            }

        override fun saveAlarm(alarm: Alarm): Int {
            if (isStorageFull) return -1
            val id = alarm.id.takeIf { it > 0 } ?: (rows.size + 1)
            rows[id] = Row(alarm.copy(id = id), today())
            return id
        }

        override fun updateAlarmEnabledState(id: Int, isEnabled: Boolean) =
            update(id) { it.copy(isEnabled = isEnabled, snoozedUntil = if (isEnabled) it.snoozedUntil else 0) }

        override fun snoozeAlarm(id: Int, snoozedUntil: Long) =
            update(id) { it.copy(isEnabled = true, snoozedUntil = snoozedUntil) }

        override fun clearSnooze(id: Int) = update(id) { it.copy(snoozedUntil = 0) }
        override fun setSkippedDay(id: Int, epochDay: Long) = update(id) { it.copy(skippedDay = epochDay) }
        override fun disableAlarms(ids: Collection<Int>) =
            ids.count { id -> update(id) { it.copy(isEnabled = false, snoozedUntil = 0) } }

        override fun deleteAlarms(alarms: List<Alarm>): Boolean {
            if (!isStorageFull) alarms.forEach { rows.remove(it.id) }
            return !isStorageFull
        }

        override fun replaceSoundUri(deletedUri: String, defaultTitle: String, defaultUri: String) = Unit
    }

    private inner class Scheduler : AlarmSchedulerGateway {
        override fun scheduleAlarmClocks(alarms: List<ScheduledAlarm>) =
            alarms.forEach { scheduled[it.alarm.id] = it.triggerTimeMillis }

        override fun cancelAlarmClock(alarm: Alarm) {
            scheduled.remove(alarm.id)
        }

        override fun scheduleUpcomingAlarm(alarm: Alarm, triggerTimeMillis: Long) {
            upcoming = triggerTimeMillis
        }

        override fun cancelUpcomingAlarm() {
            upcoming = null
        }

        override fun hideUpcomingNotification() = Unit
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
