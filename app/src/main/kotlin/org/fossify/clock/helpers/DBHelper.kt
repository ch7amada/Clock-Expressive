package org.fossify.clock.helpers

import android.annotation.SuppressLint
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.fossify.clock.extensions.cancelAlarmClockOnly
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

class DBHelper private constructor(
    val context: Context,
) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    data class RescheduleCandidate(
        val alarm: Alarm,
        val wasEnabledInDb: Boolean,
        val hadPendingSnoozeInDb: Boolean,
    )

    private val mDb: SQLiteDatabase by lazy { writableDatabase }

    init {
        setWriteAheadLoggingEnabled(true)
    }

    companion object {
        private const val DB_VERSION = 4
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
        return mDb.update(ALARMS_TABLE_NAME, values, selection, selectionArgs) == 1
    }

    fun updateAlarmEnabledState(id: Int, isEnabled: Boolean): Boolean {
        val selectionArgs = arrayOf(id.toString())
        val values = ContentValues()
        values.put(COL_IS_ENABLED, isEnabled)
        if (!isEnabled) values.put(COL_SNOOZED_UNTIL, 0)
        val selection = "$COL_ID = ?"
        return mDb.update(ALARMS_TABLE_NAME, values, selection, selectionArgs) == 1
    }

    fun snoozeOneTimeAlarm(id: Int, snoozedUntil: Long) {
        val values = ContentValues().apply {
            put(COL_SNOOZED_UNTIL, snoozedUntil)
            put(COL_IS_ENABLED, true)  // it may have expired while ringing past midnight
        }
        mDb.update(ALARMS_TABLE_NAME, values, "$COL_ID = ?", arrayOf(id.toString()))
    }

    fun disableAlarms(ids: Collection<Int>): Int {
        if (ids.isEmpty()) return 0
        val values = ContentValues().apply {
            put(COL_IS_ENABLED, false)
            put(COL_SNOOZED_UNTIL, 0)
        }
        var updated = 0
        ids.chunked(SQL_IN_CHUNK_SIZE).forEach { chunk ->
            val placeholders = chunk.joinToString(",") { "?" }
            val args = Array(chunk.size) { chunk[it].toString() }
            updated += mDb.update(ALARMS_TABLE_NAME, values, "$COL_ID IN ($placeholders)", args)
        }
        return updated
    }

    fun deleteAlarms(alarms: ArrayList<Alarm>) {
        if (alarms.isEmpty()) return
        // A snooze can still be pending for an alarm that is already off.
        alarms.forEach {
            context.cancelAlarmClockOnly(it)
        }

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
            put(COL_SNOOZED_UNTIL, alarm.snoozedUntil)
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

            do {
                try {
                    val wasEnabledInDb = cursor.getInt(enabledIdx) == 1
                    val snoozedUntil = cursor.getLong(snoozedUntilIdx)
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
                    )
                    refreshNonRecurringAlarm(alarm, today - cursor.getLong(daysSavedOnIdx))
                    result.add(
                        RescheduleCandidate(
                            alarm = alarm,
                            wasEnabledInDb = wasEnabledInDb,
                            hadPendingSnoozeInDb = snoozedUntil > 0L,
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
