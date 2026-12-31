package org.fossify.clock.helpers

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.media.RingtoneManager
import androidx.core.content.edit
import kotlinx.serialization.json.Json
import org.fossify.clock.extensions.gson.gson
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.ObfuscatedAlarm
import org.fossify.clock.models.ObfuscatedTimer
import org.fossify.clock.models.StopwatchData
import org.fossify.clock.models.Timer
import org.fossify.commons.extensions.getDefaultAlarmSound
import org.fossify.commons.extensions.getDefaultAlarmTitle
import org.fossify.commons.extensions.isCredentialStorageAvailable
import org.fossify.commons.helpers.BaseConfig
import org.fossify.commons.helpers.PREFS_KEY
import org.fossify.commons.helpers.SORT_DESCENDING

class Config(context: Context) : BaseConfig(context) {
    companion object {
        private const val APPEARANCE_PREFS = "clock_appearance"
        private const val THEME_MODE = "theme_mode"
        private const val COLOR_PALETTE = "color_palette"

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var instance: Config? = null

        fun newInstance(context: Context): Config {
            val appContext = context.applicationContext
            // Until the phone is unlocked, this reads a copy.
            if (!appContext.isCredentialStorageAvailable) return Config(appContext)
            return instance ?: synchronized(this) {
                instance ?: Config(appContext).also { instance = it }
            }
        }
    }

    /** For alarms that ring after a restart, before the phone is unlocked. */
    fun copyForLockedPhone() = context.copySettingsForLockedPhone(PREFS_KEY, APPEARANCE_PREFS)

    private val appearancePrefs by lazy {
        context.getSharedPreferences(APPEARANCE_PREFS, Context.MODE_PRIVATE)
    }

    var themeMode: ClockThemeMode
        get() = appearancePrefs.getString(THEME_MODE, null).let { stored ->
            ClockThemeMode.entries.firstOrNull { it.name == stored } ?: ClockThemeMode.System
        }
        set(mode) = appearancePrefs.edit { putString(THEME_MODE, mode.name) }

    var colorPalette: ClockPalette
        get() = appearancePrefs.getString(COLOR_PALETTE, null).let { stored ->
            ClockPalette.entries.firstOrNull { it.name == stored } ?: ClockPalette.System
        }
        set(palette) = appearancePrefs.edit { putString(COLOR_PALETTE, palette.name) }

    val appearance: ClockAppearance
        get() = ClockAppearance(themeMode, colorPalette)

    fun observeAppearance(onChange: (ClockAppearance) -> Unit): () -> Unit {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
            onChange(appearance)
        }
        appearancePrefs.registerOnSharedPreferenceChangeListener(listener)
        onChange(appearance)
        return { appearancePrefs.unregisterOnSharedPreferenceChangeListener(listener) }
    }

    var selectedTimeZones: Set<String>
        get() = prefs.getStringSet(SELECTED_TIME_ZONES, HashSet())!!
        set(selectedTimeZones) = prefs.edit { putStringSet(SELECTED_TIME_ZONES, selectedTimeZones) }

    var editedTimeZoneTitles: Set<String>
        get() = prefs.getStringSet(EDITED_TIME_ZONE_TITLES, HashSet())!!
        set(editedTimeZoneTitles) = prefs.edit {
            putStringSet(EDITED_TIME_ZONE_TITLES, editedTimeZoneTitles)
        }

    var timerSeconds: Int
        get() = prefs.getInt(TIMER_SECONDS, 300)
        set(lastTimerSeconds) = prefs.edit { putInt(TIMER_SECONDS, lastTimerSeconds) }

    var timerVibrate: Boolean
        get() = prefs.getBoolean(TIMER_VIBRATE, false)
        set(timerVibrate) = prefs.edit { putBoolean(TIMER_VIBRATE, timerVibrate) }

    var timerSoundUri: String
        get() = prefs.getString(
            TIMER_SOUND_URI,
            context.getDefaultAlarmSound(RingtoneManager.TYPE_ALARM).uri
        )!!
        set(timerSoundUri) = prefs.edit { putString(TIMER_SOUND_URI, timerSoundUri) }

    var timerSoundTitle: String
        get() = prefs.getString(
            TIMER_SOUND_TITLE,
            context.getDefaultAlarmTitle(RingtoneManager.TYPE_ALARM)
        )!!
        set(timerSoundTitle) = prefs.edit { putString(TIMER_SOUND_TITLE, timerSoundTitle) }

    var timerMaxReminderSecs: Int
        get() = prefs.getInt(TIMER_MAX_REMINDER_SECS, DEFAULT_MAX_TIMER_REMINDER_SECS)
            .coerceIn(1, MAX_REMINDER_SECS)
        set(timerMaxReminderSecs) = prefs.edit {
            putInt(TIMER_MAX_REMINDER_SECS, timerMaxReminderSecs)
        }

    var timerLabel: String?
        get() = prefs.getString(TIMER_LABEL, null)
        set(label) = prefs.edit { putString(TIMER_LABEL, label) }

    var alarmSort: Int
        get() = prefs.getInt(ALARMS_SORT_BY, SORT_BY_CREATION_ORDER)
        set(alarmSort) = prefs.edit { putInt(ALARMS_SORT_BY, alarmSort) }

    var alarmsCustomSorting: String
        get() = prefs.getString(ALARMS_CUSTOM_SORTING, "")!!
        set(alarmsCustomSorting) = prefs.edit {
            putString(ALARMS_CUSTOM_SORTING, alarmsCustomSorting)
        }

    var timerSort: Int
        get() = prefs.getInt(TIMERS_SORT_BY, SORT_BY_CREATION_ORDER)
        set(timerSort) = prefs.edit { putInt(TIMERS_SORT_BY, timerSort) }

    var timersCustomSorting: String
        get() = prefs.getString(TIMERS_CUSTOM_SORTING, "")!!
        set(timersCustomSorting) = prefs.edit {
            putString(TIMERS_CUSTOM_SORTING, timersCustomSorting)
        }

    var alarmMaxReminderSecs: Int
        get() = prefs.getInt(ALARM_MAX_REMINDER_SECS, DEFAULT_MAX_ALARM_REMINDER_SECS)
            .coerceIn(1, MAX_REMINDER_SECS)
        set(alarmMaxReminderSecs) = prefs.edit {
            putInt(ALARM_MAX_REMINDER_SECS, alarmMaxReminderSecs)
        }

    /** [snoozeTime], which older versions let become as long as decades. */
    val snoozeMinutes: Int
        get() = snoozeTime.coerceIn(1, MAX_SNOOZE_MINUTES)

    var increaseVolumeGradually: Boolean
        get() = prefs.getBoolean(INCREASE_VOLUME_GRADUALLY, true)
        set(increaseVolumeGradually) = prefs.edit {
            putBoolean(INCREASE_VOLUME_GRADUALLY, increaseVolumeGradually)
        }

    var alarmLastConfig: Alarm?
        get() = prefs.getString(ALARM_LAST_CONFIG, null)?.let { lastAlarm ->
            try {
                if (lastAlarm.contains("\"b\"")) {
                    gson.fromJson(lastAlarm, ObfuscatedAlarm::class.java).toAlarm()
                } else {
                    gson.fromJson(lastAlarm, Alarm::class.java)
                }
            } catch (_: Exception) {
                null
            }
        }
        set(alarm) = prefs.edit { putString(ALARM_LAST_CONFIG, gson.toJson(alarm)) }

    var timerLastConfig: Timer?
        get() = prefs.getString(TIMER_LAST_CONFIG, null)?.let { lastTimer ->
            try {
                if (lastTimer.contains("\"b\"")) {
                    gson.fromJson(lastTimer, ObfuscatedTimer::class.java).toTimer()
                } else {
                    gson.fromJson(lastTimer, Timer::class.java)
                }
            } catch (_: Exception) {
                null
            }
        }
        set(timer) = prefs.edit { putString(TIMER_LAST_CONFIG, gson.toJson(timer)) }

    /** Whether the timers database has to be opened to look for running timers. False only if there are none. */
    var mayHaveRunningTimers: Boolean
        get() = prefs.getBoolean(MAY_HAVE_RUNNING_TIMERS, true)
        set(value) {
            // Saved before going on: if the process dies right after, a running timer must still be found.
            if (value != mayHaveRunningTimers) {
                prefs.edit(commit = true) { putBoolean(MAY_HAVE_RUNNING_TIMERS, value) }
            }
        }

    /** Finished timers that Android did not let the service ring for. Also saved at once. */
    var refusedTimers: Set<String>
        get() = prefs.getStringSet(REFUSED_TIMERS, emptySet())!!
        set(ids) = prefs.edit(commit = true) { putStringSet(REFUSED_TIMERS, ids) }

    var timerChannelId: String?
        get() = prefs.getString(TIMER_CHANNEL_ID, null)
        set(id) = prefs.edit { putString(TIMER_CHANNEL_ID, id) }

    var stopwatch: StopwatchData?
        get() = prefs.getString(STOPWATCH, null)?.let { stored ->
            runCatching { Json.decodeFromString<StopwatchData>(stored) }.getOrNull()
        }
        set(stopwatch) = prefs.edit { putString(STOPWATCH, stopwatch?.let(Json::encodeToString)) }

    /** The system ends the process right after a restore, so this is written at once. */
    fun forgetStopwatchBoot() {
        val restored = stopwatch?.withoutBoot() ?: return
        prefs.edit(commit = true) { putString(STOPWATCH, Json.encodeToString(restored)) }
    }

    var stopwatchLapsSort: Int
        get() = prefs.getInt(STOPWATCH_LAPS_SORT_BY, SORT_BY_LAP or SORT_DESCENDING)
        set(stopwatchLapsSort) = prefs.edit { putInt(STOPWATCH_LAPS_SORT_BY, stopwatchLapsSort) }

    var lastDataExportPath: String
        get() = prefs.getString(LAST_DATA_EXPORT_PATH, "")!!
        set(lastDataExportPath) = prefs.edit {
            putString(LAST_DATA_EXPORT_PATH, lastDataExportPath)
        }

    var lastShortcutLabel: String?
        get() = prefs.getString(LAST_SHORTCUT_LABEL, null)
        set(label) = prefs.edit { putString(LAST_SHORTCUT_LABEL, label) }

    @Deprecated("Remove this method in future releases")
    var migrateFirstDayOfWeek: Boolean
        get() = prefs.getBoolean(MIGRATE_FIRST_DAY_OF_WEEK, true)
        set(migrateFirstDayOfWeek) = prefs.edit {
            putBoolean(MIGRATE_FIRST_DAY_OF_WEEK, migrateFirstDayOfWeek)
        }
}
