package org.fossify.clock.helpers

import org.fossify.clock.models.Alarm
import org.fossify.clock.models.TimerClock
import org.fossify.clock.models.createUnreadableAlarm
import java.time.Instant
import java.time.ZoneId

/** Like [DBHelper]: rows outlive the process, but not what could not be written because the storage is full. */
internal class FakeAlarmRows(
    private val clock: () -> TimerClock,
    private val zone: () -> ZoneId,
    /** The database never uses an id again. */
    private val reusesIds: Boolean = false,
    private val beforeWrite: () -> Unit = {},
) : AlarmStore {
    val rows = LinkedHashMap<Int, AlarmRow>()
    var isStorageFull = false
    var isUnreadable = false
    private val unsaved = HashMap<Int, (AlarmRow) -> AlarmRow>()
    private var lastId = 0

    fun killProcess() = unsaved.clear()

    private fun today() = Instant.ofEpochMilli(clock().wall).atZone(zone()).toLocalDate().toEpochDay()

    private fun read(id: Int): DBHelper.RescheduleCandidate {
        val row = rows.getValue(id).let { unsaved[id]?.invoke(it) ?: it }
        return readAlarmRow(row, clock().wall, zone(), clock)
    }

    /** A whole row, as after a change by the user. */
    private fun write(alarm: Alarm) {
        rows[alarm.id] = AlarmRow(alarm.copy(), today(), 0, 0, UNKNOWN_SCHEDULE).withSnooze(alarm.snoozedUntil)
        unsaved.remove(alarm.id)
    }

    private fun AlarmRow.withSnooze(until: Long): AlarmRow {
        val now = clock()
        return copy(
            alarm = alarm.copy(snoozedUntil = until),
            snoozedUntilElapsed = if (until == 0L) 0 else now.elapsed + until - now.wall,
            snoozeBoot = if (until == 0L) 0 else now.bootCount,
        )
    }

    /** Like those of [DBHelper] that count for the process even if they cannot be written. */
    private fun change(id: Int, isNested: Boolean = false, change: (AlarmRow) -> AlarmRow): Boolean {
        if (!isNested) beforeWrite()
        val before = unsaved[id]
        val all: (AlarmRow) -> AlarmRow = { row -> change(before?.invoke(row) ?: row) }
        if (isStorageFull || isUnreadable) {
            unsaved[id] = all
            return false
        }
        rows[id] = all(rows[id] ?: return false)
        unsaved.remove(id)
        return true
    }

    override fun getAlarms() = if (isUnreadable) emptyList() else rows.keys.map { read(it).alarm }

    override fun getEnabledAlarms() = getAlarms().filter { it.isEnabled }

    override fun getAlarmForReschedule(id: Int) = if (isUnreadable || id !in rows) null else read(id)

    override fun getAlarmToRing(id: Int) =
        if (isUnreadable) createUnreadableAlarm(id) else getAlarmForReschedule(id)?.alarm

    override fun getAlarmsForReschedule() = if (isUnreadable) {
        emptyList()
    } else {
        rows.filterValues { it.alarm.isEnabled || it.alarm.snoozedUntil > 0 || it.scheduledFor != NOT_SCHEDULED }
            .keys.map(::read)
    }

    override fun setScheduled(rings: Map<Int, Long>) {
        beforeWrite()
        rings.forEach { (id, ring) -> change(id, isNested = true) { it.copy(scheduledFor = ring) } }
    }

    override fun setRang(id: Int, at: Long, endsSnooze: Boolean) = change(id) { row ->
        val rang = row.copy(alarm = row.alarm.copy(rangAt = at), scheduledFor = UNKNOWN_SCHEDULE)
        if (endsSnooze) rang.withSnooze(0) else rang
    }

    override fun setSnooze(id: Int, until: Long) = change(id) { row ->
        row.copy(
            alarm = row.alarm.copy(isEnabled = row.alarm.isEnabled || until > 0),
            scheduledFor = UNKNOWN_SCHEDULE,
        ).withSnooze(until)
    }

    override fun setSkippedDay(id: Int, epochDay: Long): Boolean {
        beforeWrite()
        val row = rows[id]
        if (isStorageFull || isUnreadable || row == null) return false
        rows[id] = row.copy(alarm = row.alarm.copy(skippedDay = epochDay), scheduledFor = UNKNOWN_SCHEDULE)
        return true
    }

    override fun saveAlarm(alarm: Alarm) = saveAlarms(listOf(alarm)).single()

    private fun save(alarm: Alarm): Int {
        if (isStorageFull) return -1
        if (reusesIds) lastId = rows.keys.maxOrNull() ?: 0
        val id = alarm.id.takeIf { it > 0 } ?: ++lastId
        lastId = maxOf(lastId, id)
        write(alarm.copy(id = id))
        return id
    }

    override fun saveAlarms(alarms: List<Alarm>): List<Int> {
        beforeWrite()
        return alarms.map(::save)
    }

    override fun restoreAlarms(alarms: List<Alarm>) =
        saveAlarms(alarms.map { if (it.id in rows) it.copy(id = 0) else it })

    override fun updateAlarms(alarms: List<Alarm>): Boolean {
        beforeWrite()
        if (isStorageFull) {
            alarms.filter { it.snoozedUntil == 0L }
                .forEach { alarm -> change(alarm.id, isNested = true) { it.withSnooze(0) } }
            return false
        }
        alarms.filter { it.id in rows }.forEach(::write)
        return true
    }

    override fun deleteAlarms(alarms: List<Alarm>): Boolean {
        beforeWrite()
        if (isStorageFull) return false
        alarms.forEach {
            rows.remove(it.id)
            unsaved.remove(it.id)
        }
        return true
    }

    override fun replaceSoundUri(deletedUri: String, defaultTitle: String, defaultUri: String) =
        rows.values.filter { it.alarm.soundUri == deletedUri }.forEach {
            rows[it.alarm.id] = it.copy(alarm = it.alarm.copy(soundTitle = defaultTitle, soundUri = defaultUri))
        }
}
