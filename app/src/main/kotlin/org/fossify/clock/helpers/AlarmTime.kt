package org.fossify.clock.helpers

import org.fossify.clock.extensions.isBitSet
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.TimerClock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.temporal.ChronoField
import kotlin.math.abs

private const val DAYS_IN_WEEK = 7L
private const val MAX_CLOCK_DRIFT = 1000L // small enough to ignore, so that it causes no writes

/** How long after its time an alarm still rings if nothing has made it ring yet. */
internal const val MAX_RING_DELAY = 60_000L

/** Whether a repeating alarm includes [day], or a one-time alarm is meant for it. */
private fun Alarm.isOn(day: LocalDate, today: LocalDate) = when (days) {
    TODAY_BIT -> day == today
    TOMORROW_BIT -> day == today.plusDays(1)
    else -> days > 0 && days.isBitSet(day.dayOfWeek.value - 1)
}

/**
 * There is exactly one moment per day. In the hour that is skipped in spring it is later by the length of the gap, and
 * of the hour that is repeated in autumn it is in the first one.
 */
private fun Alarm.ringTimeOn(day: LocalDate, zone: ZoneId): ZonedDateTime =
    day.atStartOfDay().plusMinutes(timeInMinutes.toLong()).atZone(zone)

private fun ZonedDateTime.toEpochMilli() = toInstant().toEpochMilli()

private fun dateAt(millis: Long, zone: ZoneId) = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

/** The day [alarm] rings on next, apart from a snooze. */
internal fun getNextRingDay(alarm: Alarm, nowMillis: Long, zone: ZoneId): LocalDate? {
    val today = dateAt(nowMillis, zone)
    // If the clock is corrected a little right after a ring, that is ahead again, but must not come twice.
    val after = if (alarm.rangAt - nowMillis in 1..MAX_RING_DELAY) alarm.rangAt else nowMillis
    // Starts yesterday for zones that skip a whole day, and spans two weeks as one ring may be skipped.
    return (-1..2 * DAYS_IN_WEEK).asSequence().map(today::plusDays).firstOrNull { day ->
        alarm.isOn(day, today) &&
            (alarm.skippedDay == 0L || day.toEpochDay() != alarm.skippedDay) &&
            alarm.ringTimeOn(day, zone).toEpochMilli() > after
    }
}

/** The moment [alarm] rings next, whichever comes first of a pending snooze and its schedule. */
internal fun getNextRing(alarm: Alarm, nowMillis: Long, zone: ZoneId): Long? {
    val scheduled = getNextRingDay(alarm, nowMillis, zone)?.let { alarm.ringTimeOn(it, zone).toEpochMilli() }
    val snoozed = alarm.snoozedUntil.takeIf { it > nowMillis }
    return listOfNotNull(scheduled, snoozed).minOrNull()
}

/**
 * Since when a ring of [alarm] is due that nobody has dealt with. A repeating alarm only leaves snoozes behind.
 *
 * @param savedOn epoch day of the row, which gives a one-time alarm that [refreshNonRecurringAlarm] has turned off
 * its date
 */
internal fun getOverdueSince(alarm: Alarm, savedOn: Long, nowMillis: Long, zone: ZoneId): Long? {
    if (alarm.snoozedUntil in 1..nowMillis) return alarm.snoozedUntil
    if (alarm.isEnabled && (alarm.isRecurring() || getNextRing(alarm, nowMillis, zone) != null)) return null
    val savedDay = if (alarm.isEnabled) dateAt(nowMillis, zone) else LocalDate.ofEpochDay(savedOn)
    val ring = alarm.ringTimeOn(savedDay.plusDays(if (alarm.isTomorrow()) 1 else 0), zone).toEpochMilli()
    // It may have rung later, for example after a snooze past midnight, and was cut off then.
    return minOf(maxOf(alarm.rangAt, ring.takeIf { it <= nowMillis } ?: 0), nowMillis)
}

/**
 * [TODAY_BIT] and [TOMORROW_BIT] are relative to the day they were saved on. Translates them to the current day
 * and turns off alarms whose day has already passed, e.g. because the phone was off, unless a snooze is pending.
 */
fun refreshNonRecurringAlarm(
    alarm: Alarm,
    daysSinceSaved: Long,
    nowMillis: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
) {
    if (!alarm.isEnabled || alarm.isRecurring() || daysSinceSaved == 0L) return
    val snoozedUntil = alarm.snoozedUntil
    val rangAt = alarm.rangAt
    val hasOnlySnooze = alarm.skippedDay != 0L
    when {
        daysSinceSaved < 0 && !hasOnlySnooze -> {
            // The date went back, by travelling or by hand. The day it was meant for may be far away, so ring earlier.
            updateNonRecurringAlarmDay(alarm, nowMillis, zone)
            if (snoozedUntil != 0L) alarm.snoozedUntil = snoozedUntil
            alarm.rangAt = rangAt
        }

        alarm.isTomorrow() && daysSinceSaved == 1L -> alarm.days = TODAY_BIT

        snoozedUntil > nowMillis || daysSinceSaved < 0 -> alarm.keepOnlySnooze(nowMillis, zone)
        else -> alarm.isEnabled = false
    }
}

/** For a one-time alarm whose day is over. */
internal fun Alarm.keepOnlySnooze(nowMillis: Long, zone: ZoneId) {
    isEnabled = true
    days = TODAY_BIT
    skippedDay = dateAt(nowMillis, zone).toEpochDay()
}

/** Starts the schedule of [alarm] anew, whatever happened to it before. A one-time alarm gets the next possible day. */
fun updateNonRecurringAlarmDay(
    alarm: Alarm,
    nowMillis: Long = System.currentTimeMillis(),
    zone: ZoneId = ZoneId.systemDefault(),
) {
    val now = Instant.ofEpochMilli(nowMillis).atZone(zone)
    val today = now.toLocalDate()
    val isAhead = alarm.timeInMinutes > now.get(ChronoField.MINUTE_OF_DAY)
    alarm.snoozedUntil = 0
    alarm.skippedDay = 0
    alarm.rangAt = 0
    if (!alarm.isRecurring()) alarm.days = if (isAhead) TODAY_BIT else TOMORROW_BIT

    val ring = alarm.ringTimeOn(today, zone)
    if (alarm.isEnabled && isAhead && alarm.isOn(today, today) && ring.toEpochMilli() <= nowMillis) {
        // Set while an hour is repeated in autumn, for a time that is only ahead in its second pass.
        alarm.snoozedUntil = ring.withLaterOffsetAtOverlap().toEpochMilli()
    }
}

/**
 * A snooze ends after the chosen time also if the wall clock is changed meanwhile. [until] is its end on that clock,
 * [elapsedUntil] on the monotonic clock of boot [bootCount].
 */
internal fun getSnoozeEnd(until: Long, elapsedUntil: Long, bootCount: Int, clock: TimerClock): Long {
    if (bootCount != clock.bootCount) return until
    val real = clock.wall + elapsedUntil - clock.elapsed
    return if (abs(real - until) < MAX_CLOCK_DRIFT) until else real
}
