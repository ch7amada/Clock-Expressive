package org.fossify.clock.extensions

import android.app.AlarmManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.RingtoneManager
import android.text.SpannableString
import android.text.style.RelativeSizeSpan
import android.widget.Toast
import androidx.core.app.AlarmManagerCompat
import org.fossify.clock.activities.SnoozeReminderActivity
import org.fossify.clock.activities.SplashActivity
import org.fossify.clock.databases.AppDatabase
import org.fossify.clock.helpers.ALARM_ID
import org.fossify.clock.helpers.AlarmController
import org.fossify.clock.helpers.Config
import org.fossify.clock.helpers.DBHelper
import org.fossify.clock.helpers.EDITED_TIME_ZONE_SEPARATOR
import org.fossify.clock.helpers.FORMAT_12H
import org.fossify.clock.helpers.FORMAT_24H
import org.fossify.clock.helpers.IS_SNOOZE
import org.fossify.clock.helpers.MyAnalogueTimeWidgetProvider
import org.fossify.clock.helpers.MyDigitalTimeWidgetProvider
import org.fossify.clock.helpers.NOTIFICATION_ID
import org.fossify.clock.helpers.OPEN_ALARMS_TAB_INTENT_ID
import org.fossify.clock.helpers.OPEN_STOPWATCH_TAB_INTENT_ID
import org.fossify.clock.helpers.OPEN_TAB
import org.fossify.clock.helpers.RING_AT
import org.fossify.clock.helpers.TAB_ALARM
import org.fossify.clock.helpers.TAB_STOPWATCH
import org.fossify.clock.helpers.TAB_TIMER
import org.fossify.clock.helpers.TIMER_ID
import org.fossify.clock.helpers.TODAY_BIT
import org.fossify.clock.helpers.TOMORROW_BIT
import org.fossify.clock.helpers.TimerHelper
import org.fossify.clock.helpers.UPCOMING_ALARM_INTENT_ID
import org.fossify.clock.helpers.UPCOMING_ALARM_NOTIFICATION_ID
import org.fossify.clock.helpers.formatTime
import org.fossify.clock.helpers.getAllTimeZones
import org.fossify.clock.helpers.getDefaultTimeZoneTitle
import org.fossify.clock.interfaces.TimerDao
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.MyTimeZone
import org.fossify.clock.models.Timer
import org.fossify.clock.models.TimerState
import org.fossify.clock.receivers.AlarmReceiver
import org.fossify.clock.receivers.HideTimerReceiver
import org.fossify.clock.receivers.SkipUpcomingAlarmReceiver
import org.fossify.clock.receivers.SnoozeAlarmReceiver
import org.fossify.clock.receivers.StopAlarmReceiver
import org.fossify.clock.receivers.UpcomingAlarmReceiver
import org.fossify.commons.extensions.formatMinutesToTimeString
import org.fossify.commons.extensions.formatSecondsToTimeString
import org.fossify.commons.extensions.getDefaultAlarmSound
import org.fossify.commons.extensions.isAutoTheme
import org.fossify.commons.extensions.isSystemInDarkMode
import org.fossify.commons.extensions.notificationManager
import org.fossify.commons.extensions.rotateLeft
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.toInt
import org.fossify.commons.helpers.FRIDAY_BIT
import org.fossify.commons.helpers.MINUTE_SECONDS
import org.fossify.commons.helpers.MONDAY_BIT
import org.fossify.commons.helpers.SATURDAY_BIT
import org.fossify.commons.helpers.SUNDAY_BIT
import org.fossify.commons.helpers.THURSDAY_BIT
import org.fossify.commons.helpers.TUESDAY_BIT
import org.fossify.commons.helpers.WEDNESDAY_BIT
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import kotlin.math.ceil
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes

val Context.config: Config
    get() = Config.newInstance(applicationContext)

val Context.dbHelper: DBHelper
    get() = DBHelper.newInstance(applicationContext)

val Context.timerDb: TimerDao
    get() = AppDatabase.getInstance(applicationContext).TimerDao()

val Context.timerHelper: TimerHelper
    get() = TimerHelper(this)

val Context.alarmManager: AlarmManager
    get() = getSystemService(Context.ALARM_SERVICE) as AlarmManager

val Context.alarmController: AlarmController
    get() = AlarmController.getInstance(applicationContext)

fun Context.getFormattedDate(calendar: Calendar): String {
    val dayOfWeek = (calendar.get(Calendar.DAY_OF_WEEK) + 5) % 7 // make sure index 0 means monday
    val dayOfMonth = calendar.get(Calendar.DAY_OF_MONTH)
    val month = calendar.get(Calendar.MONTH)

    val dayString = resources.getStringArray(org.fossify.commons.R.array.week_days_short)[dayOfWeek]
    val monthString = resources.getStringArray(org.fossify.commons.R.array.months)[month]
    return "$dayString, $dayOfMonth $monthString"
}

fun Context.getEditedTimeZonesMap(): HashMap<Int, String> {
    val editedTimeZoneTitles = config.editedTimeZoneTitles
    val editedTitlesMap = HashMap<Int, String>(editedTimeZoneTitles.size)
    editedTimeZoneTitles.forEach { entry ->
        val sepIndex = entry.indexOf(EDITED_TIME_ZONE_SEPARATOR)
        if (sepIndex > 0) {
            entry.substring(0, sepIndex).toIntOrNull()?.let { id ->
                editedTitlesMap[id] = entry.substring(sepIndex + EDITED_TIME_ZONE_SEPARATOR.length)
            }
        }
    }
    return editedTitlesMap
}

fun Context.getAllTimeZonesModified(): ArrayList<MyTimeZone> {
    val timeZones = getAllTimeZones()
    val editedTitlesMap = getEditedTimeZonesMap()
    timeZones.forEach {
        it.title = editedTitlesMap[it.id] ?: it.title.substring(it.title.indexOf(' ')).trim()
    }
    return timeZones
}

fun Context.getSelectedTimeZones(ids: Set<String>): List<MyTimeZone> {
    if (ids.isEmpty()) return emptyList()
    val editedTitlesMap = getEditedTimeZonesMap()
    val selected = ArrayList<MyTimeZone>(ids.size)
    getAllTimeZones().forEach { zone ->
        if (zone.id.toString() in ids) {
            zone.title = editedTitlesMap[zone.id] ?: zone.title.substring(zone.title.indexOf(' ')).trim()
            selected.add(zone)
        }
    }
    return selected
}

fun Context.getModifiedTimeZoneTitle(id: Int): String {
    return getAllTimeZonesModified()
        .firstOrNull { it.id == id }?.title ?: getDefaultTimeZoneTitle(id)
}

fun Context.createNewAlarm(timeInMinutes: Int, weekDays: Int): Alarm {
    val defaultAlarmSound = getDefaultAlarmSound(RingtoneManager.TYPE_ALARM)
    return Alarm(
        id = 0,
        timeInMinutes = timeInMinutes,
        days = weekDays,
        isEnabled = false,
        vibrate = false,
        soundTitle = defaultAlarmSound.title,
        soundUri = defaultAlarmSound.uri,
        label = ""
    )
}

fun Context.createNewTimer(): Timer {
    return Timer(
        id = null,
        seconds = config.timerSeconds,
        state = TimerState.Idle,
        vibrate = config.timerVibrate,
        soundUri = config.timerSoundUri,
        soundTitle = config.timerSoundTitle,
        label = config.timerLabel ?: "",
        createdAt = System.currentTimeMillis(),
        channelId = config.timerChannelId,
    )
}

internal fun Context.createRemainingTimeToast(triggerInMillis: Long): Toast {
    val totalSeconds = triggerInMillis.milliseconds.inWholeSeconds.toInt()
    val remainingTime = if (totalSeconds >= MINUTE_SECONDS) {
        val roundedMinutes = ceil(totalSeconds / MINUTE_SECONDS.toFloat()).toInt()
        formatMinutesToTimeString(roundedMinutes)
    } else {
        formatSecondsToTimeString(totalSeconds)
    }

    return Toast.makeText(
        this,
        getString(org.fossify.commons.R.string.time_remaining, remainingTime),
        Toast.LENGTH_LONG,
    )
}

/**
 * Up to Android 12L the user can take the permission for exact alarms away. The system may then be up to an hour late,
 * but it still wakes the app.
 */
private fun Context.scheduleExactly(triggerTimeMillis: Long, intent: PendingIntent, setExact: () -> Unit) {
    try {
        try {
            setExact()
        } catch (_: SecurityException) {
            AlarmManagerCompat.setAndAllowWhileIdle(
                alarmManager,
                AlarmManager.RTC_WAKEUP,
                triggerTimeMillis,
                intent,
            )
        }
    } catch (e: Exception) {
        showErrorToast(e)
    }
}

fun Context.setupAlarmClockOnly(
    alarm: Alarm,
    triggerTimeMillis: Long,
    openAlarmTabIntent: PendingIntent = getOpenAlarmTabIntent(),
) {
    val intent = getAlarmIntent(alarm.id, isSnooze = triggerTimeMillis == alarm.snoozedUntil)!!
    scheduleExactly(triggerTimeMillis, intent) {
        AlarmManagerCompat.setAlarmClock(alarmManager, triggerTimeMillis, openAlarmTabIntent, intent)
    }
}

/** Shows a notification to allow dismissing the alarm 10 minutes before it actually triggers. */
fun Context.setupUpcomingAlarm(alarm: Alarm, triggerTimeMillis: Long) {
    val now = System.currentTimeMillis()
    val dismissalTriggerTime = if (triggerTimeMillis - now < UPCOMING_NOTICE_MS) {
        now + UPCOMING_IMMEDIATE_DELAY_MS
    } else {
        hideNotification(UPCOMING_ALARM_NOTIFICATION_ID) // may show an alarm that is not the next one any more
        triggerTimeMillis - UPCOMING_NOTICE_MS
    }

    val intent = getUpcomingAlarmPendingIntent(alarm)
    scheduleExactly(dismissalTriggerTime, intent) {
        AlarmManagerCompat.setExactAndAllowWhileIdle(
            alarmManager,
            AlarmManager.RTC_WAKEUP,
            dismissalTriggerTime,
            intent,
        )
    }
}

fun Context.cancelUpcomingAlarm() {
    hideNotification(UPCOMING_ALARM_NOTIFICATION_ID)
    val intent = Intent(this, UpcomingAlarmReceiver::class.java)
    val pendingIntent = PendingIntent.getBroadcast(
        this,
        UPCOMING_ALARM_INTENT_ID,
        intent,
        PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
    )
    if (pendingIntent != null) {
        alarmManager.cancel(pendingIntent)
        pendingIntent.cancel()
    }
}

fun Context.getUpcomingAlarmPendingIntent(alarm: Alarm): PendingIntent {
    val intent = Intent(this, UpcomingAlarmReceiver::class.java).apply {
        putExtra(ALARM_ID, alarm.id)
    }

    return PendingIntent.getBroadcast(
        this,
        UPCOMING_ALARM_INTENT_ID,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

fun Context.getOpenAlarmTabIntent(): PendingIntent {
    val intent = Intent(this, SplashActivity::class.java)
    intent.putExtra(OPEN_TAB, TAB_ALARM)
    return PendingIntent.getActivity(
        this,
        OPEN_ALARMS_TAB_INTENT_ID,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

fun Context.getOpenTimerTabIntent(timerId: Int): PendingIntent {
    val intent = Intent(this, SplashActivity::class.java)
    intent.putExtra(OPEN_TAB, TAB_TIMER)
    intent.putExtra(TIMER_ID, timerId)
    return PendingIntent.getActivity(
        this,
        timerId,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

fun Context.getOpenStopwatchTabIntent(): PendingIntent {
    val intent = Intent(this, SplashActivity::class.java)
    intent.putExtra(OPEN_TAB, TAB_STOPWATCH)
    return PendingIntent.getActivity(
        this,
        OPEN_STOPWATCH_TAB_INTENT_ID,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

private fun Context.getAlarmIntent(
    alarmId: Int,
    isSnooze: Boolean = false,
    flag: Int = PendingIntent.FLAG_UPDATE_CURRENT,
): PendingIntent? {
    val intent = Intent(this, AlarmReceiver::class.java)
        .putExtra(ALARM_ID, alarmId)
        .putExtra(IS_SNOOZE, isSnooze)
    return PendingIntent.getBroadcast(this, alarmId, intent, flag or PendingIntent.FLAG_IMMUTABLE)
}

/** AlarmManager keeps the intent of what it holds. Without one there is nothing to cancel, for example after a boot. */
fun Context.cancelAlarmClockOnly(alarm: Alarm) {
    getAlarmIntent(alarm.id, flag = PendingIntent.FLAG_NO_CREATE)?.let(alarmManager::cancel)
}

fun Context.hideNotification(id: Int) {
    notificationManager.cancel(id)
}

fun Context.hideTimerNotification(timerId: Int) = hideNotification(timerId)

fun Context.updateWidgets() {
    updateDigitalWidgets()
    updateAnalogueWidgets()
}

fun Context.updateDigitalWidgets() {
    val component = ComponentName(applicationContext, MyDigitalTimeWidgetProvider::class.java)
    val widgetIds = AppWidgetManager.getInstance(applicationContext)
        ?.getAppWidgetIds(component) ?: return

    if (widgetIds.isNotEmpty()) {
        Intent(applicationContext, MyDigitalTimeWidgetProvider::class.java).apply {
            action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, widgetIds)
            sendBroadcast(this)
        }
    }
}

fun Context.updateAnalogueWidgets() {
    val component = ComponentName(applicationContext, MyAnalogueTimeWidgetProvider::class.java)
    val widgetIds = AppWidgetManager.getInstance(applicationContext)
        ?.getAppWidgetIds(component) ?: return

    if (widgetIds.isNotEmpty()) {
        Intent(applicationContext, MyAnalogueTimeWidgetProvider::class.java).apply {
            action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, widgetIds)
            sendBroadcast(this)
        }
    }
}

fun Context.getFormattedTime(
    passedSeconds: Int,
    showSeconds: Boolean,
    makeAmPmSmaller: Boolean,
): SpannableString {
    val use24HourFormat = config.use24HourFormat
    val hours = (passedSeconds / 3600) % 24
    val minutes = (passedSeconds / 60) % 60
    val seconds = passedSeconds % 60

    return if (use24HourFormat) {
        val formattedTime = formatTime(
            showSeconds = showSeconds,
            use24HourFormat = true,
            hours = hours,
            minutes = minutes,
            seconds = seconds
        )
        SpannableString(formattedTime)
    } else {
        val formattedTime = formatTo12HourFormat(
            showSeconds = showSeconds,
            hours = hours,
            minutes = minutes,
            seconds = seconds
        )
        val spannableTime = SpannableString(formattedTime)
        val amPmMultiplier = if (makeAmPmSmaller) 0.4f else 1f
        spannableTime.setSpan(
            RelativeSizeSpan(amPmMultiplier),
            spannableTime.length - 3,
            spannableTime.length,
            0
        )
        spannableTime
    }
}

fun Context.formatTo12HourFormat(
    showSeconds: Boolean,
    hours: Int,
    minutes: Int,
    seconds: Int,
): String {
    val appendable = getString(
        if (hours >= 12) {
            org.fossify.commons.R.string.p_m
        } else {
            org.fossify.commons.R.string.a_m
        }
    )
    val newHours = if (hours == 0 || hours == 12) 12 else hours % 12
    return "${formatTime(showSeconds, false, newHours, minutes, seconds)} $appendable"
}

private const val UPCOMING_IMMEDIATE_DELAY_MS = 500L
internal val UPCOMING_NOTICE_MS = 10.minutes.inWholeMilliseconds
private const val DAY_OF_WEEK_MONDAY_OFFSET = 5
private const val DAYS_IN_WEEK = 7

fun Context.formatAlarmTriggerTime(triggerTimeMillis: Long): String {
    val calendar = Calendar.getInstance().apply { timeInMillis = triggerTimeMillis }
    val dayOfWeekIndex = (calendar.get(Calendar.DAY_OF_WEEK) + DAY_OF_WEEK_MONDAY_OFFSET) % DAYS_IN_WEEK
    val dayOfWeek = resources.getStringArray(org.fossify.commons.R.array.week_days_short)[dayOfWeekIndex]
    val pattern = if (config.use24HourFormat) FORMAT_24H else FORMAT_12H
    val formattedTime = SimpleDateFormat(pattern, Locale.getDefault()).format(calendar.time)
    return "$dayOfWeek $formattedTime"
}

fun Context.getClosestEnabledAlarmStringSync(): String {
    val closest = alarmController.getNextScheduledAlarm() ?: return ""
    return formatAlarmTriggerTime(closest.triggerTimeMillis)
}

fun Context.syncCommonsAutoThemeColors() {
    if (!isAutoTheme()) return
    val isDark = isSystemInDarkMode()
    val textColor = getColor(
        if (isDark) {
            org.fossify.commons.R.color.theme_dark_text_color
        } else {
            org.fossify.commons.R.color.theme_light_text_color
        },
    )
    val backgroundColor = getColor(
        if (isDark) {
            org.fossify.commons.R.color.theme_dark_background_color
        } else {
            org.fossify.commons.R.color.theme_light_background_color
        },
    )
    val cfg = config
    if (cfg.textColor != textColor) cfg.textColor = textColor
    if (cfg.backgroundColor != backgroundColor) cfg.backgroundColor = backgroundColor
}

fun Context.getHideTimerPendingIntent(timerId: Int): PendingIntent {
    val intent = Intent(this, HideTimerReceiver::class.java)
    intent.putExtra(TIMER_ID, timerId)
    return PendingIntent.getBroadcast(
        this,
        timerId,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

fun Context.getStopAlarmPendingIntent(alarm: Alarm): PendingIntent {
    val intent = Intent(this, StopAlarmReceiver::class.java).apply {
        putExtra(ALARM_ID, alarm.id)
    }
    return PendingIntent.getBroadcast(
        this,
        alarm.id,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

/** With [ringAt] it only skips the ring at that moment, so that tapping late or twice cannot skip another one. */
fun Context.getSkipUpcomingAlarmPendingIntent(alarmId: Int, notificationId: Int, ringAt: Long = 0): PendingIntent {
    val intent = Intent(this, SkipUpcomingAlarmReceiver::class.java).apply {
        putExtra(ALARM_ID, alarmId)
        putExtra(NOTIFICATION_ID, notificationId)
        putExtra(RING_AT, ringAt)
    }
    return PendingIntent.getBroadcast(
        this,
        alarmId,
        intent,
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

fun Context.getSnoozePendingIntent(alarm: Alarm): PendingIntent {
    val useSameSnooze = config.useSameSnooze
    val snoozeClass = if (useSameSnooze) SnoozeAlarmReceiver::class.java else SnoozeReminderActivity::class.java
    val intent = Intent(this, snoozeClass).setAction("Snooze").putExtra(ALARM_ID, alarm.id)
    val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    return if (useSameSnooze) {
        PendingIntent.getBroadcast(this, alarm.id, intent, flags)
    } else {
        PendingIntent.getActivity(this, alarm.id, intent, flags)
    }
}

fun Context.checkAlarmsWithDeletedSoundUri(uri: String) {
    val defaultAlarmSound = getDefaultAlarmSound(RingtoneManager.TYPE_ALARM)
    alarmController.resetDeletedSoundUri(uri, defaultAlarmSound.title, defaultAlarmSound.uri)
}

fun Context.rotateWeekdays(days: List<Int>) = days.rotateLeft(config.firstDayOfWeek - 1)

fun Context.firstDayOrder(bitMask: Int): Int {
    if (bitMask == TODAY_BIT) return -2
    if (bitMask == TOMORROW_BIT) return -1

    val dayBits = rotateWeekdays(
        arrayListOf(
            MONDAY_BIT,
            TUESDAY_BIT,
            WEDNESDAY_BIT,
            THURSDAY_BIT,
            FRIDAY_BIT,
            SATURDAY_BIT,
            SUNDAY_BIT
        )
    )

    dayBits.forEachIndexed { i, bit ->
        if (bitMask and bit != 0) {
            return i
        }
    }

    return bitMask
}
