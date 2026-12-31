package org.fossify.clock.helpers

import org.fossify.clock.models.Alarm
import org.fossify.clock.models.MyTimeZone
import org.fossify.clock.models.TimerClock
import org.fossify.commons.helpers.EVERY_DAY_BIT
import org.fossify.commons.helpers.FRIDAY_BIT
import org.fossify.commons.helpers.MONDAY_BIT
import org.fossify.commons.helpers.SATURDAY_BIT
import org.fossify.commons.helpers.SUNDAY_BIT
import org.fossify.commons.helpers.THURSDAY_BIT
import org.fossify.commons.helpers.WEDNESDAY_BIT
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
import java.time.zone.ZoneOffsetTransition
import java.util.TimeZone
import kotlin.random.Random

class AlarmTimeTest {
    private val berlin = ZoneId.of("Europe/Berlin")

    private fun alarm(time: String, days: Int, isEnabled: Boolean = true) = Alarm(
        id = 1,
        timeInMinutes = time.substringBefore(':').toInt() * 60 + time.substringAfter(':').toInt(),
        days = days,
        isEnabled = isEnabled,
        vibrate = false,
        soundTitle = "",
        soundUri = "silent",
        label = "",
    )

    private fun millis(moment: String) = ZonedDateTime.parse(moment).toInstant().toEpochMilli()

    private fun local(moment: String, zone: ZoneId = berlin) =
        LocalDateTime.parse(moment).atZone(zone).toInstant().toEpochMilli()

    private fun assertNext(expected: String?, alarm: Alarm, now: String, zone: ZoneId = berlin) = assertEquals(
        expected?.let { ZonedDateTime.parse(it).toInstant() },
        getNextRing(alarm, millis(now), zone)?.let(Instant::ofEpochMilli),
    )

    @Test
    fun `an alarm in the skipped hour rings once at the shifted time`() {
        val alarm = alarm("02:30", EVERY_DAY_BIT)
        assertNext("2026-03-29T03:30+02:00", alarm, "2026-03-28T02:30+01:00")
        assertNext("2026-03-29T03:30+02:00", alarm, "2026-03-29T03:10+02:00")
        assertNext("2026-03-30T02:30+02:00", alarm, "2026-03-29T03:30+02:00")
    }

    @Test
    fun `an alarm in the repeated hour rings in the first pass only`() {
        val alarm = alarm("02:30", EVERY_DAY_BIT)
        assertNext("2026-10-25T02:30+02:00", alarm, "2026-10-24T02:30+02:00")
        assertNext("2026-10-26T02:30+01:00", alarm, "2026-10-25T02:30+02:00")
        assertNext("2026-10-26T02:30+01:00", alarm, "2026-10-25T02:10+01:00")
    }

    @Test
    fun `an alarm at midnight rings on its day where midnight does not exist`() {
        val santiago = ZoneId.of("America/Santiago")
        val alarm = alarm("00:00", SUNDAY_BIT)
        assertNext("2026-09-06T01:00-03:00", alarm, "2026-09-05T23:59-04:00", santiago)
        assertNext("2026-09-13T00:00-03:00", alarm, "2026-09-06T01:00-03:00", santiago)
    }

    @Test
    fun `half hour changes and skipped days`() {
        assertNext(
            "2026-10-04T02:45+11:00",
            alarm("02:15", EVERY_DAY_BIT),
            "2026-10-04T01:00+10:30",
            ZoneId.of("Australia/Lord_Howe"),
        )
        // Samoa had no 30 December 2011. The alarm of that day may be late but not lost.
        assertNext(
            "2011-12-31T07:00+14:00",
            alarm("07:00", FRIDAY_BIT),
            "2011-12-31T00:01+14:00",
            ZoneId.of("Pacific/Apia"),
        )
    }

    @Test
    fun `year end, leap day and week boundary`() {
        val utc = ZoneId.of("UTC")
        assertNext("2027-01-01T00:00Z", alarm("00:00", FRIDAY_BIT), "2026-12-31T23:59Z", utc)
        assertNext("2028-02-29T07:00Z", alarm("07:00", EVERY_DAY_BIT), "2028-02-28T07:00Z", utc)
        assertNext("2028-03-01T07:00Z", alarm("07:00", WEDNESDAY_BIT), "2028-02-29T07:00Z", utc)
        assertNext("2026-06-08T07:00Z", alarm("07:00", MONDAY_BIT), "2026-06-07T23:59Z", utc)
        assertNext("2026-06-08T07:00Z", alarm("07:00", MONDAY_BIT), "2026-06-01T07:00Z", utc)
        assertNext(null, alarm("07:00", 0), "2026-06-01T07:00Z", utc)
    }

    @Test
    fun `invalid times of imported alarms do not stop the scheduling`() {
        assertNext("2026-06-02T01:00Z", alarm("25:00", MONDAY_BIT), "2026-06-01T07:00Z", ZoneId.of("UTC"))
    }

    @Test
    fun `a skipped day is left out in every time zone`() {
        val alarm = alarm("07:00", MONDAY_BIT).copy(skippedDay = LocalDate.parse("2026-06-01").toEpochDay())
        val zones = listOf("Europe/Berlin", "Asia/Tokyo", "Pacific/Pago_Pago", "Pacific/Kiritimati")
        zones.map(ZoneId::of).forEach { zone ->
            assertEquals(local("2026-06-08T07:00", zone), getNextRing(alarm, local("2026-06-01T06:55", zone), zone))
        }
    }

    @Test
    fun `a snooze and the schedule ring whichever comes first`() {
        val now = local("2026-06-01T07:01")
        val alarm = alarm("07:00", EVERY_DAY_BIT)
        val snooze = local("2026-06-01T07:11")
        assertEquals(snooze, getNextRing(alarm.copy(snoozedUntil = snooze), now, berlin))
        assertEquals(
            local("2026-06-02T07:00"),
            getNextRing(alarm.copy(snoozedUntil = local("2026-06-03T12:00")), now, berlin),
        )
        assertEquals(local("2026-06-02T07:00"), getNextRing(alarm.copy(snoozedUntil = now), now, berlin))
    }

    @Test
    fun `a new one-time alarm rings the next time its clock time comes up`() {
        fun set(time: String, now: Long) = alarm(time, 0).also { updateNonRecurringAlarmDay(it, now, berlin) }
        fun ring(time: String, now: Long) = getNextRing(set(time, now), now, berlin)

        val noon = local("2026-06-01T12:00:30")
        assertEquals(local("2026-06-01T12:01"), ring("12:01", noon))
        assertEquals(local("2026-06-02T12:00"), ring("12:00", noon))
        assertEquals(local("2027-01-01T06:00"), ring("06:00", local("2026-12-31T23:00")))

        // In spring, set before and after the skipped hour.
        assertEquals(millis("2026-03-29T03:30+02:00"), ring("02:30", millis("2026-03-29T01:50+01:00")))
        assertEquals(millis("2026-03-30T02:30+02:00"), ring("02:30", millis("2026-03-29T03:10+02:00")))
        // In autumn, set during the first pass, after it rang and during the second pass.
        assertEquals(millis("2026-10-25T02:30+02:00"), ring("02:30", millis("2026-10-25T02:10+02:00")))
        assertEquals(millis("2026-10-26T02:30+01:00"), ring("02:30", millis("2026-10-25T02:40+02:00")))
        assertEquals(millis("2026-10-25T02:30+01:00"), ring("02:30", millis("2026-10-25T02:10+01:00")))
    }

    @Test
    fun `a stored one-time alarm keeps its day`() {
        fun refreshed(days: Int, daysSinceSaved: Long, now: Long, snoozedUntil: Long = 0) =
            alarm("08:00", days).copy(snoozedUntil = snoozedUntil).also {
                refreshNonRecurringAlarm(it, daysSinceSaved, now, berlin)
            }

        val now = local("2026-12-31T07:00")
        assertEquals(TODAY_BIT, refreshed(TOMORROW_BIT, daysSinceSaved = 1, now).days)
        assertFalse(refreshed(TODAY_BIT, daysSinceSaved = 1, now).isEnabled)
        assertFalse(refreshed(TOMORROW_BIT, daysSinceSaved = 2, now).isEnabled)

        val snoozed = refreshed(TODAY_BIT, daysSinceSaved = 1, now, snoozedUntil = now + 1)
        assertTrue(snoozed.isEnabled)
        assertEquals("only the snooze is left", now + 1, getNextRing(snoozed, now, berlin))
        assertNull(getNextRing(snoozed, now + 1, berlin))
    }

    @Test
    fun `a one-time alarm rings the next time its clock time comes up after the date went back`() {
        // Set on Thursday 31 December in Tokyo for 08:00, then flown to Los Angeles, where it is Wednesday noon.
        val losAngeles = ZoneId.of("America/Los_Angeles")
        val now = local("2026-12-30T12:00", losAngeles)
        val alarm = alarm("08:00", TODAY_BIT)
        refreshNonRecurringAlarm(alarm, daysSinceSaved = -1, now, losAngeles)
        assertTrue(alarm.isEnabled)
        assertEquals(local("2026-12-31T08:00", losAngeles), getNextRing(alarm, now, losAngeles))

        // The clock was years ahead when the alarm was set.
        val far = alarm("08:00", TOMORROW_BIT)
        refreshNonRecurringAlarm(far, daysSinceSaved = -1500, now, losAngeles)
        assertEquals(local("2026-12-31T08:00", losAngeles), getNextRing(far, now, losAngeles))
    }

    @Test
    fun `a snooze takes as long as chosen whatever happens to the clock`() {
        val until = 10_000_000L
        val clockSetBack = TimerClock(elapsed = 700_000, wall = 5_000_000, bootCount = 3)
        assertEquals(5_300_000L, getSnoozeEnd(until, elapsedUntil = 1_000_000, bootCount = 3, clockSetBack))
        val endAfterReboot = getSnoozeEnd(until, elapsedUntil = 1_000_000, bootCount = 2, clockSetBack)
        assertEquals("after a reboot", until, endAfterReboot)
        assertEquals("rows of old versions", until, getSnoozeEnd(until, elapsedUntil = 0, bootCount = 0, clockSetBack))
        val drift = TimerClock(elapsed = 700_000, wall = 9_700_300, bootCount = 3)
        assertEquals("drift", until, getSnoozeEnd(until, elapsedUntil = 1_000_000, bootCount = 3, drift))
    }

    @Test
    fun `offsets of world clocks follow daylight saving time`() {
        val winter = millis("2026-01-15T12:00Z")
        val summer = millis("2026-07-15T12:00Z")
        fun title(zone: MyTimeZone, now: Long) = zone.withCurrentOffset(now).title

        val london = MyTimeZone(90, "GMT+00:00 London", "Europe/London")
        assertEquals("GMT+00:00 London", title(london, winter))
        assertEquals("GMT+01:00 London", title(london, summer))
        val stJohns = MyTimeZone(19, "GMT-03:30 St. John's", "America/St_Johns")
        assertEquals("GMT-03:30 St. John's", title(stJohns, winter))
        assertEquals("GMT-02:30 St. John's", title(stJohns, summer))
        getAllTimeZones().forEach {
            assertTrue(it.zoneName, it.zoneName in TimeZone.getAvailableIDs())
        }
    }

    /**
     * Follows random alarms through a year in every kind of time zone and compares each ring with [walkThroughYear],
     * which knows nothing but the offset of every single minute.
     */
    @Test
    fun `a year of random alarms rings like a clock that is read every minute`() {
        val random = Random(20260601)
        val zones = listOf(
            "UTC", "Europe/Berlin", "Europe/Dublin", "America/New_York", "America/Los_Angeles", "America/St_Johns",
            "America/Santiago", "America/Havana", "America/Nuuk", "Atlantic/Azores", "Africa/Cairo",
            "Africa/Casablanca",
            "Asia/Beirut", "Asia/Kathmandu", "Asia/Tokyo", "Asia/Gaza", "Australia/Lord_Howe", "Australia/Sydney",
            "Pacific/Auckland", "Pacific/Chatham", "Pacific/Kiritimati", "Pacific/Pago_Pago", "Antarctica/Troll",
        )
        zones.forEach { name ->
            val zone = ZoneId.of(name)
            val start = LocalDate.of(random.nextInt(2024, 2032), random.nextInt(1, 13), 1).atStartOfDay(zone)
            val startMillis = start.toInstant().toEpochMilli()
            // Every other alarm is at night, where the clocks are changed.
            val time = if (random.nextBoolean()) random.nextInt(4 * 60) else random.nextInt(24 * 60)
            val alarm = alarm("0:$time", random.nextInt(1, EVERY_DAY_BIT + 1))
            val all = walkThroughYear(TimeZone.getTimeZone(name), startMillis, time, alarm.days)

            var now = startMillis - 1
            val expected = all.keys.toMutableList()
            while (expected.isNotEmpty()) {
                if (random.nextInt(8) == 0 && expected.size > 1) {
                    alarm.skippedDay = all.getValue(expected.removeAt(0))
                }
                val next = expected.removeAt(0)
                // At any moment before the ring the answer has to be the same.
                listOf(now, random.nextLong(now, next), next - 1).forEach { moment ->
                    assertEquals("$name $start $time ${alarm.days}", next, getNextRing(alarm, moment, zone))
                }
                now = next
            }
        }
    }

    /** @return the rings and the epoch day each of them belongs to */
    private fun walkThroughYear(zone: TimeZone, start: Long, time: Int, days: Int): Map<Long, Long> {
        val rings = LinkedHashMap<Long, Long>()
        var lastDayRung = -1L
        var before = start / MINUTE - 1 + zone.getOffset(start - MINUTE) / MINUTE
        var skipped = LongRange.EMPTY
        repeat(365 * 24 * 60) { step ->
            val now = start + step * MINUTE
            val wall = now / MINUTE + zone.getOffset(now) / MINUTE
            if (wall > before + 1) skipped = before + 1..<wall
            before = wall

            // What the clock would show if it had not skipped anything.
            val unshifted = wall - (skipped.last - skipped.first + 1)
            listOfNotNull(wall, unshifted.takeIf { it in skipped }).forEach { shown ->
                val day = shown / (24 * 60)
                val weekday = (day + 3) % 7 // 1 January 1970 was a Thursday
                if (shown % (24 * 60) == time.toLong() && days shr weekday.toInt() and 1 == 1 && day > lastDayRung) {
                    lastDayRung = day
                    rings[now] = day
                }
            }
        }
        return rings
    }

    /** Compares every kind of alarm around every clock change of every zone with [ringMoment]. */
    @Test
    fun `alarms are right at every clock change on earth`() {
        ZoneId.getAvailableZoneIds().map(ZoneId::of).distinctBy { it.rules }.forEach { zone ->
            clockChanges(zone).forEach { change ->
                val millis = change.instant.toEpochMilli()
                val moments = listOf(-60 * MINUTE, -1, 0, 30 * MINUTE).map { millis + it }
                val alarms = alarmsAround(change)
                val expected = alarms.associateWith { alarm -> moments.map { nextRing(alarm, it, zone) } }
                val actual = alarms.associateWith { alarm -> moments.map { getNextRing(alarm, it, zone) } }
                assertEquals("$zone $change", expected, actual)
            }
        }
    }

    private fun clockChanges(zone: ZoneId): Sequence<ZoneOffsetTransition> {
        val end = Instant.parse("2030-01-01T00:00:00Z")
        return generateSequence(zone.rules.nextTransition(Instant.parse("2025-01-01T00:00:00Z"))) {
            zone.rules.nextTransition(it.instant)
        }.takeWhile { it.instant < end }
    }

    private fun alarmsAround(change: ZoneOffsetTransition): List<Alarm> {
        val day = change.dateTimeBefore.toLocalDate()
        val before = change.dateTimeBefore.toLocalTime().toSecondOfDay() / 60
        val after = change.dateTimeAfter.toLocalTime().toSecondOfDay() / 60
        val times = listOf(0, before - 1, before, before + 30, after).map { it.mod(24 * 60) }
        val days = listOf(EVERY_DAY_BIT, 1 shl day.dayOfWeek.value - 1, TODAY_BIT, TOMORROW_BIT)
        return times.flatMap { time -> days.map { alarm("0:$time", it) } }
            .flatMap { listOf(it, it.copy(skippedDay = day.toEpochDay())) }
    }

    private fun nextRing(alarm: Alarm, now: Long, zone: ZoneId): Long? {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return (-1L..14).map(today::plusDays).filter {
            when (alarm.days) {
                TODAY_BIT -> it == today
                TOMORROW_BIT -> it == today.plusDays(1)
                else -> alarm.days shr it.dayOfWeek.value - 1 and 1 == 1
            } && it.toEpochDay() != alarm.skippedDay
        }.map { ringMoment(it.atTime(alarm.timeInMinutes / 60, alarm.timeInMinutes % 60), zone) }
            .filter { it > now }
            .minOrNull()
    }

    /** Local times that a change skips or repeats have the offset before it. */
    private fun ringMoment(local: LocalDateTime, zone: ZoneId): Long {
        val change = zone.rules.getTransition(local)
        return local.toInstant(change?.offsetBefore ?: zone.rules.getOffset(local)).toEpochMilli()
    }

    @Test
    fun `an alarm rings on 1 January 1970, where a phone with an empty battery may start`() {
        assertNext("1970-01-01T07:00Z", alarm("07:00", EVERY_DAY_BIT), "1970-01-01T06:00Z", ZoneId.of("UTC"))
    }

    @Test
    fun `week days have the bits of Commons`() {
        val utc = ZoneId.of("UTC")
        val days = mapOf(THURSDAY_BIT to 4, FRIDAY_BIT to 5, SATURDAY_BIT to 6, SUNDAY_BIT to 7, MONDAY_BIT to 1)
        days.forEach { (bit, day) ->
            val next = getNextRing(alarm("07:00", bit), millis("2026-06-01T00:00Z"), utc)!!
            assertEquals(day, Instant.ofEpochMilli(next).atZone(utc).dayOfWeek.value)
        }
    }

    private companion object {
        const val MINUTE = 60_000L
    }
}
