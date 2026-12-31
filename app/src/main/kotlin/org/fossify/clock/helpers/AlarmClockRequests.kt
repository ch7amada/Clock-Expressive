package org.fossify.clock.helpers

import android.provider.AlarmClock
import androidx.core.os.bundleOf
import org.fossify.clock.models.Alarm
import java.util.Calendar

private const val NOON = 12
private const val DAY_HOURS = 24
private const val HOUR_MINUTES = 60

/**
 * Extras of an [AlarmClock] intent. They come from other apps, so each of them can be missing, out of range, of
 * another type or impossible to read at all, which all mean that it was not given.
 */
internal class RequestExtras(private val read: (key: String) -> Any?) {
    val timeOfDay
        get() = hour?.let { hour ->
            if (isGiven(AlarmClock.EXTRA_MINUTES)) minutes?.let { hour * HOUR_MINUTES + it } else hour * HOUR_MINUTES
        }
    val hour get() = get<Int>(AlarmClock.EXTRA_HOUR)?.takeIf { it in 0 until DAY_HOURS }
    val minutes get() = get<Int>(AlarmClock.EXTRA_MINUTES)?.takeIf { it in 0 until HOUR_MINUTES }
    val isPm get() = get<Boolean>(AlarmClock.EXTRA_IS_PM)
    val message get() = get<CharSequence>(AlarmClock.EXTRA_MESSAGE)?.toString()?.trim()?.take(MAX_TEXT_LENGTH)
    val ringtone
        get() = get<String>(AlarmClock.EXTRA_RINGTONE)?.takeIf { it.isNotBlank() && it.length <= MAX_TEXT_LENGTH }
    val vibrate get() = get<Boolean>(AlarmClock.EXTRA_VIBRATE)
    val skipUi get() = get<Boolean>(AlarmClock.EXTRA_SKIP_UI) ?: false
    val searchMode get() = get<String>(AlarmClock.EXTRA_ALARM_SEARCH_MODE)
    val timerSeconds get() = get<Int>(AlarmClock.EXTRA_LENGTH)?.takeIf { it in 1..MAX_TIMER_SECONDS }
    val snoozeMinutes
        get() = get<Int>(AlarmClock.EXTRA_ALARM_SNOOZE_DURATION)?.takeIf { it in 1..MAX_SNOOZE_MINUTES }

    private val calendarDays
        get() = when (val days = get<Any>(AlarmClock.EXTRA_DAYS)) {
            is Iterable<*> -> days.filterIsInstance<Int>()
            is IntArray -> days.asIterable()
            else -> emptyList()
        }.filterTo(sortedSetOf()) { it in Calendar.SUNDAY..Calendar.SATURDAY }

    /** The days an alarm repeats on, 0 for a one-time alarm. */
    val days get() = calendarDays.fold(0) { bits, day -> bits or getBitForCalendarDay(day) }

    /** Only what was understood. A request that still needs the user must not go on without them afterwards. */
    fun toBundle() = bundleOf(
        AlarmClock.EXTRA_HOUR to hour,
        AlarmClock.EXTRA_MINUTES to minutes,
        AlarmClock.EXTRA_IS_PM to isPm,
        AlarmClock.EXTRA_MESSAGE to message,
        AlarmClock.EXTRA_RINGTONE to ringtone,
        AlarmClock.EXTRA_VIBRATE to vibrate,
        AlarmClock.EXTRA_DAYS to calendarDays.toIntArray(),
        AlarmClock.EXTRA_LENGTH to timerSeconds,
        AlarmClock.EXTRA_SKIP_UI to (skipUi && (timeOfDay != null || timerSeconds != null)),
        AlarmClock.EXTRA_ALARM_SEARCH_MODE to searchMode?.take(MAX_TEXT_LENGTH),
        AlarmClock.EXTRA_ALARM_SNOOZE_DURATION to snoozeMinutes,
    )

    private fun isGiven(key: String) = get<Any>(key) != null

    private inline fun <reified T> get(key: String): T? = try {
        read(key) as? T
    } catch (@Suppress("SwallowedException", "TooGenericExceptionCaught") _: RuntimeException) {
        null
    }
}

/**
 * An alarm that already is what [extras] ask for, so that turning it on is enough. What was not asked for may differ.
 * Turning on a snoozed alarm would lose its next ring, and a one-time alarm in [ringing] turns itself off afterwards.
 */
internal fun findSameAlarm(
    alarms: List<Alarm>,
    extras: RequestExtras,
    soundUri: String?,
    ringing: List<Alarm>,
): Alarm? {
    val days = extras.days
    val same = alarms.filter { alarm ->
        val canBeUsed = alarm.snoozedUntil == 0L && (alarm.isRecurring() || ringing.none { it.id == alarm.id })
        val sameDays = if (days > 0) alarm.days == days else !alarm.isRecurring()
        canBeUsed && sameDays && alarm.timeInMinutes == extras.timeOfDay && alarm.hasSettings(extras, soundUri)
    }
    return same.firstOrNull { it.isEnabled } ?: same.firstOrNull()
}

private fun Alarm.hasSettings(extras: RequestExtras, soundUri: String?) =
    label == (extras.message ?: label) &&
        vibrate == (extras.vibrate ?: vibrate) &&
        this.soundUri == (soundUri ?: this.soundUri)

/** What to do with [alarms]: dismiss all of them, or if it is not [certain] let the user pick one. */
internal data class AlarmsToDismiss(val alarms: List<Alarm>, val certain: Boolean)

/**
 * @param active the alarms that are turned on or ringing
 * @param ringing what can be heard now
 * @param nextIds the alarms that ring next, empty if that is unknown, for example because one of them was skipped
 */
internal fun findAlarmsToDismiss(
    active: List<Alarm>,
    extras: RequestExtras,
    ringing: Alarm?,
    nextIds: Set<Int>,
): AlarmsToDismiss {
    val heard = ringing?.let(::listOf)
    val found = when (extras.searchMode) {
        null -> heard ?: active
        AlarmClock.ALARM_SEARCH_MODE_ALL -> return AlarmsToDismiss(active, certain = true)
        AlarmClock.ALARM_SEARCH_MODE_NEXT -> heard ?: active.filter { it.id in nextIds }.ifEmpty { null }
        AlarmClock.ALARM_SEARCH_MODE_TIME -> findByTime(active, extras.hour, extras.minutes, extras.isPm)
        AlarmClock.ALARM_SEARCH_MODE_LABEL -> findByLabel(active, extras.message)
        else -> null
    }
    // Null if not enough was said to choose for the user.
    return AlarmsToDismiss(found ?: active, certain = found?.size == 1)
}

private fun findByLabel(alarms: List<Alarm>, text: String?) =
    if (text.isNullOrEmpty()) null else alarms.filter { it.label.contains(text, ignoreCase = true) }

private fun findByTime(alarms: List<Alarm>, hour: Int?, minutes: Int?, isPm: Boolean?) =
    if (hour == null && minutes == null && isPm == null) null else alarms.filter { it.isAt(hour, minutes, isPm) }

/** Without [isPm] an [hour] up to 12 can mean both halves of the day. Whatever is null matches everything. */
private fun Alarm.isAt(hour: Int?, minutes: Int?, isPm: Boolean?): Boolean {
    val alarmHour = timeInMinutes / HOUR_MINUTES
    val sameHour = when {
        hour == null -> true
        hour in 1..NOON -> alarmHour % NOON == hour % NOON
        else -> alarmHour == hour
    }
    // An hour above 12 leaves nothing open, even if it contradicts.
    val sameHalf = isPm == null || (hour != null && hour > NOON) || alarmHour >= NOON == isPm
    return sameHour && sameHalf && (minutes == null || timeInMinutes % HOUR_MINUTES == minutes)
}
