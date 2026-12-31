package org.fossify.clock.helpers

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import org.fossify.clock.extensions.createNewAlarm
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.TimerClock
import org.fossify.clock.models.createUnreadableAlarm
import org.fossify.commons.helpers.FRIDAY_BIT
import org.fossify.commons.helpers.MONDAY_BIT
import org.fossify.commons.helpers.SATURDAY_BIT
import org.fossify.commons.helpers.SUNDAY_BIT
import org.fossify.commons.helpers.THURSDAY_BIT
import org.fossify.commons.helpers.TUESDAY_BIT
import org.fossify.commons.helpers.WEDNESDAY_BIT
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

/** AlarmManager holds nothing for an alarm. */
internal const val NOT_SCHEDULED = 0L

/** AlarmManager may hold anything for an alarm, as its row has changed. */
internal const val UNKNOWN_SCHEDULE = -1L

/** An alarm as it is stored. [snoozedUntilElapsed] is the end of its snooze since boot [snoozeBoot]. */
internal data class AlarmRow(
    val alarm: Alarm,
    val savedOn: Long,
    val snoozedUntilElapsed: Long,
    val snoozeBoot: Int,
    val scheduledFor: Long,
)

/** What a [row] means now, after time has passed and the clock or time zone may have changed. */
internal fun readAlarmRow(
    row: AlarmRow,
    nowMillis: Long,
    zone: ZoneId,
    readClock: () -> TimerClock,
): DBHelper.RescheduleCandidate {
    val alarm = row.alarm.copy()
    val storedSnooze = alarm.snoozedUntil
    if (storedSnooze != 0L) {
        alarm.snoozedUntil = getSnoozeEnd(storedSnooze, row.snoozedUntilElapsed, row.snoozeBoot, readClock())
    }
    val snoozeEnd = alarm.snoozedUntil
    val isSnoozeMoved = snoozeEnd != storedSnooze
    val isClockSetBack = alarm.rangAt > nowMillis + MAX_RING_DELAY
    if (isClockSetBack) alarm.rangAt = 0 // it may ring again

    val daysSinceSaved = Instant.ofEpochMilli(nowMillis).atZone(zone).toLocalDate().toEpochDay() - row.savedOn
    refreshNonRecurringAlarm(alarm, daysSinceSaved, nowMillis, zone)
    return DBHelper.RescheduleCandidate(
        alarm = alarm,
        wasEnabledInDb = row.alarm.isEnabled,
        savedOn = row.savedOn,
        isOutdated = isSnoozeMoved || isClockSetBack ||
            (daysSinceSaved < 0 && row.alarm.isEnabled && !alarm.isRecurring()),
        // AlarmManager has the old end of the snooze, which only matters if the snooze is over.
        scheduledFor = when {
            !isSnoozeMoved || row.scheduledFor != storedSnooze -> row.scheduledFor
            snoozeEnd <= nowMillis -> snoozeEnd
            else -> UNKNOWN_SCHEDULE
        },
    )
}

class DBHelper private constructor(
    val context: Context,
) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    data class RescheduleCandidate(
        val alarm: Alarm,
        val wasEnabledInDb: Boolean,
        /** Epoch day. */
        val savedOn: Long = 0,
        /** The clock or time zone has changed so much that the row has to be written again. */
        val isOutdated: Boolean = false,
        /**
         * The ring AlarmManager has confirmed, or else negative, if it was only asked for, [UNKNOWN_SCHEDULE] or
         * [NOT_SCHEDULED]. It is confirmed after AlarmManager has got it and taken back before AlarmManager gets
         * another one, so it is right whenever the process dies. Only a reboot or stopping the app makes AlarmManager
         * forget it.
         */
        val scheduledFor: Long = NOT_SCHEDULED,
    )

    /** Rings and snoozes, also ended ones, that could not be written because the storage is full, by alarm. */
    private val unsaved = ConcurrentHashMap<Int, ContentValues>()

    init {
        setWriteAheadLoggingEnabled(true)
    }

    companion object {
        private const val DB_VERSION = 6
        const val DB_NAME = "alarms.db"
        private const val ALARMS_TABLE_NAME = "contacts"  // wrong table name, ignore it
        private const val COL_ID = "id"
        private const val COL_TIME_IN_MINUTES = "time_in_minutes"
        private const val COL_DAYS = "days"
        private const val COL_IS_ENABLED = "is_enabled"
        private const val COL_VIBRATE = "vibrate"
        private const val COL_SOUND_TITLE = "sound_title"
        private const val COL_SOUND_URI = "sound_uri"
        private const val COL_LABEL = "label"
        private const val COL_ONE_SHOT = "one_shot"
        private const val COL_DAYS_SAVED_ON = "days_saved_on"  // epoch day, gives TODAY_BIT and TOMORROW_BIT a date
        private const val COL_SNOOZED_UNTIL = "snoozed_until"  // epoch millis
        private const val COL_SNOOZED_UNTIL_ELAPSED = "snoozed_until_elapsed"  // same moment since boot
        private const val COL_SNOOZE_BOOT = "snooze_boot"  // boot count the above belongs to
        private const val COL_SKIPPED_DAY = "skipped_day"  // epoch day
        private const val COL_RANG_AT = "rang_at"  // epoch millis
        private const val COL_SCHEDULED_FOR = "scheduled_for"  // see RescheduleCandidate
        private const val SQL_IN_CHUNK_SIZE = 500
        private val ALARM_COLUMNS = arrayOf(
            COL_ID,
            COL_TIME_IN_MINUTES,
            COL_DAYS,
            COL_IS_ENABLED,
            COL_VIBRATE,
            COL_SOUND_TITLE,
            COL_SOUND_URI,
            COL_LABEL,
            COL_ONE_SHOT,
            COL_DAYS_SAVED_ON,
            COL_SNOOZED_UNTIL,
            COL_SNOOZED_UNTIL_ELAPSED,
            COL_SNOOZE_BOOT,
            COL_SKIPPED_DAY,
            COL_RANG_AT,
            COL_SCHEDULED_FOR,
        )

        @SuppressLint("StaticFieldLeak")
        @Volatile
        private var dbInstance: DBHelper? = null

        fun newInstance(context: Context): DBHelper {
            val appContext = context.applicationContext
            return dbInstance ?: synchronized(this) {
                dbInstance ?: DBHelper(appContext).also { dbInstance = it }
            }
        }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS $ALARMS_TABLE_NAME ($COL_ID INTEGER PRIMARY KEY AUTOINCREMENT, $COL_TIME_IN_MINUTES INTEGER, $COL_DAYS INTEGER, " +
                "$COL_IS_ENABLED INTEGER, $COL_VIBRATE INTEGER, $COL_SOUND_TITLE TEXT, $COL_SOUND_URI TEXT, $COL_LABEL TEXT, $COL_ONE_SHOT INTEGER, " +
                "$COL_DAYS_SAVED_ON INTEGER NOT NULL DEFAULT 0, $COL_SNOOZED_UNTIL INTEGER NOT NULL DEFAULT 0)"
        )
        addSnoozeAndSkipColumns(db)
        addScheduleColumns(db)
        insertInitialAlarms(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion == 1 && newVersion > oldVersion) {
            db.execSQL("ALTER TABLE $ALARMS_TABLE_NAME ADD COLUMN $COL_ONE_SHOT INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE $ALARMS_TABLE_NAME ADD COLUMN $COL_DAYS_SAVED_ON INTEGER NOT NULL DEFAULT 0")
            // The original date is unknown, but "tomorrow" is only ever saved for a time that has already passed.
            db.execSQL(
                "UPDATE $ALARMS_TABLE_NAME SET $COL_DAYS = $TODAY_BIT " +
                    "WHERE $COL_DAYS = $TOMORROW_BIT AND $COL_TIME_IN_MINUTES > ${getCurrentDayMinutes()}"
            )
            db.execSQL("UPDATE $ALARMS_TABLE_NAME SET $COL_DAYS_SAVED_ON = ${LocalDate.now().toEpochDay()}")
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE $ALARMS_TABLE_NAME ADD COLUMN $COL_SNOOZED_UNTIL INTEGER NOT NULL DEFAULT 0")
        }
        if (oldVersion < 5) {
            addSnoozeAndSkipColumns(db)
        }
        if (oldVersion < 6) {
            addScheduleColumns(db)
        }
    }

    private fun addSnoozeAndSkipColumns(db: SQLiteDatabase) {
        listOf(COL_SNOOZED_UNTIL_ELAPSED, COL_SNOOZE_BOOT, COL_SKIPPED_DAY).forEach {
            db.execSQL("ALTER TABLE $ALARMS_TABLE_NAME ADD COLUMN $it INTEGER NOT NULL DEFAULT 0")
        }
    }

    private fun addScheduleColumns(db: SQLiteDatabase) {
        db.execSQL("ALTER TABLE $ALARMS_TABLE_NAME ADD COLUMN $COL_RANG_AT INTEGER NOT NULL DEFAULT 0")
        db.execSQL(
            "ALTER TABLE $ALARMS_TABLE_NAME ADD COLUMN $COL_SCHEDULED_FOR INTEGER NOT NULL DEFAULT $UNKNOWN_SCHEDULE"
        )
    }

    private fun insertInitialAlarms(db: SQLiteDatabase) {
        val weekDays = MONDAY_BIT or TUESDAY_BIT or WEDNESDAY_BIT or THURSDAY_BIT or FRIDAY_BIT
        val weekDaysAlarm = context.createNewAlarm(420, weekDays)
        insertAlarm(weekDaysAlarm, db)

        val weekEnd = SATURDAY_BIT or SUNDAY_BIT
        val weekEndAlarm = context.createNewAlarm(540, weekEnd)
        insertAlarm(weekEndAlarm, db)
    }

    fun insertAlarm(alarm: Alarm, db: SQLiteDatabase = writableDatabase): Int {
        val values = fillAlarmContentValues(alarm)
        return db.insert(ALARMS_TABLE_NAME, null, values).toInt()
    }

    /** All or none. */
    fun saveAlarms(alarms: List<Alarm>): List<Int> = writableDatabase.transaction(exclusive = false) {
        alarms.map { alarm ->
            if (alarm.id > 0) {
                updateAlarm(alarm)
                alarm.id
            } else {
                insertOrThrow(ALARMS_TABLE_NAME, null, fillAlarmContentValues(alarm)).toInt()
            }
        }
    }

    /** Inserts deleted alarms with their old ids, or a new one if it is taken. All or none. */
    fun restoreAlarms(alarms: List<Alarm>): List<Int> = writableDatabase.transaction(exclusive = false) {
        alarms.map { alarm ->
            val values = fillAlarmContentValues(alarm)
            val withId = ContentValues(values).apply { put(COL_ID, alarm.id) }
            if (insertWithOnConflict(ALARMS_TABLE_NAME, null, withId, SQLiteDatabase.CONFLICT_IGNORE) != -1L) {
                unsaved.remove(alarm.id)
                alarm.id
            } else {
                insertOrThrow(ALARMS_TABLE_NAME, null, values).toInt()
            }
        }
    }

    fun updateAlarm(alarm: Alarm): Boolean {
        val isUpdated = updateRow(alarm.id, fillAlarmContentValues(alarm))
        unsaved.remove(alarm.id)
        return isUpdated
    }

    /** All or none. */
    fun updateAlarms(alarms: List<Alarm>) {
        alarms.filter { it.snoozedUntil == 0L }.forEach { keepUnsaved(it.id, snoozeValues(0)) }
        writableDatabase.transaction(exclusive = false) { alarms.forEach(::updateAlarm) }
    }

    /**
     * Snoozes an alarm, or ends its snooze if [until] is 0. Snoozing also turns it on, as it may have expired while
     * ringing past midnight.
     */
    fun setSnooze(id: Int, until: Long): Boolean {
        val values = keepUnsaved(id, snoozeValues(until).apply { put(COL_SCHEDULED_FOR, UNKNOWN_SCHEDULE) })
        val isUpdated = updateRow(id, ContentValues(values).apply { if (until > 0) put(COL_IS_ENABLED, true) })
        unsaved.remove(id)
        return isUpdated
    }

    /** Notes that an alarm rang, which AlarmManager has forgotten with that. */
    fun setRang(id: Int, at: Long, endsSnooze: Boolean): Boolean {
        val values = if (endsSnooze) snoozeValues(0) else ContentValues()
        values.put(COL_RANG_AT, at)
        values.put(COL_SCHEDULED_FOR, UNKNOWN_SCHEDULE)
        val isUpdated = updateRow(id, keepUnsaved(id, values))
        unsaved.remove(id)
        return isUpdated
    }

    /** Notes what AlarmManager holds for alarms, see [RescheduleCandidate.scheduledFor]. */
    fun setScheduled(rings: Map<Int, Long>) {
        val values = rings.mapValues { (id, ring) ->
            keepUnsaved(id, ContentValues().apply { put(COL_SCHEDULED_FOR, ring) })
        }
        writableDatabase.transaction(exclusive = false) { values.forEach { (id, row) -> updateRow(id, row) } }
        rings.keys.forEach(unsaved::remove)
    }

    fun setSkippedDay(id: Int, epochDay: Long): Boolean = updateRow(
        id,
        ContentValues().apply {
            put(COL_SKIPPED_DAY, epochDay)
            put(COL_SCHEDULED_FOR, UNKNOWN_SCHEDULE)
        },
    )

    fun replaceSoundUri(oldUri: String, title: String, uri: String) {
        val values = ContentValues().apply {
            put(COL_SOUND_TITLE, title)
            put(COL_SOUND_URI, uri)
        }
        writableDatabase.update(ALARMS_TABLE_NAME, values, "$COL_SOUND_URI = ?", arrayOf(oldUri))
    }

    /** Counts until it is written or the process ends. @return everything that has to be written of this alarm */
    private fun keepUnsaved(id: Int, values: ContentValues): ContentValues {
        val all = ContentValues(unsaved[id] ?: ContentValues()).apply { putAll(values) }
        unsaved[id] = all
        return all
    }

    private fun updateRow(id: Int, values: ContentValues): Boolean =
        writableDatabase.update(ALARMS_TABLE_NAME, values, "$COL_ID = ?", arrayOf(id.toString())) == 1

    private fun snoozeValues(until: Long): ContentValues {
        val clock = if (until == 0L) null else context.readTimerClock()
        return ContentValues().apply {
            put(COL_SNOOZED_UNTIL, until)
            put(COL_SNOOZED_UNTIL_ELAPSED, clock?.let { it.elapsed + until - it.wall } ?: 0L)
            put(COL_SNOOZE_BOOT, clock?.bootCount ?: 0)
        }
    }

    /**
     * For rows of another phone, whose boots are counted independently. Only the wall clock makes sense here, and
     * AlarmManager knows nothing of them.
     */
    fun forgetBoot() = writableDatabase.execSQL(
        "UPDATE $ALARMS_TABLE_NAME SET $COL_SNOOZE_BOOT = 0, $COL_SCHEDULED_FOR = $UNKNOWN_SCHEDULE"
    )

    /** Everyone else who wants to write waits until [block] is done. Reading goes on. */
    fun withoutWrites(block: () -> Unit) = writableDatabase.transaction(exclusive = false) { block() }

    fun deleteAlarms(alarms: List<Alarm>) {
        alarms.forEach { unsaved.remove(it.id) }
        alarms.chunked(SQL_IN_CHUNK_SIZE).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            val args = Array(chunk.size) { chunk[it].id.toString() }
            writableDatabase.delete(ALARMS_TABLE_NAME, "$COL_ID IN ($placeholders)", args)
        }
    }

    fun getAlarmWithId(id: Int): Alarm? = getAlarmForReschedule(id)?.alarm

    /** Null only if the alarm was deleted. If it cannot be read, it has to ring all the same. */
    @Suppress("TooGenericExceptionCaught")
    fun getAlarmToRing(id: Int): Alarm? = try {
        getAlarmWithId(id)
    } catch (_: RuntimeException) {
        createUnreadableAlarm(id)
    }

    private fun fillAlarmContentValues(alarm: Alarm): ContentValues {
        return ContentValues().apply {
            put(COL_TIME_IN_MINUTES, alarm.timeInMinutes)
            put(COL_DAYS, alarm.days)
            put(COL_DAYS_SAVED_ON, LocalDate.now().toEpochDay())
            put(COL_IS_ENABLED, alarm.isEnabled)
            put(COL_VIBRATE, alarm.vibrate)
            put(COL_SOUND_TITLE, alarm.soundTitle)
            put(COL_SOUND_URI, alarm.soundUri)
            put(COL_LABEL, alarm.label)
            put(COL_ONE_SHOT, alarm.oneShot)
            putAll(snoozeValues(alarm.snoozedUntil))
            put(COL_SKIPPED_DAY, alarm.skippedDay)
            put(COL_RANG_AT, alarm.rangAt)
            put(COL_SCHEDULED_FOR, UNKNOWN_SCHEDULE)
        }
    }

    fun getEnabledAlarms(): List<Alarm> =
        queryAlarms(selection = "$COL_IS_ENABLED = 1").filter { it.isEnabled }

    /** All alarms that are on, snoozed or known to AlarmManager. */
    fun getAlarmsForReschedule(): List<RescheduleCandidate> = queryRescheduleCandidates(
        selection = "$COL_IS_ENABLED = 1 OR $COL_SNOOZED_UNTIL > 0 OR $COL_SCHEDULED_FOR != $NOT_SCHEDULED",
    )

    fun getAlarmForReschedule(id: Int): RescheduleCandidate? =
        queryRescheduleCandidates(selection = "$COL_ID = ?", selectionArgs = arrayOf(id.toString())).firstOrNull()

    fun getAlarms(): ArrayList<Alarm> = queryAlarms()

    private fun queryAlarms(selection: String? = null): ArrayList<Alarm> {
        val candidates = queryRescheduleCandidates(selection)
        val alarms = ArrayList<Alarm>(candidates.size)
        for (candidate in candidates) {
            alarms.add(candidate.alarm)
        }
        return alarms
    }

    private fun queryRescheduleCandidates(
        selection: String? = null,
        selectionArgs: Array<String>? = null,
    ): ArrayList<RescheduleCandidate> {
        val result = ArrayList<RescheduleCandidate>()
        val now = System.currentTimeMillis()
        val zone = ZoneId.systemDefault()
        val clock by lazy(LazyThreadSafetyMode.NONE) { context.readTimerClock() }
        // Unlike the writable one it can sometimes still be opened when the storage is full.
        readableDatabase.query(
            ALARMS_TABLE_NAME,
            ALARM_COLUMNS,
            selection,
            selectionArgs,
            null,
            null,
            null,
        ).use { cursor ->
            if (!cursor.moveToFirst()) return result
            val idIdx = cursor.getColumnIndex(COL_ID)
            val timeIdx = cursor.getColumnIndex(COL_TIME_IN_MINUTES)
            val daysIdx = cursor.getColumnIndex(COL_DAYS)
            val enabledIdx = cursor.getColumnIndex(COL_IS_ENABLED)
            val vibrateIdx = cursor.getColumnIndex(COL_VIBRATE)
            val soundTitleIdx = cursor.getColumnIndex(COL_SOUND_TITLE)
            val soundUriIdx = cursor.getColumnIndex(COL_SOUND_URI)
            val labelIdx = cursor.getColumnIndex(COL_LABEL)
            val oneShotIdx = cursor.getColumnIndex(COL_ONE_SHOT)
            val daysSavedOnIdx = cursor.getColumnIndex(COL_DAYS_SAVED_ON)
            val snoozedUntilIdx = cursor.getColumnIndex(COL_SNOOZED_UNTIL)
            val snoozedUntilElapsedIdx = cursor.getColumnIndex(COL_SNOOZED_UNTIL_ELAPSED)
            val snoozeBootIdx = cursor.getColumnIndex(COL_SNOOZE_BOOT)
            val skippedDayIdx = cursor.getColumnIndex(COL_SKIPPED_DAY)
            val rangAtIdx = cursor.getColumnIndex(COL_RANG_AT)
            val scheduledForIdx = cursor.getColumnIndex(COL_SCHEDULED_FOR)

            do {
                try {
                    val id = cursor.getInt(idIdx)
                    val newer = unsaved[id]
                    fun long(column: String, index: Int) = newer?.getAsLong(column) ?: cursor.getLong(index)
                    val row = AlarmRow(
                        alarm = Alarm(
                            id = id,
                            timeInMinutes = cursor.getInt(timeIdx),
                            days = cursor.getInt(daysIdx),
                            isEnabled = cursor.getInt(enabledIdx) == 1,
                            vibrate = cursor.getInt(vibrateIdx) == 1,
                            soundTitle = cursor.getString(soundTitleIdx) ?: "",
                            soundUri = cursor.getString(soundUriIdx) ?: "",
                            label = cursor.getString(labelIdx) ?: "",
                            oneShot = cursor.getInt(oneShotIdx) == 1,
                            snoozedUntil = long(COL_SNOOZED_UNTIL, snoozedUntilIdx),
                            skippedDay = cursor.getLong(skippedDayIdx),
                            rangAt = long(COL_RANG_AT, rangAtIdx),
                        ),
                        savedOn = cursor.getLong(daysSavedOnIdx),
                        snoozedUntilElapsed = long(COL_SNOOZED_UNTIL_ELAPSED, snoozedUntilElapsedIdx),
                        snoozeBoot = long(COL_SNOOZE_BOOT, snoozeBootIdx).toInt(),
                        scheduledFor = long(COL_SCHEDULED_FOR, scheduledForIdx),
                    )
                    result.add(readAlarmRow(row, now, zone) { clock })
                } catch (_: Exception) {
                    continue
                }
            } while (cursor.moveToNext())
        }
        return result
    }
}
