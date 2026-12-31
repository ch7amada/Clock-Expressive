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

    /** If set, the storage is full after so many more rows. */
    var rowsUntilFull = Int.MAX_VALUE
    private var unsaved = newUnsaved()
    private var lastId = 0

    private class Failure : RuntimeException()

    private fun newUnsaved() = UnsavedChanges<(AlarmRow) -> AlarmRow> { older, newer -> { newer(older(it)) } }

    fun killProcess() {
        unsaved = newUnsaved()
    }

    /** Whether something counts that would be lost with the process. */
    fun isUnsaved(id: Int) = unsaved[id] != null

    /** Those of another phone, which has scheduled them. */
    fun replaceAll(newRows: List<AlarmRow>) {
        rows.clear()
        newRows.associateByTo(rows) { it.alarm.id }
        lastId = rows.keys.maxOrNull() ?: 0
    }

    fun forgetBoot() {
        unsaved.forgetAll()
        rows.replaceAll { _, row -> row.copy(snoozeBoot = 0, scheduledFor = UNKNOWN_SCHEDULE) }
    }

    private fun today() = Instant.ofEpochMilli(clock().wall).atZone(zone()).toLocalDate().toEpochDay()

    /** With what could not be written. */
    fun getRow(id: Int): AlarmRow? = rows[id]?.let { unsaved[id]?.invoke(it) ?: it }

    private fun read(id: Int) = readAlarmRow(getRow(id)!!, clock().wall, zone(), clock)

    /** All or none, like a transaction. */
    private fun <T> attempt(onFailure: T, block: () -> T): T {
        beforeWrite()
        val before = LinkedHashMap(rows)
        return try {
            block()
        } catch (_: Failure) {
            rows.clear()
            rows.putAll(before)
            onFailure
        }
    }

    private fun failIfFull() {
        if (rowsUntilFull != Int.MAX_VALUE && rowsUntilFull-- == 0) {
            rowsUntilFull = Int.MAX_VALUE
            isStorageFull = true
        }
        if (isStorageFull || isUnreadable) throw Failure()
    }

    /** A whole row, as after a change by the user. */
    private fun write(alarm: Alarm) {
        failIfFull()
        rows[alarm.id] = snoozing(alarm.snoozedUntil)(AlarmRow(alarm.copy(), today(), 0, 0, UNKNOWN_SCHEDULE))
    }

    private fun snoozing(until: Long): (AlarmRow) -> AlarmRow {
        val now = clock()
        return { row ->
            row.copy(
                alarm = row.alarm.copy(snoozedUntil = until),
                snoozedUntilElapsed = if (until == 0L) 0 else now.elapsed + until - now.wall,
                snoozeBoot = if (until == 0L) 0 else now.bootCount,
            )
        }
    }

    /** What counts for the process even if it cannot be written. */
    private fun change(id: Int, change: (AlarmRow) -> AlarmRow): Boolean {
        val all = unsaved.keep(id, change)
        return attempt(onFailure = false) {
            unsaved.forgetWritten {
                failIfFull()
                listOfNotNull(rows.computeIfPresent(id) { _, row -> all(row) }?.alarm?.id)
            }.isNotEmpty()
        }
    }

    override fun getAlarms() = if (isUnreadable) emptyList() else rows.keys.map { read(it).alarm }

    override fun getEnabledAlarms() = getAlarms().filter { it.isEnabled }

    override fun getAlarmForReschedule(id: Int) = if (isUnreadable || id !in rows) null else read(id)

    override fun getAlarmToRing(id: Int) =
        if (isUnreadable) createUnreadableAlarm(id).copy(timeInMinutes = minuteNow()) else getAlarmForReschedule(id)?.alarm

    private fun minuteNow() = Instant.ofEpochMilli(clock().wall).atZone(zone()).toLocalTime().toSecondOfDay() / 60

    override fun getAlarmsForReschedule() = if (isUnreadable) {
        emptyList()
    } else {
        rows.filterValues { it.alarm.isEnabled || it.alarm.snoozedUntil > 0 || it.scheduledFor != NOT_SCHEDULED }
            .keys.union(unsaved.ids).filter { it in rows }.map(::read)
    }

    override fun setScheduled(rings: Map<Int, Long>) {
        val changes = rings.mapValues { (id, ring) -> unsaved.keep(id) { it.copy(scheduledFor = ring) } }
        attempt(onFailure = emptyList()) {
            unsaved.forgetWritten {
                changes.forEach { (id, all) ->
                    failIfFull()
                    rows.computeIfPresent(id) { _, row -> all(row) }
                }
                rings.keys.toList()
            }
        }
    }

    override fun setRang(id: Int, at: Long, endsSnooze: Boolean) = change(id) { row ->
        val rang = row.copy(alarm = row.alarm.copy(rangAt = at), scheduledFor = UNKNOWN_SCHEDULE)
        if (endsSnooze) snoozing(0)(rang) else rang
    }

    override fun setSnooze(id: Int, until: Long): Boolean {
        val snooze = snoozing(until)
        return change(id) { row ->
            val alarm = row.alarm.copy(isEnabled = row.alarm.isEnabled || until > 0)
            snooze(row.copy(alarm = alarm, scheduledFor = UNKNOWN_SCHEDULE))
        }
    }

    override fun setSkippedDay(id: Int, epochDay: Long): Boolean = attempt(onFailure = false) {
        failIfFull()
        rows.computeIfPresent(id) { _, row ->
            row.copy(alarm = row.alarm.copy(skippedDay = epochDay), scheduledFor = UNKNOWN_SCHEDULE)
        } != null
    }

    override fun saveAlarm(alarm: Alarm) = saveAlarms(listOf(alarm)).single()

    private fun save(alarm: Alarm): Int {
        if (reusesIds) lastId = rows.keys.maxOrNull() ?: 0
        val id = alarm.id.takeIf { it > 0 } ?: (lastId + 1)
        write(alarm.copy(id = id))
        lastId = maxOf(lastId, id)
        return id
    }

    override fun saveAlarms(alarms: List<Alarm>): List<Int> = attempt(onFailure = alarms.map { -1 }) {
        unsaved.forgetWritten { alarms.map(::save) }
    }

    override fun restoreAlarms(alarms: List<Alarm>) =
        saveAlarms(alarms.map { if (it.id in rows) it.copy(id = 0) else it })

    override fun updateAlarms(alarms: List<Alarm>): Boolean {
        alarms.filter { it.snoozedUntil == 0L }.forEach { alarm -> unsaved.keep(alarm.id, snoozing(0)) }
        return attempt(onFailure = false) {
            unsaved.forgetWritten { alarms.filter { it.id in rows }.onEach(::write).map { it.id } }
            true
        }
    }

    override fun deleteAlarms(alarms: List<Alarm>): Boolean = attempt(onFailure = false) {
        unsaved.forgetWritten {
            alarms.map { it.id }.onEach {
                failIfFull()
                rows.remove(it)
            }
        }
        true
    }

    override fun replaceSoundUri(deletedUri: String, defaultTitle: String, defaultUri: String) =
        attempt(onFailure = Unit) {
            rows.values.filter { it.alarm.soundUri == deletedUri }.forEach {
                failIfFull()
                rows[it.alarm.id] = it.copy(alarm = it.alarm.copy(soundTitle = defaultTitle, soundUri = defaultUri))
            }
        }
}
