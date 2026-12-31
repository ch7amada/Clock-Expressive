package org.fossify.clock.helpers

import org.fossify.clock.models.Alarm
import org.fossify.clock.models.TimerClock
import org.fossify.clock.services.AlarmService
import org.fossify.clock.services.RingingState
import org.fossify.clock.services.mutableRinging
import org.junit.After
import org.junit.Test
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.Callable
import java.util.concurrent.CompletableFuture
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.random.Random

/**
 * Does random things to random alarms on a phone that delays, refuses, forgets, travels, fills up and dies, and
 * compares every step with [Promise], a calculation of its own of what has to ring.
 */
class AlarmModelTest {
    @After
    fun tearDown() {
        mutableRinging.value = RingingState()
    }

    @Test
    fun `a few alarms always ring once and at their time`() = runAll(FEW_RUNS) { seed, random ->
        ModelPhone(random, "seed $seed").run(alarms = random.nextInt(1, 21), steps = 60)
    }

    @Test
    fun `more alarms than Android allows always ring once and at their time`() = runAll(MANY_RUNS) { seed, random ->
        ModelPhone(random, "many, seed $seed").run(alarms = random.nextInt(480, 701), steps = 30)
    }

    /** With the environment variables it searches longer, or elsewhere. */
    private fun runAll(count: Int, run: (seed: Int, random: Random) -> Unit) {
        val firstSeed = System.getenv("MODEL_FIRST_SEED")?.toInt() ?: 1
        val seeds = firstSeed..<firstSeed + count * (System.getenv("MODEL_RUNS")?.toInt() ?: 1)
        val failures = seeds.mapNotNull { seed ->
            mutableRinging.value = RingingState()
            runCatching { run(seed, Random(seed)) }.exceptionOrNull()
        }
        if (failures.isEmpty()) return
        val others = failures.drop(1).take(20).joinToString("\n") { it.message.orEmpty().substringBefore('\n') }
        val first = failures.first()
        throw AssertionError("${failures.size} of ${seeds.count()} runs failed.\n$others\n\n${first.message}", first)
    }

    private companion object {
        const val FEW_RUNS = 400
        const val MANY_RUNS = 10
    }
}

/** What the user can rely on for one alarm. It knows nothing of the app but its rules. */
private class Promise(
    var id: Int,
    var minute: Int,
    var weekDays: Set<DayOfWeek>,
    var isOn: Boolean,
    val isOneShot: Boolean,
) {
    /** Of a one-time alarm. */
    var date: LocalDate = LocalDate.EPOCH
    var savedOn: LocalDate = LocalDate.EPOCH
    var skipped: LocalDate? = null

    /** On the wall clock. It moves with that, as a snooze takes as long as chosen. */
    var snoozedUntil: Long? = null
    var rangAt: Long? = null

    /** Since it was set by the user. */
    var hasRung = false

    /** Whether a one-time alarm stayed on when it was dismissed, as its time was ahead again after travelling. */
    var isKeptOn = false

    /**
     * Whether a one-time alarm whose day was over was snoozed when nobody could write that. It has to be on for the
     * snooze, so its own time may ring once more or not.
     */
    var isDayUnclear = false

    /** Whether the process ended before it could note the last ring. It may do that later. */
    var isRingUnnoted = false

    /** The next ring. It stays when its time has come until it rang. */
    var ring: Long? = null

    /** It may ring at these moments or not. */
    val lostRings = HashSet<Long>()

    val isRepeating get() = weekDays.isNotEmpty()

    fun copy() = Promise(id, minute, weekDays, isOn, isOneShot).also {
        it.date = date
        it.savedOn = savedOn
        it.skipped = skipped
        it.snoozedUntil = snoozedUntil
        it.rangAt = rangAt
        it.hasRung = hasRung
        it.isKeptOn = isKeptOn
        it.isDayUnclear = isDayUnclear
        it.isRingUnnoted = isRingUnnoted
        it.ring = ring
        it.lostRings += lostRings
    }

    fun on(day: LocalDate, zone: ZoneId) =
        LocalDateTime.of(day, LocalTime.of(minute / 60, minute % 60)).atZone(zone).toInstant().toEpochMilli()

    fun scheduleOf(now: Long, zone: ZoneId, skipping: LocalDate? = skipped): Pair<LocalDate, Long>? {
        val after = rangAt?.takeIf { it > now } ?: now
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val nextDays = (-1L..15L).map(today::plusDays).filter { it.dayOfWeek in weekDays }
        val days = if (isRepeating) nextDays else listOf(date)
        return days.filter { it != skipping }.map { it to on(it, zone) }.firstOrNull { it.second > after }
    }

    fun nextRing(now: Long, zone: ZoneId): Long? =
        listOfNotNull(scheduleOf(now, zone)?.second, snoozedUntil?.takeIf { it > now }).minOrNull().takeIf { isOn }

    /** The user has set it anew. */
    fun restart(now: Long, zone: ZoneId) {
        snoozedUntil = null
        skipped = null
        rangAt = null
        lostRings.clear()
        hasRung = false
        isKeptOn = false
        isDayUnclear = false
        setDate(now, zone)
        ring = nextRing(now, zone)
    }

    fun setDate(now: Long, zone: ZoneId) {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        savedOn = today
        date = if (on(today, zone) > now) today else today.plusDays(1)
    }

    /**
     * The clock or zone has changed, or AlarmManager has forgotten everything.
     *
     * @param staysOn whether a one-time alarm whose time is over stays on, as setting the clock may be a mistake
     */
    fun recover(now: Long, zone: ZoneId, isForgotten: Boolean, staysOn: Boolean = false) {
        if (!isOn) return
        rangAt = rangAt?.takeIf { it <= now + MINUTE }
        val late = listOfNotNull(ring, snoozedUntil).filter { it <= now }
        // A snooze that ends later than another ring that is due as well is part of that.
        if (ring in late && !isForgotten) return
        val due = late.filter { now - it <= MINUTE }.minOrNull()
        if (due != null) {
            ring = due
            return
        }
        val wasToRing = ring != null
        val hasMissedSnooze = snoozedUntil in late
        if (hasMissedSnooze) snoozedUntil = null
        ring = nextRing(now, zone)
        val isCutOff = staysOn && wasToRing && rangAt == null && now - on(date, zone) in 0..MINUTE
        if (ring == null && !isRepeating && (!staysOn || isCutOff)) {
            // If it rang already, that was cut off.
            val time = maxOf(on(date, zone), rangAt ?: 0)
            if (abs(now - time) <= MINUTE && !hasMissedSnooze) {
                ring = minOf(time, now)
                rangAt = null
            } else if (time <= now) {
                isOn = false
            }
        }
    }

    override fun toString() = "$id(${minute / 60}:${minute % 60} " +
        "${if (isRepeating) weekDays.map { it.value } else date} on=$isOn ring=$ring snooze=$snoozedUntil rang=$rangAt)"
}

private const val MINUTE = 60_000L
private const val HOUR = 60 * MINUTE

private class ProcessDied : Error()

private class ModelPhone(private val random: Random, private val name: String) {
    // The phone

    private var zone = ZoneId.of("Europe/Berlin")
    private var wall = LocalDateTime.of(2026, 6, 1, 6, 0).atZone(zone).toInstant().toEpochMilli()
    private var elapsed = 0L
    private var boot = 1

    /** Whether AlarmManager keeps what is due for itself, as in Doze or if the phone is busy. */
    private var isDozing = false

    /** Whether the app may have alarm clocks, which the user can change up to Android 12L. */
    private var isExact = random.nextInt(4) != 0
    private val otherAlarms = random.nextInt(0, 10)

    /** The next alarm clock of another app. */
    private var foreignAlarm: Long? = null

    // AlarmManager

    /**
     * @param promised the same as [ring], unless it is a snooze and the clock was changed since
     * @param isOutdated whether the clock or zone was changed while it was on its way
     * @param isBehind whether the clock was set back twice while it was late. The app only knows of the second time, so
     * it may leave it alone although AlarmManager waits again.
     */
    private data class Entry(
        val id: Int,
        val ring: Long,
        val isSnooze: Boolean,
        val notBefore: Long,
        val isExact: Boolean,
        val promised: Long = ring,
        val isOutdated: Boolean = false,
        val isBehind: Boolean = false,
    )

    /** The app ignores changes of the clock below a second, and what comes less than 5 seconds early is not early. */
    private fun Entry.isAt(ring: Long?) = ring != null && abs(promised - ring) < 5_000

    private fun Entry.isLostRingOf(promise: Promise) = id == promise.id && promise.lostRings.any { isAt(it) }

    private fun Entry.fulfils(promise: Promise) = id == promise.id && isAt(promise.ring) || isLostRingOf(promise)

    /** Not if the clock was changed and AlarmManager has not been told yet. */
    private fun Entry.isUpToDate() =
        if (promised <= wall + 5_000) ring <= wall + 5_000 || isBehind else abs(ring - promised) < 5_000

    /**
     * If a one-time alarm stayed on although it has just rung, that ring may also have been cut off by the end of the
     * process.
     */
    private fun Entry.mayRepeat(promise: Promise) = promise.isKeptOn && abs(ring - (promise.rangAt ?: 0)) < 1_000

    private val held = LinkedHashMap<Int, Entry>()

    /** Pending intents of alarm clocks, which may outlive those. */
    private val intents = HashSet<Int>()

    /** Those of inexact alarms. They end when they are sent, but also exist for an alarm that was refused. */
    private val oneShots = HashSet<Int>()

    /** Sent, but not yet arrived at the app. */
    private val inFlight = ArrayDeque<Entry>()
    private var isRefusing = false
    private val refused = HashSet<Int>()

    // The app

    private val store = FakeAlarmRows(
        clock = { TimerClock(elapsed, wall, boot) },
        zone = { zone },
        beforeWrite = ::mayDie,
    )
    private val executor = StepExecutor()
    private var controller = newController()
    private var callsUntilDeath = Int.MAX_VALUE

    /** Outlives the process, as the system repeats the start of the service. */
    private val ringing = LinkedHashMap<Int, Long>()

    /** Those that rang in this process. */
    private val heard = HashSet<Int>()

    // The truth

    private val promises = LinkedHashMap<Int, Promise>()
    private val log = ArrayList<String>()

    /** One-time alarms that were lost and of which the user has to know. */
    private val toReport = HashSet<Int>()

    /** Those that were reported in the current operation. */
    private val reported = HashSet<Int>()

    private class Backup(val rows: List<AlarmRow>, val promises: List<Promise>, val madeAt: Long)

    private var backup: Backup? = null

    /** The log is that of alarm [id], and of what happened to all of them. */
    private fun fail(message: String, id: Int = 0): Nothing {
        val (own, others) = log.partition { it.contains(Regex("\\b$id([(\\],]| for)")) }
        val general = others.filterNot { it.contains(Regex("\\d+\\(\\d|\\[\\d")) }.toSet()
        val lines = log.filter { it in general || it in own }.takeLast(20) + "of $id:" + own.takeLast(20)
        throw AssertionError(
            "$name, ${log.size} steps, now $wall ${Instant.ofEpochMilli(wall).atZone(zone)}: $message\n" +
                lines.joinToString("\n"),
        )
    }

    fun run(alarms: Int, steps: Int) {
        val isMany = alarms > 100
        import(List(alarms) { newAlarm(isOn = isMany || random.nextInt(4) != 0) })
        check()
        repeat(steps) {
            step(isMany)
            // Nobody lets it ring forever.
            ringing.filterValues { elapsed - it > 5 * MINUTE }.keys.toList().forEach(::dismiss)
            check()
        }
        isDozing = false
        pass(5 * MINUTE)
        while (inFlight.isNotEmpty()) deliver()
        ringing.keys.toList().forEach(::dismiss)
        check()
    }

    private fun chance(oneIn: Int) = random.nextInt(oneIn) == 0

    private fun step(isMany: Boolean) {
        if (chance(12)) isDozing = !isDozing
        if (chance(6)) {
            intents.retainAll(held.filterValues { it.isExact }.keys)
            oneShots.retainAll(held.filterValues { !it.isExact }.keys)
        }
        if (chance(4)) foreignAlarm = if (chance(3)) null else wall + random.nextLong(12 * HOUR)
        if (chance(10) && inFlight.isEmpty() && ringing.isEmpty() && promises.keys.none(store::isUnsaved)) {
            backup = Backup(store.rows.values.toList(), promises.values.map { it.copy() }, wall)
        }
        if (chance(3) && inFlight.isNotEmpty()) deliver()
        when (random.nextInt(16)) {
            0, 1, 2 -> pass(randomTime())
            3 -> pass(random.nextLong(5_000))
            4 -> killProcess()
            5 -> note("open app") { controller.rescheduleEnabledAlarmsAsync() }
            6 -> setClock(randomClockStep())
            7 -> travel(ZoneId.of(ZONES.random(random)))
            8 -> if (chance(2)) reboot() else forceStop()
            9 -> refuse()
            10 -> if (isMany && chance(2)) importAndDie() else dieWithin()
            11 -> loseRing()
            12 -> changePermission()
            13 -> fillStorage()
            14 -> if (chance(2)) breakDatabase() else restoreBackup()
            else -> userOperation()
        }
        if (chance(2)) userOperation()
        ringing.keys.toList().forEach { id ->
            if (chance(2)) if (chance(3)) snooze(id, random.nextInt(1, 20)) else dismiss(id)
        }
    }

    private fun randomTime(): Long {
        val next = promises.values.mapNotNull { it.ring }.filter { it > wall }.minOrNull()
        return when {
            next != null && chance(2) -> next - wall + random.nextLong(-5_000, 20_000).coerceAtLeast(wall - next)
            chance(2) -> random.nextLong(10 * MINUTE)
            else -> random.nextLong(9 * HOUR)
        }
    }

    private fun randomClockStep() = when (random.nextInt(4)) {
        0 -> random.nextLong(-MINUTE, MINUTE)
        1 -> random.nextLong(-5_000, 5_000)
        2 -> random.nextLong(-3 * HOUR, 3 * HOUR)
        else -> random.nextLong(-30 * HOUR, 30 * HOUR)
    }

    // What the user does

    private fun userOperation(takesTime: Boolean = true) {
        val id = promises.keys.randomOrNull(random)
        when (random.nextInt(8)) {
            0 -> save(newAlarm(isOn = true))
            1 -> if (id != null) edit(id)
            2, 3 -> if (id != null) toggle(id)
            4 -> if (id != null) skip(id)
            5 -> if (id != null && takesTime) {
                deleteAndUndo(promises.keys.shuffled(random).take(random.nextInt(1, 4)) + id)
            }
            6 -> import(List(random.nextInt(1, 4)) { newAlarm(isOn = !chance(4)) })
            else -> {
                log += "delete a sound"
                controller.resetDeletedSoundUri("sound", "", "sound")
                executor.drain()
            }
        }
    }

    private var lastLabel = 0

    private fun newAlarm(isOn: Boolean): Alarm {
        val soon = Instant.ofEpochMilli(wall).atZone(zone).toLocalTime().toSecondOfDay() / 60 + random.nextInt(0, 4)
        return Alarm(
            id = 0,
            timeInMinutes = if (chance(5)) soon % (24 * 60) else random.nextInt(24 * 60),
            days = if (chance(2)) 0 else random.nextInt(1, 128),
            isEnabled = isOn,
            vibrate = false,
            soundTitle = "",
            soundUri = "sound",
            label = "${++lastLabel}",
            oneShot = chance(6),
        ).also { if (it.days > 0) it.oneShot = false }
    }

    private fun promise(id: Int, alarm: Alarm) = Promise(
        id = id,
        minute = alarm.timeInMinutes,
        weekDays = DayOfWeek.entries.filter { alarm.days > 0 && alarm.days and (1 shl (it.value - 1)) != 0 }.toSet(),
        isOn = alarm.isEnabled,
        isOneShot = alarm.oneShot,
    )

    private fun import(alarms: List<Alarm>) = note("import ${alarms.size}") {
        controller.importAlarms(alarms.map { it.copy() })
        val ids = store.rows.values.associate { it.alarm.label to it.alarm.id }
        if (store.isStorageFull && alarms.none { it.label in ids }) return
        alarms.forEach { alarm ->
            val id = ids[alarm.label] ?: fail("$alarm was not imported")
            promises[id] = promise(id, alarm).apply { restart(wall, zone) }
        }
    }

    private fun save(alarm: Alarm) = note("save $alarm") {
        val wall = wall
        controller.saveAlarm(alarm) { id ->
            if (id != -1) promises[id] = promise(id, alarm).apply { restart(wall, zone) }
        }
    }

    private fun stored(id: Int) = store.getAlarmForReschedule(id)?.alarm ?: fail("no row for ${promises[id]}")

    private fun edit(id: Int) {
        arrive(listOf(id))
        val before = promises.getValue(id)
        val edited = stored(id).copy(isEnabled = true)
        if (!chance(3)) {
            edited.timeInMinutes = newAlarm(true).timeInMinutes
            if (!edited.oneShot) edited.days = newAlarm(true).days
        }
        val after = promise(id, edited).apply { restart(wall, zone) }
        val snooze = before.snoozedUntil
        val isSame = before.minute == after.minute && before.weekDays == after.weekDays
        if (before.isOn && isSame && snooze != null && snooze > wall) {
            after.snoozedUntil = snooze
            after.rangAt = before.rangAt
            after.hasRung = before.hasRung
            after.date = before.date
            after.savedOn = before.savedOn
            if (!after.isRepeating) after.skipped = before.skipped
            after.ring = after.nextRing(wall, zone)
        }
        note("edit $before to $after", listOf(id)) {
            promises[id] = after
            controller.saveAlarm(edited) { if (it == -1) promises[id] = before }
        }
    }

    private fun toggle(id: Int) {
        arrive(listOf(id))
        val promise = promises.getValue(id)
        val isOn = !promise.isOn
        note("turn ${if (isOn) "on" else "off"} $promise", listOf(id)) {
            if (!isOn && promise.isOneShot) {
                promises.remove(id)
            } else {
                promises[id] = promise.copy().apply {
                    this.isOn = isOn
                    restart(wall, zone)
                }
            }
            controller.setAlarmEnabled(id, isOn)
        }
    }

    private fun skip(id: Int) {
        arrive(listOf(id))
        if (id in ringing || id !in promises) return
        val promise = promises.getValue(id)
        // Not possible if its day is over, for which it is shown as off.
        if (!promise.isOn || !stored(id).isEnabled) return
        // The app may not know which one is next.
        if (promise.lostRings.isNotEmpty()) return
        note("skip $promise", listOf(id)) {
            val after = promise.copy()
            val due = after.ring?.takeIf { it <= wall }
            val afterSnooze = after.scheduleOf(wall, zone)
            when {
                due == null && after.ring == after.snoozedUntil && afterSnooze != null -> after.snoozedUntil = null
                !after.isRepeating -> {
                    after.isOn = false
                    after.snoozedUntil = null
                }

                due != null -> {
                    after.rang(due)
                    // The user sees the end of a snooze as the next ring, and that is over as well.
                    if (after.nextRing(wall, zone) == after.snoozedUntil) after.snoozedUntil = null
                }

                else -> after.skipped = after.scheduleOf(wall, zone, skipping = null)?.first
            }
            after.ring = after.nextRing(wall, zone)
            if (!after.isOn && after.isOneShot) promises.remove(id) else promises[id] = after
            controller.skipNextOccurrence(id)
        }
    }

    private fun deleteAndUndo(some: List<Int>) {
        val ids = some.distinct()
        arrive(ids)
        val before = ids.mapNotNull { promises[it]?.copy() }
        if (before.isEmpty() || ids.any { it in ringing } || before.any { it.lostRings.isNotEmpty() }) return
        // One that was cut off and is about to ring again does not come back.
        val isRepeated = { it: Promise -> held[it.id]?.let { entry -> entry.promised <= wall && !entry.isAt(it.ring) } == true }
        if (before.any(isRepeated)) return
        val alarms = before.map { stored(it.id) }
        // A one-time alarm that is late is shown as off if its day is over, and that is what comes back.
        before.zip(alarms).filter { (_, alarm) -> !alarm.isEnabled }.forEach { (promise, _) ->
            promise.isOn = false
            promise.ring = null
        }
        val deletedAt = wall
        note("delete $before", ids) {
            ids.forEach(promises::remove)
            controller.deleteAlarms(alarms)
        }
        if (chance(3)) return
        pass(random.nextLong(90_000))
        note("undo") {
            controller.restoreAlarms(alarms, deletedAt) { restored ->
                before.zip(restored).forEach { (promise, id) ->
                    promise.id = id
                    val ring = promise.ring
                    val wasLate = ring != null && ring <= deletedAt && ring != promise.snoozedUntil
                    if (wasLate && (promise.isRepeating || ring != promise.on(promise.date, zone))) {
                        // What is not in its row is lost.
                        promise.ring = promise.nextRing(deletedAt, zone)
                    }
                    val during = promise.nextRing(deletedAt, zone)?.takeIf { wall - it in 0..MINUTE }
                    val isMissed = promise.ring.let { it != null && wall - it > MINUTE }
                    if (promise.isRepeating && isMissed && during != null) promise.ring = during
                    // If that is too late, a snooze that ends later is lost, too.
                    val isOver = promise.ring.let { it != null && wall - it > MINUTE }
                    if (promise.isRepeating && isOver) promise.snoozedUntil = null
                    promise.recover(wall, zone, isForgotten = true)
                    preferSnooze(promise)
                    // It rings at once, but there is no later time for it on the clock.
                    if (promise.isRepeating && promise.isDue()) {
                        promise.snoozedUntil = promise.ring
                    }
                    promises[id] = promise
                }
            }
        }
    }

    private fun dismiss(id: Int) {
        while (inFlight.any { it.id == id }) deliver()
        note("dismiss $id", listOf(id)) { controller.stopAlarm(id) }
        toReport -= id
        val promise = promises[id]?.copy() ?: return
        promises[id] = promise
        promise.ring?.takeIf { it <= wall && it !in promise.lostRings }?.let { promise.rang(it) }
        promise.snoozedUntil = promise.snoozedUntil?.takeIf { it > wall }
        promise.ring = promise.nextRing(wall, zone)
        promise.isKeptOn = !promise.isRepeating && promise.ring != null
        // It stays on if that could not be written.
        val row = store.getRow(id)?.takeIf { (isFailing || promise.isDayUnclear) && it.alarm.isEnabled }
        if (promise.isRepeating || promise.ring != null) return
        if (row != null) {
            promise.date = dateOf(row)
            promise.ring = promise.nextRing(wall, zone)
        } else {
            promise.isOn = false
            if (promise.isOneShot) promises.remove(id)
        }
    }

    /** Finds out what the app has done where it may do one thing or another. */
    private fun settle() {
        mayRepeat()
        settleOneTimeAlarms()
        promises.values.filter { !it.isOn && store.isUnsaved(it.id) && isOnInRow(it.id) }
            .forEach { it.isOn = true } // nobody could write that it is over
        promises.values.filter { !it.isRepeating && it.hasRung && store.rows[it.id]?.alarm?.skippedDay != 0L }.forEach {
            // It rang on its day, and only a snooze is left, which stays that way wherever the user goes.
            it.date = LocalDate.EPOCH
            if (it.ring.let { ring -> ring != null && ring > wall }) it.ring = it.nextRing(wall, zone)
        }
        mayRepeat()
        for (promise in promises.values.filter { it.lostRings.isNotEmpty() }) {
            val coming = (held.values + inFlight).filter { it.isLostRingOf(promise) }
            // Those that were cut off may still be repeated when the app is opened.
            promise.lostRings.retainAll { ring -> wall - ring in 0..MINUTE || coming.any { it.isAt(ring) } }
            coming.map { it.promised }.filter { it <= wall }.minOrNull()?.let {
                if (store.getRow(promise.id)?.alarm?.rangAt == 0L) promise.rangAt = null
                promise.ring = it
                if (isOnInRow(promise.id)) promise.isOn = true
                if (it == snoozeEnd(store.getRow(promise.id)!!)) promise.snoozedUntil = it
            }
            // Now the app has noted it.
            val scheduledFor = store.rows[promise.id]?.scheduledFor ?: 0
            promise.lostRings.removeAll { it == promise.ring && it == scheduledFor }
            // Or it has noted that it is over.
            val isLate = promise.ring.let { it != null && wall - it > MINUTE }
            if (isLate && abs(scheduledFor) !in 1..wall && coming.none { it.isAt(promise.ring) }) forgetRing(promise)
        }
        settleOneTimeAlarms()
    }

    /**
     * If the time of a one-time alarm that rang is ahead again after travelling, it may ring again or be over. One that
     * was jumped over by setting the clock is turned off as soon as the app is opened.
     */
    private fun settleOneTimeAlarms() {
        val over = promises.values.filter {
            val isAhead = it.ring != null && it.ring!! > wall
            val isOver = it.ring == null && it.id !in ringing || isAhead && it.hasRung
            isOver && !it.isRepeating && it.isOn && it.snoozedUntil == null &&
                store.getRow(it.id)?.alarm?.isEnabled != true
        }
        for (promise in over) {
            promise.isOn = false
            promise.ring = null
            if (promise.id !in store.rows) promises.remove(promise.id)
        }
    }

    private fun snooze(id: Int, minutes: Int) {
        while (inFlight.any { it.id == id }) deliver()
        doSnooze(id, minutes)
    }

    private fun doSnooze(id: Int, minutes: Int) = note("snooze $id for $minutes", listOf(id)) {
        promises[id]?.copy()?.let {
            it.ring?.takeIf { ring -> ring <= wall }?.let { ring -> it.rang(ring) }
            it.isOn = true
            it.hasRung = true
            it.snoozedUntil = wall + minutes * MINUTE
            it.ring = it.nextRing(wall, zone)
            promises[id] = it
        }
        val isOff = store.rows[id]?.alarm?.isEnabled == false
        controller.snoozeAlarm(id, minutes)
        toReport -= id
        // An alarm has one place, and as nobody can read when it rings otherwise, that is for the snooze.
        if (store.isUnreadable) promises[id]?.let { it.lostRings += listOfNotNull(it.scheduleOf(wall, zone)?.second) }
        if (isFailing && isOff) promises[id]?.isDayUnclear = true
    }

    // What happens to the phone

    /** Time passes. AlarmManager sends what is due, and most of it arrives at once. */
    private fun pass(millis: Long) {
        log += "pass $millis"
        val end = elapsed + millis
        while (true) {
            fire()
            while (inFlight.isNotEmpty() && (end - elapsed > MINUTE / 2 || !chance(8))) deliver()
            val next = held.values.map { maxOf(it.ring - wall, it.notBefore - elapsed) }.filter { it > 0 }.minOrNull()
            if (isDozing || next == null || elapsed + next > end) break
            elapse(next)
        }
        withoutRing { elapse(end - elapsed) }
        fire()
    }

    /**
     * The clock moves on, but nothing rings that would schedule those beyond the limit. Nobody knows of them, so they
     * may be lost if their time comes.
     */
    private fun withoutRing(move: () -> Unit) {
        val unknown = nextRings().drop(countPlaces())
        move()
        unknown.filter { it.ring!! <= wall }.forEach(::forgetRing)
    }

    private fun Promise.isDue() = ring.let { it != null && it <= wall }

    /** The app does not know of the next ring, so that may be lost. */
    private fun forgetRing(promise: Promise) {
        promise.lostRings += promise.ring!!
        if (promise.snoozedUntil.let { it != null && it <= wall }) promise.snoozedUntil = null
        promise.ring = promise.nextRing(wall, zone)
    }

    /** AlarmManager has dropped what is due. The app only finds out if it knew of it. */
    private fun recover(promise: Promise) {
        val due = promise.ring?.takeIf { it <= wall }
        // The app may count it by the end it had before the clock was changed by less than a second.
        val isAtLimit = due != null && due == promise.snoozedUntil && wall - due in MINUTE - 1_000..MINUTE
        when {
            isAtLimit && !isOpenInRow(promise.id) -> forgetRing(promise)
            due != null && promise.id in ringing -> {
                promise.rang(due)
                promise.isRingUnnoted = true
                forgetRing(promise)
            }

            due != null && due in promise.lostRings -> forgetRing(promise)
            else -> promise.recover(wall, zone, isForgotten = true)
        }
    }

    private fun isOpenInRow(id: Int) = wall - abs(store.getRow(id)?.scheduledFor ?: 0) <= MINUTE

    /** A one-time alarm that was set anew while it rang can have both. While the snooze is ahead, only that counts. */
    private fun preferSnooze(promise: Promise) {
        val isAhead = promise.snoozedUntil.let { it != null && it > wall }
        if (!promise.isRepeating && isAhead && promise.isDue()) forgetRing(promise)
    }

    private fun elapse(millis: Long) {
        wall += millis
        elapsed += millis
    }

    private fun fire() {
        if (foreignAlarm.let { it != null && it <= wall }) foreignAlarm = null
        if (isDozing) return
        held.values.filter { it.ring <= wall && it.notBefore <= elapsed }.sortedBy { it.ring }.forEach {
            held.remove(it.id)
            oneShots.remove(it.id)
            inFlight += it
        }
    }

    private fun deliver() {
        val entry = inFlight.removeFirst()
        delivered = entry
        note("deliver $entry to ${promises[entry.id]}") {
            controller.onAlarmTriggered(entry.id, isSnooze = entry.isSnooze, ringAt = entry.ring)
        }
        delivered = null
        if (store.isUnreadable && entry.isSnooze) {
            // Nobody knows whether that was the last one, so the app forgets the one that is stored.
            promises[entry.id]?.takeIf { it.snoozedUntil != null }?.let {
                it.lostRings += it.snoozedUntil!!
                it.snoozedUntil = null
                it.ring = it.nextRing(wall, zone)
            }
        }
        // Nobody can schedule what follows, so if its time comes as well, nobody knows of it.
        if (store.isUnreadable) promises[entry.id]?.let { it.lostRings += listOfNotNull(it.ring) }
        // If it could not be noted that it is repeated, it counts as heard.
        promises[entry.id]?.takeIf { entry.isAt(it.ring) && (entry.isLostRingOf(it) || entry.isAt(it.rangAt)) }?.let {
            forgetRing(it)
            it.lostRings -= entry.promised
        }
        settleOneTimeAlarms()
    }

    /** What is on its way to the app comes before the user can do something to the same alarm. */
    private fun arrive(ids: List<Int>) {
        while (inFlight.any { it.id in ids }) deliver()
        if (findLost().any { it.id in ids }) doAnything()
        if (store.rowsUntilFull != Int.MAX_VALUE || store.isStorageFull) remember()
    }

    /** Then AlarmManager would wait longer for a snooze that is late, which it still holds as far as the app knows. */
    private var isSetBack = false

    private fun setClock(step: Long) {
        backup = null
        if (isExact && isDozing) {
            // For whom sets the clock, alarm clocks do not wait any longer.
            isDozing = false
            fire()
        }
        log += "$wall: clock $step"
        val ends = store.rows.keys.associateWith { snoozeEnd(store.getRow(it)!!) }
        withoutRing { wall += step }
        // What is repeated comes at once, whatever the time is now.
        promises.values.filter { it.lostRings.any { ring -> ring - wall in 0..MINUTE } }
            .forEach { it.lostRings += wall }
        inFlight.replaceAll { it.copy(isOutdated = true) }
        // A snooze takes as long as chosen. After a reboot nobody knows more than its end on the wall clock.
        val moved = promises.values.filter { it.snoozedUntil != null && store.getRow(it.id)?.snoozeBoot == boot }
        moved.forEach {
            val isNext = it.ring == it.snoozedUntil
            it.snoozedUntil = it.snoozedUntil!! + step
            if (isNext) it.ring = it.snoozedUntil
        }
        val lostSnoozes = held.values.filter { it.isSnooze && it.isLostRingOf(promises.getValue(it.id)) }.map { it.id }
        promises.values.filter { ends[it.id] in it.lostRings || it.id in lostSnoozes || isSnoozeOpen(it) }
            .forEach { it.lostRings += snoozeEnd(store.getRow(it.id)!!) }
        // It is off already, but about to ring again, as it was cut off. If that is ahead again, it counts as off.
        promises.values.filter { !it.isOn && it.ring.let { ring -> ring != null && ring > wall } }.forEach(::forgetRing)
        val ids = moved.map { it.id }.toSet()
        val move = { entry: Entry ->
            val isMoved = entry.isSnooze && entry.id in ids && !entry.isLostRingOf(promises.getValue(entry.id))
            val isBehind = entry.promised < entry.ring && entry.ring <= wall - step && step < 0
            if (isMoved) entry.copy(promised = entry.promised + step, isBehind = isBehind) else entry
        }
        inFlight.replaceAll(move)
        held.replaceAll { _, entry -> move(entry) }
        fire()
        if (chance(2)) while (inFlight.isNotEmpty()) deliver()
        isSetBack = step < 0
        clockChanged(isZone = false) { controller.rescheduleEnabledAlarms(clockChanged = true) }
        isSetBack = false
        while (inFlight.isNotEmpty()) deliver()
    }

    /** The process ended before it could note that a snooze rang, so the row still has that. */
    private fun isSnoozeOpen(promise: Promise): Boolean {
        val row = store.getRow(promise.id)!!.alarm
        return promise.snoozedUntil == null && row.snoozedUntil != 0L && row.rangAt < (promise.rangAt ?: 0)
    }

    private fun travel(to: ZoneId) {
        backup = null
        zone = to
        clockChanged(isZone = true) { controller.rescheduleEnabledAlarms() }
    }

    private fun today() = Instant.ofEpochMilli(wall).atZone(zone).toLocalDate()

    private fun clockChanged(isZone: Boolean, reschedule: () -> Unit) {
        note("clock changed to $zone") { reschedule(isZone, reschedule) }
        if (isZone) return
        // Those that were lost or jumped over stay on, as setting the clock may be a mistake.
        toReport.filter(::isOnInRow).forEach { promises[it]?.isOn = true }
        toReport.clear()
    }

    private fun reschedule(isZone: Boolean, reschedule: () -> Unit) {
        inFlight.replaceAll { it.copy(isOutdated = true) }
        val saved = store.rows.mapValues { LocalDate.ofEpochDay(it.value.savedOn) }
        reschedule()
        promises.values.forEach { promise ->
            if (today() < saved.getValue(promise.id)) redate(promise)
            val justRang = promise.id in ringing || promise.rangAt.let { it != null && abs(wall - it) <= MINUTE }
            promise.recover(wall, zone, isForgotten = false, staysOn = !isZone || justRang)
        }
    }

    /** If the date goes back, a one-time alarm keeps its date or gets the next possible one. */
    private fun redate(promise: Promise) {
        if (promise.isRepeating || !promise.isOn) return
        val earlier = promise.copy().apply { setDate(wall, zone) }.date
        val row = store.getAlarmForReschedule(promise.id)?.alarm?.takeIf { it.skippedDay == 0L } ?: return
        val date = today().plusDays(if (row.isTomorrow()) 1 else 0)
        if (date == earlier) promise.date = date
    }

    private fun killProcess() {
        log += "kill"
        val unsaved = promises.keys.filter(store::isUnsaved)
        // Android has forgotten the intents of rings that nobody could note. Until then the app would trust its rows.
        val lost = promises.values.filter { it.lostRings.isNotEmpty() }.map { it.id }
        intents.removeAll((unsaved + lost).filter { it !in held })
        store.killProcess()
        executor.tasks.clear()
        controller = newController()
        // One that rang and is still on, as that could not be written either, counts as cut off.
        heard.clear()
        isRepairNeeded = isRepairNeeded || unsaved.isNotEmpty()
        unsaved.mapNotNull { store.rows[it] }.forEach { row ->
            val isDayUnclear = promises.getValue(row.alarm.id).isDayUnclear
            promises[row.alarm.id] = fromRow(row).also { it.isDayUnclear = isDayUnclear }
        }
    }

    /** A one-time alarm that is still on may have been cut off with the process, or its dismissal was not written. */
    private fun mayRepeat() = promises.values
        .filter { !it.isRepeating && it.ring == null && (it.isOn || isOnInRow(it.id)) }
        .filter { it.id !in heard || abs(wall - (it.rangAt ?: 0)) > MINUTE }
        .forEach { promise ->
            val rangAt = store.rows[promise.id]?.alarm?.rangAt // even if that is ahead again
            val rings = listOfNotNull(promise.rangAt, rangAt, promise.on(today(), zone))
            promise.lostRings += rings.filter { abs(wall - it) <= MINUTE }.map { minOf(it, wall) }
        }

    private fun isOnInRow(id: Int) = store.rows[id]?.alarm?.isEnabled == true

    /** Whether something is wrong that the app can only notice with its next operation. */
    private var isRepairNeeded = false

    /** The day of a one-time alarm, unless only a snooze of it is left. */
    private fun dateOf(row: AlarmRow): LocalDate = when {
        row.alarm.skippedDay != 0L -> LocalDate.EPOCH
        else -> LocalDate.ofEpochDay(row.savedOn).plusDays(if (row.alarm.isTomorrow()) 1 else 0)
    }

    /** The end of a snooze moves with the clock, unless the phone was restarted. */
    private fun snoozeEnd(row: AlarmRow) =
        if (row.snoozeBoot == boot) wall - elapsed + row.snoozedUntilElapsed else row.alarm.snoozedUntil

    /** Nobody knows any more what happened to an alarm since its [row] was written, but AlarmManager may. */
    private fun fromRow(row: AlarmRow) = promise(row.alarm.id, row.alarm).also {
        it.savedOn = LocalDate.ofEpochDay(row.savedOn)
        it.date = dateOf(row)
        it.skipped = row.alarm.skippedDay.takeIf { day -> day != 0L }?.let(LocalDate::ofEpochDay)
        it.snoozedUntil = snoozeEnd(row).takeIf { row.alarm.snoozedUntil != 0L }
        it.rangAt = row.alarm.rangAt.takeIf { at -> at != 0L }
        it.hasRung = it.rangAt != null
        val isSnooze = row.scheduledFor == row.alarm.snoozedUntil
        val open = (if (isSnooze) snoozeEnd(row) else abs(row.scheduledFor)).takeIf { ring -> ring in 2..wall }
        // Nobody knows whether that came or not.
        val over = it.snoozedUntil?.takeIf { until -> open == null && until <= wall }
        if (over != null) {
            it.snoozedUntil = null
            it.lostRings += over
        }
        it.ring = open ?: it.nextRing(wall, zone)
        it.lostRings += (held.values + inFlight).filter { entry -> entry.id == it.id }.map { entry -> entry.promised }
        // Then the app does not know that this is scheduled.
        if (row.scheduledFor == UNKNOWN_SCHEDULE) it.lostRings += listOfNotNull(it.ring)
    }

    /** Until the app does something again. That may be at once, too late for a ring, or much too late. */
    private fun randomLoss() = when (random.nextInt(3)) {
        0 -> random.nextLong(MINUTE)
        1 -> random.nextLong(MINUTE, 10 * MINUTE)
        else -> random.nextLong(9 * HOUR)
    }

    /** The process ends when AlarmManager has just sent a ring, before anything is written or heard. */
    private fun loseRing() {
        while (inFlight.isNotEmpty()) deliver()
        val next = promises.values.mapNotNull { it.ring }.filter { it > wall }.minOrNull()
        if (ringing.isNotEmpty() || isDozing || next == null) return
        withoutRing { elapse(next - wall) }
        fire()
        log += "lost: $inFlight"
        inFlight.clear()
        killProcess()
        pass(randomLoss())
        doAnything()
    }

    /** Android drops all alarm clocks with the permission and ends the process. The app only hears of its return. */
    private fun changePermission() {
        if (isExact) {
            log += "permission taken"
            isExact = false
            held.values.removeAll { it.isExact }
            killProcess()
            pass(randomLoss())
            if (chance(2)) return doAnything()
        }
        isExact = true
        note("permission given") { controller.rescheduleEnabledAlarms() }
    }

    /** Nothing can be written for a while. What the app has to know about rings counts until its process ends. */
    private fun fillStorage() {
        log += "storage fills up"
        store.rowsUntilFull = random.nextInt(6)
        repeat(random.nextInt(1, 6)) {
            when (random.nextInt(6)) {
                0 -> pass(randomTime())
                1 -> killProcess()
                2 -> note("open app") { controller.rescheduleEnabledAlarmsAsync() }
                else -> tryUserOperation()
            }
            ringing.keys.toList().forEach { if (chance(3)) snooze(it, random.nextInt(1, 20)) else dismiss(it) }
        }
        if (chance(2)) {
            doAnything()
            check()
        }
        log += "storage is free"
        store.rowsUntilFull = Int.MAX_VALUE
        store.isStorageFull = false
        doAnything()
    }

    private val isFailing get() = store.isStorageFull || store.isUnreadable

    private var before = emptyMap<Int, Promise>()
    private var rowsBefore = emptyMap<Int, Alarm>()

    private fun remember() {
        before = promises.toMap()
        rowsBefore = before.keys.associateWith(::stored)
    }

    /** Whether it was done depends on when the storage was full. */
    private fun tryUserOperation() {
        while (inFlight.isNotEmpty()) deliver()
        remember()
        userOperation(takesTime = false)
        if (!store.isStorageFull) return
        for ((id, promise) in before) {
            if (promises[id] === promise || id !in store.rows) continue
            val now = stored(id)
            val old = rowsBefore.getValue(id)
            // A ring that is due is skipped by noting that it rang.
            if (now.rangAt > old.rangAt) continue
            val isSame = now.copy(snoozedUntil = 0, rangAt = 0) == old.copy(snoozedUntil = 0, rangAt = 0)
            if (!isSame) continue
            log += "not done: $promise"
            promises[id] = promise.copy().apply {
                // The end of a snooze counts, even if the rest of the change does not.
                if (now.snoozedUntil == 0L && snoozedUntil != null) {
                    snoozedUntil = null
                    if (ring.let { it == null || it > wall }) ring = nextRing(wall, zone)
                }
                // A ring that was due has been cancelled.
                if (isDue() && store.getRow(id)!!.scheduledFor !in 1..wall) forgetRing(this)
            }
        }
    }

    /** The database cannot be read for a while. Alarms ring all the same, but nobody can note that. */
    private fun breakDatabase() {
        isDozing = false
        fire()
        while (inFlight.isNotEmpty()) deliver()
        log += "database breaks"
        store.isUnreadable = true
        repeat(random.nextInt(1, 5)) {
            when (random.nextInt(4)) {
                0, 1 -> pass(if (chance(2)) randomTime() else randomLoss())
                2 -> killProcess()
                else -> note("open app") { controller.rescheduleEnabledAlarmsAsync() }
            }
            ringing.keys.toList().forEach { if (chance(3)) snooze(it, random.nextInt(1, 20)) else dismiss(it) }
        }
        log += "database works"
        store.isUnreadable = false
        // Nobody could schedule these, or note that.
        promises.values.filter { it.isDue() && abs(store.getRow(it.id)!!.scheduledFor) != it.ring }
            .forEach { it.lostRings += it.ring!! }
        doAnything()
    }

    /** The system replaces the database by an older one, in this process or one of its own. */
    private fun restoreBackup() {
        val backup = backup ?: return
        while (inFlight.isNotEmpty()) deliver()
        ringing.keys.toList().forEach(::dismiss)
        log += "restore of ${backup.madeAt}"
        controller.cancelAllAlarms()
        store.replaceAll(backup.rows)
        promises.clear()
        backup.promises.map { it.copy() }.associateByTo(promises) { it.id }
        withoutRing {}
        if (chance(2)) killProcess()
        if (chance(3)) {
            // It ends before it is done.
            killProcess()
            pass(randomLoss())
            return doAnything()
        }
        store.forgetBoot()
        // Nobody knows whether these rang on the other phone just now.
        for (promise in promises.values.filter { it.isDue() && it.ring != it.snoozedUntil }) {
            val snooze = promise.snoozedUntil?.takeIf { it <= wall }
            if (snooze != null) {
                promise.lostRings += promise.ring!!
                promise.ring = snooze
            } else if (promise.isRepeating || !promise.isOn || promise.ring != promise.on(promise.date, zone)) {
                forgetRing(promise)
            }
        }
        promises.values.forEach(::preferSnooze)
        note("restored") { controller.rescheduleEnabledAlarms() }
    }

    /** AlarmManager forgets everything, and time passes until the app may repair that. */
    private fun forget(offFor: Long) {
        // The app may already have scheduled the one after what is on its way.
        val sent = inFlight.map { it.id }
        val following = inFlight.mapNotNull { store.getRow(it.id) }.associate { it.alarm.id to it.scheduledFor }
        killProcess()
        following.forEach { (id, ring) -> promises[id]?.let { it.lostRings += ring } }
        held.clear()
        intents.clear()
        oneShots.clear()
        inFlight.clear()
        backup = null
        ringing.clear()
        mutableRinging.value = RingingState()
        withoutRing { elapse(offFor) }
        promises.values.forEach(::readSnooze)
        promises.values.filter { it.isRingUnnoted && store.rows[it.id]?.alarm?.rangAt != it.rangAt }
            .forEach { it.rangAt = null }
        // The app has counted these as missed while they were on their way.
        promises.values.filter { it.id in sent && !it.isRepeating && it.isDue() && !isOnInRow(it.id) }.forEach {
            it.isOn = false
            it.ring = null
        }
        // One that counted as missed before it arrived after all does not ring again.
        promises.values.filter { it.hasRung && it.ring == null && store.rows[it.id]?.alarm?.isEnabled == false }
            .forEach { it.isOn = false }
        promises.values.forEach {
            recover(it)
            preferSnooze(it)
            it.lostRings -= it.ring ?: 0
            it.isKeptOn = !it.isRepeating && it.hasRung && it.ring != null
        }
    }

    /** After a reboot nobody knows more of a snooze than its end in the row, even if it has rung since. */
    private fun readSnooze(promise: Promise) {
        val end = store.rows[promise.id]?.alarm?.snoozedUntil?.takeIf { it != 0L } ?: return
        val known = promise.snoozedUntil
        if (known != null && abs(end - known) < 1_000) {
            if (promise.ring == known) promise.ring = end
            promise.snoozedUntil = end
        } else {
            promise.lostRings += end
        }
    }

    private fun reboot() {
        log += "reboot"
        forget(offFor = if (chance(2)) random.nextLong(90_000) else random.nextLong(9 * HOUR))
        boot++
        elapsed = 0
        if (chance(3)) save(newAlarm(isOn = true))
        note("boot completed") {
            if (chance(3)) controller.rescheduleEnabledAlarms(clockChanged = true)
            controller.rescheduleEnabledAlarms()
        }
    }

    private fun forceStop() {
        log += "force stop"
        forget(offFor = random.nextLong(3 * MINUTE))
        // An assistant may start the app without showing its list.
        if (chance(2)) save(newAlarm(isOn = true)) else note("open app") { controller.rescheduleEnabledAlarmsAsync() }
        note("open app") { controller.rescheduleEnabledAlarmsAsync() }
    }

    /** One operation during which AlarmManager refuses everything. The next one has to make up for it. */
    private fun refuse() {
        log += "refusing"
        isRefusing = true
        userOperation(takesTime = false)
        isRefusing = false
        check(except = refused)
        doAnything()
    }

    /** Whatever it is, it has to repair what was left undone. */
    private fun doAnything() = note("anything") {
        // An import that cannot be written ends there.
        val isImport = chance(2)
        if (isImport) controller.importAlarms(listOf(newAlarm(isOn = false)))
        if (!isImport || store.isStorageFull) controller.rescheduleEnabledAlarmsAsync()
    }

    private fun mayDie() {
        if (--callsUntilDeath == 0) throw ProcessDied()
    }

    /** Whether the process died within [operation]. */
    private fun dieWithin(operation: () -> Unit): Boolean = try {
        callsUntilDeath = random.nextInt(1, 7)
        operation()
        false
    } catch (_: ProcessDied) {
        killProcess()
        toReport.clear() // it was about to tell the user
        true
    } finally {
        callsUntilDeath = Int.MAX_VALUE
    }

    /** The process dies in the middle of an operation. The next one, whichever it is, has to finish it. */
    private fun dieWithin() {
        while (inFlight.isNotEmpty()) deliver()
        if (ringing.isNotEmpty() || isDozing) return
        val before = promises.mapValues { it.value.copy() }
        val next = promises.values.filter { it.ring != null && it.ring!! > wall }.minByOrNull { it.ring!! }
        if (next != null && chance(3)) {
            // Within that of a ring. It has started, and the system repeats that.
            elapse(next.ring!! - wall)
            fire()
            val ring = inFlight.firstOrNull() ?: return
            val id = ring.id
            if (!dieWithin(::deliver)) return
            delivered = null
            when (random.nextInt(4)) {
                0 -> dismiss(id)
                1 -> snooze(id, 5)
                2 -> {
                    // It is over, but may come again.
                    ringing.clear()
                    val row = store.rows[id]
                    val isNoted = row != null && abs(row.scheduledFor) != ring.ring
                    promises[id]?.lostRings += if (isNoted) row.alarm.rangAt else ring.promised
                    pass(randomLoss())
                    doAnything()
                }
                else -> {
                    note("open app") { controller.rescheduleEnabledAlarmsAsync() }
                    pass(MINUTE / 10)
                    while (inFlight.isNotEmpty()) deliver()
                }
            }
            return
        }
        if (!dieWithin { userOperation(takesTime = false) }) return
        log += "died"
        adopt(before)
        doAnything()
    }

    /** Whatever the user did is either done or not, which the rows tell. */
    private fun adopt(before: Map<Int, Promise>) {
        val after = promises.toMap()
        promises.clear()
        store.rows.values.forEach { row ->
            val id = row.alarm.id
            promises[id] = listOfNotNull(after[id], before[id]).filter { matches(row.alarm, it) }
                .maxByOrNull { promise ->
                    val isSameRing = row.alarm.rangAt == (promise.rangAt ?: 0)
                    // What was due and still is has not changed.
                    val isStillDue = row.scheduledFor in 1..wall && row.scheduledFor == promise.ring
                    val isSameDay = promise.isRepeating || promise.date == dateOf(row)
                    listOf(isSameRing, isStillDue, isSameDay).count { it }
                }
                ?: fromRow(row)
            // A ring that is due may be gone if the user was about to turn it off.
            val wasTurnedOff = after[id]?.isOn != true && row.scheduledFor == UNKNOWN_SCHEDULE
            if (wasTurnedOff) promises.getValue(id).let { if (it.isDue()) forgetRing(it) }
        }
    }

    private fun matches(alarm: Alarm, promise: Promise) =
        (alarm.isEnabled == promise.isOn || promise.isDue()) &&
        alarm.timeInMinutes == promise.minute && promise(alarm.id, alarm).weekDays == promise.weekDays &&
        (!promise.isRepeating || alarm.skippedDay == (promise.skipped?.toEpochDay() ?: 0)) &&
        abs(stored(alarm.id).snoozedUntil - (promise.snoozedUntil ?: 0)) < 1_000

    /** The rest of a large import is lost with the process, but the soonest alarms are always there. */
    private fun importAndDie() {
        val alarms = List(random.nextInt(100, 300)) { newAlarm(isOn = true) }
        log += "import ${alarms.size} and die"
        controller.importAlarms(alarms.map { it.copy() })
        val ids = store.rows.values.associate { it.alarm.label to it.alarm.id }
        for (alarm in alarms) {
            val id = ids.getValue(alarm.label)
            promises[id] = promise(id, alarm).apply { restart(wall, zone) }
        }
        repeat(random.nextInt(0, 3)) { executor.tasks.removeFirstOrNull()?.run() }
        killProcess()
        val isMissing = { promise: Promise -> (held.values + inFlight).none { it.fulfils(promise) } }
        val next = promises.values.filter { it.ring.let { ring -> ring != null && ring > wall } }.sortedBy { it.ring }
        val missing = next.firstOrNull(isMissing)?.ring ?: return
        // There may be more at the same time than are scheduled at once. Late ones have a place, too.
        if ((held.values + inFlight).none { it.ring <= missing }) fail("nothing rings before the first one that is missing: ${next.first()}, row ${store.rows[next.first().id]}")
        doAnything()
    }

    // Running the app

    private inline fun note(what: String, ids: List<Int> = emptyList(), block: () -> Unit) {
        log += "$wall: $what $ids"
        refused.clear()
        reported.clear()
        mayRepeat()
        settleLost()
        block()
        executor.drain()
        settleUncertain()
        if (reported.size >= 5) toReport.clear() // the app does not flood the user
    }

    /** What nobody has on its way, as AlarmManager dropped it or the process ended before it could note it. */
    private fun findLost() = promises.values.filter { promise ->
        promise.isDue() &&
            coming().none { it.fulfils(promise) && (!it.isExact || it.isAt(promise.ring) || it.promised <= wall) }
    }

    private fun coming() = held.values + inFlight + listOfNotNull(delivered)

    /** Every operation has to notice that: the ring comes at once or is over. */
    private fun settleLost() {
        if (store.isUnreadable) return
        // If one is that late, others may be on their way as well, so the app leaves them to the next operation.
        isRepairNeeded = delivered.let { it != null && wall - it.ring > MINUTE } && findLost().isNotEmpty()
        uncertain = emptyList()
        if (isRepairNeeded) return
        // Without knowing what was scheduled, the app only finds out when it is opened.
        openBefore = store.rows.values.filter { it.alarm.isEnabled && it.scheduledFor != UNKNOWN_SCHEDULE }
            .map { it.alarm.id }.toSet()
        // Of these the app may think that AlarmManager still has the ring, as it has another one.
        uncertain = promises.values.filter { it.isDue() } - findLost().toSet()
        recoverLost(findLost())
    }

    private var uncertain = emptyList<Promise>()
    private var openBefore = emptySet<Int>()

    private fun settleUncertain() {
        if (store.isUnreadable) return
        recoverLost(uncertain.filter { promises[it.id] === it }.intersect(findLost().toSet()))
    }

    private fun recoverLost(lost: Collection<Promise>) {
        val (on, off) = lost.partition { it.isOn }
        off.filter { wall - it.ring!! > MINUTE }.forEach { it.ring = null }
        // One that rang, and whose time was only ahead again after travelling, is not missed.
        val hasRung = on.filter { it.rangAt != null && it.ring != it.snoozedUntil }.map { it.id }.toSet()
        val over = on.onEach(::recover).filter { !it.isOn }.map { it.id } - hasRung
        // One that rings again after midnight, as it was cut off, is off already.
        toReport += over.filter { it in openBefore && it !in reported }
        if (over.isNotEmpty()) log += "over: $over"
    }

    private fun newController() = AlarmController(
        store = store,
        scheduler = Gateway(),
        executor = executor,
        isMainThread = { true },
        env = AlarmClockEnv(nowMillis = { wall }, zone = { zone }),
    )

    private inner class Gateway : AlarmSchedulerGateway {
        override fun scheduleAlarmClocks(alarms: List<ScheduledAlarm>): Set<Int> {
            mayDie()
            val refusedNow = HashSet<Int>()
            alarms.forEach { (alarm, ring) ->
                (if (isExact) intents else oneShots) += alarm.id
                val others = held.values.filter { it.id != alarm.id }
                val known = others.count { entry -> promises[entry.id]?.let { entry.isLostRingOf(it) } != true }
                // Without the database nobody knows which one a snooze could replace.
                if (known + otherAlarms >= 500 && !isRefusing && !store.isUnreadable) fail("AlarmManager is full")
                if (isRefusing) {
                    refusedNow += alarm.id
                } else {
                    // If it still holds a snooze, the app may only know the one before.
                    val isHeld = held[alarm.id].let { it != null && (it.isAt(ring) || isSetBack && !it.isExact) } ||
                        (held.values + inFlight).any { it.id == alarm.id && it.isSnooze }
                    val isUnclear = isOldEndAhead(alarm.id, ring)
                    if (isUnclear) promises[alarm.id]?.let { it.lostRings += ring }
                    val isOver = wall - ring > MINUTE && !isHeld && !isUnclear
                    if (isOver) fail("would ring much too late: ${promises[alarm.id]}, $ring", alarm.id)
                    val notBefore = if (ring - wall < 5_000) elapsed + 5_000 else 0
                    held[alarm.id] = Entry(alarm.id, ring, isSnooze = ring == alarm.snoozedUntil, notBefore, isExact)
                    (if (isExact) oneShots else intents) -= alarm.id
                }
            }
            refused += refusedNow
            return refusedNow
        }

        /** After the clock was set back nobody can tell whether Android still waits for the old end of a snooze. */
        private fun isOldEndAhead(id: Int, ring: Long) =
            id in held && store.rows[id].let { it != null && ring == snoozeEnd(it) && it.scheduledFor > wall }

        override fun cancelAlarmClock(alarm: Alarm) {
            mayDie()
            held.remove(alarm.id)
            intents.remove(alarm.id)
            oneShots.remove(alarm.id)
        }

        override fun getHeld(rings: List<ScheduledAlarm>): Set<Int> {
            val next = nextAlarmClock().takeIf { isExact } ?: Long.MAX_VALUE
            return rings.filter { (alarm, ring) -> next <= ring && alarm.id in intents || alarm.id in oneShots }
                .map { it.alarm.id }.toSet()
        }

        private fun nextAlarmClock() =
            (held.values.filter { it.isExact }.map { it.ring } + listOfNotNull(foreignAlarm)).minOrNull()

        override fun sendServiceAction(action: String, alarmId: Int) {
            if (action == AlarmService.ACTION_START_ALARM) rang(alarmId) else ringing.remove(alarmId)
            mutableRinging.value = ringing.keys.mapNotNull { store.getAlarmForReschedule(it)?.alarm }
                .fold(RingingState()) { state, alarm -> state.start(alarm) }
        }

        override fun isRinging(alarmId: Int) = alarmId in ringing
        override fun scheduleUpcomingAlarm(alarm: Alarm, triggerTimeMillis: Long) = Unit
        override fun cancelUpcomingAlarm() = Unit
        override fun notifyObservers(updateWidgets: Boolean, refreshUi: Boolean) = Unit
        override fun showRemainingTimeToast(toastRequest: Int, remainingMillis: Long) = Unit
        override fun postMissedNotification(alarm: Alarm) {
            toReport -= alarm.id
            reported += alarm.id
        }

        override fun postToMain(action: () -> Unit) = action()
    }

    private var delivered: Entry? = null

    private fun rang(id: Int) {
        if (id !in store.rows) return // the service finds nothing to ring for
        val promise = promises[id] ?: fail("rang although it was deleted: $id")
        val ring = promise.ring
        // The clock may have been set back since it was sent.
        val isExpected = ring != null && (ring <= wall || delivered?.fulfils(promise) == true)
        if (!isExpected && id in ringing) {
            // It just goes on.
            promise.rangAt = delivered?.ring?.takeIf { it - wall in 0..MINUTE } ?: wall
            return
        }
        // An ordinary ring does not wait to find out that the one before it was dismissed at the same moment.
        val isSimultaneous = delivered.let {
            it != null && wall - it.ring <= 2_000 && (promise.rangAt ?: 0) - it.ring in 0..2_000
        }
        val isLost = delivered?.isLostRingOf(promise) == true
        val isRepeated = isSimultaneous || isLost || promise.isDayUnclear ||
            delivered.let { it != null && it.mayRepeat(promise) }
        if (!isExpected && !isRepeated && delivered?.isOutdated != true) fail("rang without a reason: $promise", id)
        if (delivered?.isSnooze == true) promise.snoozedUntil = null // even if its end is ahead again
        promise.rang(maxOf(if (isExpected) ring!! else wall, delivered?.ring ?: 0))
        promise.ring = promise.nextRing(wall, zone)
        ringing[id] = elapsed
        heard += id
    }

    private fun Promise.rang(ring: Long) {
        rangAt = if (ring - wall in 0..MINUTE) ring else wall
        hasRung = true
        isRingUnnoted = false
        if (snoozedUntil.let { it != null && it <= wall + 5_000 }) snoozedUntil = null
    }

    private fun nextRings() = promises.values.filter { it.ring != null }.sortedWith(compareBy({ it.ring }, { it.id }))

    private fun repeats(entry: Entry) = promises[entry.id]?.let { entry.mayRepeat(it) } == true

    /** One that is on its way or may ring again keeps its place until it arrives. */
    private fun countPlaces(): Int {
        val taken = held.values.count { entry ->
            // The app still knows of a snooze if nobody could note that it rang.
            val isKnown = store.getRow(entry.id)?.scheduledFor == entry.ring && !entry.isAt(promises[entry.id]?.ring)
            repeats(entry) || isKnown
        }
        return maxOf(0, MAX_SCHEDULED_ALARMS - inFlight.size - taken)
    }

    /** While another alarm clock is late as well, nobody can tell that this one is lost. That one repairs it. */
    private fun isHidden(promise: Promise) = isExact && promise.isDue() && wall - promise.ring!! <= MINUTE &&
        held.values.any { it.isExact && it.id != promise.id && it.ring <= promise.ring!! }

    /** Whether AlarmManager holds exactly the alarms that ring next, at their time. */
    private fun check(except: Set<Int> = emptySet()) {
        if (isRepairNeeded) return
        settle()
        val unknown = toReport.filter { it in store.rows }
        // If nothing can be written, some operations end early.
        if (unknown.isNotEmpty() && !isFailing) fail("nobody has heard of $unknown", unknown.first())
        val next = nextRings()
        val coming = (held.values + inFlight).groupBy { it.id }
        val isUnknown = { entry: Entry -> promises[entry.id]?.let { entry.isLostRingOf(it) } == true }
        val mayRing = { entry: Entry -> repeats(entry) || isUnknown(entry) || promises[entry.id]?.isDayUnclear == true }
        // The app does not count those that it does not know of.
        val places = MAX_SCHEDULED_ALARMS + inFlight.size + held.values.count(isUnknown)
        val wanted = next.take(places).map { it.id }.toSet()
        held.values.firstOrNull { it.id !in wanted && it.id !in except && !mayRing(it) }?.let { entry ->
            fail("should not ring: $entry, ${promises[entry.id]}, row ${store.rows[entry.id]}", entry.id)
        }
        for (promise in next.take(countPlaces())) {
            val id = promise.id
            val isComing = coming[id].orEmpty().any { it.fulfils(promise) && it.isUpToDate() }
            val mayBeOver = promise.isDayUnclear && promise.ring != promise.snoozedUntil
            if (!isComing && id !in except && !isHidden(promise) && !mayBeOver) {
                fail("will not ring: $promise, AlarmManager has ${coming[id]}, row ${store.rows[id]}", id)
            }
        }
        // One whose time has come may be off, as its day is over or as it is on its way for too long, but it rings.
        val due = promises.values.filter { it.id in ringing || it.ring != null && it.ring!! <= wall }.toSet()
        promises.values.firstOrNull { it.isOn && it !in due && !it.isDayUnclear && !store.getRow(it.id)!!.alarm.isEnabled }?.let {
            fail("is off: $it, ${store.rows[it.id]}", it.id)
        }
    }

    /** Runs tasks one by one, like the thread of the app. */
    private class StepExecutor : AbstractExecutorService() {
        val tasks = ArrayDeque<Runnable>()

        fun drain() {
            while (tasks.isNotEmpty()) tasks.removeFirst().run()
        }

        override fun execute(command: Runnable) {
            tasks += command
        }

        override fun <T> submit(task: Callable<T>): Future<T> {
            val result = CompletableFuture<T>()
            tasks += Runnable { result.complete(task.call()) }
            while (!result.isDone) tasks.removeFirst().run()
            return result
        }

        override fun shutdown() = Unit
        override fun shutdownNow() = emptyList<Runnable>()
        override fun isShutdown() = false
        override fun isTerminated() = false
        override fun awaitTermination(timeout: Long, unit: TimeUnit) = true
    }

    private companion object {
        val ZONES = listOf(
            "Europe/Berlin", "Europe/London", "Asia/Tokyo", "America/Los_Angeles", "Asia/Kolkata", "Pacific/Auckland",
            "Pacific/Honolulu", "UTC", "Europe/Moscow",
        )
    }
}
