package org.fossify.clock.helpers

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.fossify.clock.extensions.createNewAlarm
import org.fossify.clock.models.Alarm
import org.fossify.commons.helpers.FRIDAY_BIT
import org.fossify.commons.helpers.MONDAY_BIT
import org.fossify.commons.helpers.SATURDAY_BIT
import org.fossify.commons.helpers.SUNDAY_BIT
import org.fossify.commons.helpers.THURSDAY_BIT
import org.fossify.commons.helpers.TUESDAY_BIT
import org.fossify.commons.helpers.WEDNESDAY_BIT
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap

class DBHelper private constructor(
    val context: Context,
) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    data class RescheduleCandidate(
        val alarm: Alarm,
        val wasEnabledInDb: Boolean,
        /** The clock or time zone has changed so much that the row has to be written again. */
        val isOutdated: Boolean = false,
    )

    private val mDb: SQLiteDatabase by lazy { writableDatabase }

    /** Snoozes that could not be written, because the storage is full, by alarm. They must ring nevertheless. */
    private val unsavedSnoozes = ConcurrentHashMap<Int, Long>()

    init {
        setWriteAheadLoggingEnabled(true)
    }

    companion object {
        private const val DB_VERSION = 5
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
    }

    private fun addSnoozeAndSkipColumns(db: SQLiteDatabase) {
        listOf(COL_SNOOZED_UNTIL_ELAPSED, COL_SNOOZE_BOOT, COL_SKIPPED_DAY).forEach {
            db.execSQL("ALTER TABLE $ALARMS_TABLE_NAME ADD COLUMN $it INTEGER NOT NULL DEFAULT 0")
        }
    }

    private fun insertInitialAlarms(db: SQLiteDatabase) {
        val weekDays = MONDAY_BIT or TUESDAY_BIT or WEDNESDAY_BIT or THURSDAY_BIT or FRIDAY_BIT
        val weekDaysAlarm = context.createNewAlarm(420, weekDays)
        insertAlarm(weekDaysAlarm, db)

        val weekEnd = SATURDAY_BIT or SUNDAY_BIT
        val weekEndAlarm = context.createNewAlarm(540, weekEnd)
        insertAlarm(weekEndAlarm, db)
    }

    fun insertAlarm(alarm: Alarm, db: SQLiteDatabase = mDb): Int {
        val values = fillAlarmContentValues(alarm)
        return db.insert(ALARMS_TABLE_NAME, null, values).toInt()
    }

    fun updateAlarm(alarm: Alarm): Boolean {
        val selectionArgs = arrayOf(alarm.id.toString())
        val values = fillAlarmContentValues(alarm)
        val selection = "$COL_ID = ?"
        val isUpdated = mDb.update(ALARMS_TABLE_NAME, values, selection, selectionArgs) == 1
        unsavedSnoozes.remove(alarm.id)
        return isUpdated
    }

    fun updateAlarmEnabledState(id: Int, isEnabled: Boolean): Boolean {
        val selectionArgs = arrayOf(id.toString())
        val values = ContentValues()
        values.put(COL_IS_ENABLED, isEnabled)
        if (!isEnabled) {
            values.put(COL_SNOOZED_UNTIL, 0)
            unsavedSnoozes.remove(id)
        }
        val selection = "$COL_ID = ?"
        return mDb.update(ALARMS_TABLE_NAME, values, selection, selectionArgs) == 1
    }

    /** Also turns the alarm on, as it may have expired while ringing past midnight. */
    fun snoozeAlarm(id: Int, snoozedUntil: Long): Boolean {
        unsavedSnoozes[id] = snoozedUntil
        val isSnoozed = updateRow(id) {
            putSnooze(snoozedUntil)
            put(COL_IS_ENABLED, true)
        }
        unsavedSnoozes.remove(id)
        return isSnoozed
    }

    fun clearSnooze(id: Int): Boolean {
        unsavedSnoozes.remove(id)
        return updateRow(id) { putSnooze(0) }
    }

    fun setSkippedDay(id: Int, epochDay: Long): Boolean = updateRow(id) { put(COL_SKIPPED_DAY, epochDay) }

    private fun updateRow(id: Int, fill: ContentValues.() -> Unit): Boolean =
        mDb.update(ALARMS_TABLE_NAME, ContentValues().apply(fill), "$COL_ID = ?", arrayOf(id.toString())) == 1

    private fun ContentValues.putSnooze(until: Long) {
        put(COL_SNOOZED_UNTIL, until)
        if (until > 0) {
            val clock = context.readTimerClock()
            put(COL_SNOOZED_UNTIL_ELAPSED, clock.elapsed + until - clock.wall)
            put(COL_SNOOZE_BOOT, clock.bootCount)
        }
    }

    fun disableAlarms(ids: Collection<Int>): Int {
        if (ids.isEmpty()) return 0
        val values = ContentValues().apply {
            put(COL_IS_ENABLED, false)
            put(COL_SNOOZED_UNTIL, 0)
        }
        unsavedSnoozes.keys.removeAll(ids.toSet())
        var updated = 0
        ids.chunked(SQL_IN_CHUNK_SIZE).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            val args = Array(chunk.size) { chunk[it].toString() }
            updated += mDb.update(ALARMS_TABLE_NAME, values, "$COL_ID IN ($placeholders)", args)
        }
        return updated
    }

    fun deleteAlarms(alarms: List<Alarm>) {
        alarms.forEach { unsavedSnoozes.remove(it.id) }
        alarms.chunked(SQL_IN_CHUNK_SIZE).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            val args = Array(chunk.size) { chunk[it].id.toString() }
            mDb.delete(ALARMS_TABLE_NAME, "$COL_ID IN ($placeholders)", args)
        }
    }

    fun getAlarmWithId(id: Int): Alarm? =
        queryAlarms(selection = "$COL_ID = ?", selectionArgs = arrayOf(id.toString()), limit = "1").firstOrNull()

    fun getAlarmsWithUri(uri: String): List<Alarm> =
        queryAlarms(selection = "$COL_SOUND_URI = ?", selectionArgs = arrayOf(uri))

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
            putSnooze(alarm.snoozedUntil)
            put(COL_SKIPPED_DAY, alarm.skippedDay)
        }
    }

    fun getEnabledAlarms(): List<Alarm> =
        queryAlarms(selection = "$COL_IS_ENABLED = 1").filter { it.isEnabled }

    fun getAlarmsForReschedule(): List<RescheduleCandidate> =
        queryRescheduleCandidates(selection = "$COL_IS_ENABLED = 1 OR $COL_SNOOZED_UNTIL > 0")

    fun getAlarms(): ArrayList<Alarm> = queryAlarms()

    private fun queryAlarms(
        selection: String? = null,
        selectionArgs: Array<String>? = null,
        limit: String? = null,
    ): ArrayList<Alarm> {
        val candidates = queryRescheduleCandidates(selection, selectionArgs, limit)
        val alarms = ArrayList<Alarm>(candidates.size)
        for (candidate in candidates) {
            alarms.add(candidate.alarm)
        }
        return alarms
    }

    private fun queryRescheduleCandidates(
        selection: String? = null,
        selectionArgs: Array<String>? = null,
        limit: String? = null,
    ): ArrayList<RescheduleCandidate> {
        val result = ArrayList<RescheduleCandidate>()
        val today = LocalDate.now().toEpochDay()
        mDb.query(
            ALARMS_TABLE_NAME,
            ALARM_COLUMNS,
            selection,
            selectionArgs,
            null,
            null,
            null,
            limit,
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

            do {
                try {
                    val wasEnabledInDb = cursor.getInt(enabledIdx) == 1
                    val storedSnooze = cursor.getLong(snoozedUntilIdx)
                    val unsavedSnooze = unsavedSnoozes[cursor.getInt(idIdx)]
                    val snoozedUntil = when {
                        unsavedSnooze != null -> unsavedSnooze
                        storedSnooze == 0L -> 0L
                        else -> getSnoozeEnd(
                            until = storedSnooze,
                            elapsedUntil = cursor.getLong(snoozedUntilElapsedIdx),
                            bootCount = cursor.getInt(snoozeBootIdx),
                            clock = context.readTimerClock(),
                        )
                    }
                    val daysSinceSaved = today - cursor.getLong(daysSavedOnIdx)
                    val alarm = Alarm(
                        id = cursor.getInt(idIdx),
                        timeInMinutes = cursor.getInt(timeIdx),
                        days = cursor.getInt(daysIdx),
                        isEnabled = wasEnabledInDb,
                        vibrate = cursor.getInt(vibrateIdx) == 1,
                        soundTitle = cursor.getString(soundTitleIdx) ?: "",
                        soundUri = cursor.getString(soundUriIdx) ?: "",
                        label = cursor.getString(labelIdx) ?: "",
                        oneShot = cursor.getInt(oneShotIdx) == 1,
                        snoozedUntil = snoozedUntil,
                        skippedDay = cursor.getLong(skippedDayIdx),
                    )
                    refreshNonRecurringAlarm(alarm, daysSinceSaved)
                    result.add(
                        RescheduleCandidate(
                            alarm = alarm,
                            wasEnabledInDb = wasEnabledInDb,
                            isOutdated = snoozedUntil != storedSnooze ||
                                (daysSinceSaved < 0 && wasEnabledInDb && !alarm.isRecurring()),
                        ),
                    )
                } catch (_: Exception) {
                    continue
                }
            } while (cursor.moveToNext())
        }
        return result
    }
}
