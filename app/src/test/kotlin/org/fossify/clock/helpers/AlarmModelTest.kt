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
 * Does random things to random alarms on a phone that delays, refuses, forgets, travels and dies, and compares every
 * step with [Promise], a calculation of its own of what has to ring.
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

    /** With the environment variable it searches longer. */
    private fun runAll(count: Int, run: (seed: Int, random: Random) -> Unit) {
        val seeds = 1..count * (System.getenv("MODEL_RUNS")?.toInt() ?: 1)
        val failures = seeds.mapNotNull { seed ->
            mutableRinging.value = RingingState()
            runCatching { run(seed, Random(seed)) }.exceptionOrNull()
        }
        if (failures.isEmpty()) return
        val others = failures.drop(1).take(20).joinToString("\n") { it.message.orEmpty().substringBefore('\n') }
        val first = failures.first()
        throw AssertionError("${failures.size} of ${seeds.last} runs failed.\n$others\n\n${first.message}", first)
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

    /** The next ring. It stays when its time has come until it rang. */
    var ring: Long? = null

    /** It may ring or not. */
    var lostRing: Long? = null

    val isRepeating get() = weekDays.isNotEmpty()

    fun copy() = Promise(id, minute, weekDays, isOn, isOneShot).also {
        it.date = date
        it.savedOn = savedOn
        it.skipped = skipped
        it.snoozedUntil = snoozedUntil
        it.rangAt = rangAt
        it.hasRung = hasRung
        it.isKeptOn = isKeptOn
        it.ring = ring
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
        hasRung = false
        isKeptOn = false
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
    private val isExact = random.nextInt(4) != 0
    private val otherAlarms = random.nextInt(0, 10)

    // AlarmManager

    /**
     * @param promised the same as [ring], unless it is a snooze and the clock was changed since
     * @param isOutdated whether the clock or zone was changed while it was on its way
     */
    private data class Entry(
        val id: Int,
        val ring: Long,
        val isSnooze: Boolean,
        val notBefore: Long,
        val promised: Long = ring,
        val isOutdated: Boolean = false,
    )

    /** The app ignores changes of the clock below a second, and what comes less than 5 seconds early is not early. */
    private fun Entry.fulfils(promise: Promise) =
        id == promise.id && promise.ring.let { it != null && abs(promised - it) < 5_000 }

    /**
     * If a one-time alarm stayed on although it has just rung, that ring may also have been cut off by the end of the
     * process.
     */
    private fun Entry.mayRepeat(promise: Promise) = promise.isKeptOn && abs(ring - (promise.rangAt ?: 0)) < 1_000

    private val held = LinkedHashMap<Int, Entry>()

    /** Pending intents, which may outlive their alarm. */
    private val intents = HashSet<Int>()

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

    // The truth

    private val promises = LinkedHashMap<Int, Promise>()
    private val log = ArrayList<String>()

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
        if (chance(6)) intents.retainAll(held.keys)
        if (chance(3) && inFlight.isNotEmpty()) deliver()
        when (random.nextInt(12)) {
            0, 1, 2 -> pass(randomTime())
            3 -> pass(random.nextLong(5_000))
            4 -> killProcess()
            5 -> note("open app") { controller.rescheduleEnabledAlarmsAsync() }
            6 -> setClock(randomClockStep())
            7 -> travel(ZoneId.of(ZONES.random(random)))
            8 -> if (chance(2)) reboot() else forceStop()
            9 -> refuse()
            10 -> if (isMany && chance(2)) importAndDie() else dieWithin()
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
            else -> note("delete a sound") { controller.resetDeletedSoundUri("sound", "", "sound") }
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
        alarms.forEach { alarm ->
            val id = ids[alarm.label] ?: fail("$alarm was not imported")
            promises[id] = promise(id, alarm).apply { restart(wall, zone) }
        }
    }

    private fun save(alarm: Alarm) = note("save $alarm") {
        val wall = wall
        controller.saveAlarm(alarm) { id ->
            promises[id] = promise(id, alarm).apply { restart(wall, zone) }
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
            controller.saveAlarm(edited)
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
        note("skip $promise", listOf(id)) {
            val after = promise.copy()
            val due = after.ring?.takeIf { it <= wall }
            val afterSnooze = after.scheduleOf(wall, zone)
            when {
                due == null && after.ring == after.snoozedUntil && afterSnooze != null -> after.snoozedUntil = null
                !after.isRepeating -> after.isOn = false
                due != null -> after.rang(due)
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
        if (before.isEmpty() || ids.any { it in ringing }) return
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
                    promise.recover(wall, zone, isForgotten = true)
                    // It rings at once, but there is no later time for it on the clock.
                    if (promise.isRepeating && promise.ring.let { it != null && it <= wall }) {
                        promise.snoozedUntil = promise.ring
                    }
                    promises[id] = promise
                }
            }
        }
    }

    private fun dismiss(id: Int) {
        note("dismiss $id", listOf(id)) { controller.stopAlarm(id) }
        val promise = promises[id]?.copy() ?: return
        promises[id] = promise
        promise.ring?.takeIf { it <= wall }?.let { promise.rang(it) }
        promise.ring = promise.nextRing(wall, zone)
        promise.isKeptOn = !promise.isRepeating && promise.ring != null
        if (!promise.isRepeating && promise.ring == null) {
            promise.isOn = false
            if (promise.isOneShot) promises.remove(id)
        }
    }

    /** Finds out what the app has done where it may do one thing or another. */
    private fun settle() {
        settleOneTimeAlarms()
        promises.values.filter { !it.isRepeating && it.hasRung && store.rows[it.id]?.alarm?.skippedDay != 0L }.forEach {
            // It rang on its day, and only a snooze is left, which stays that way wherever the user goes.
            it.date = LocalDate.EPOCH
            if (it.ring.let { ring -> ring != null && ring > wall }) it.ring = it.nextRing(wall, zone)
        }
        for (promise in promises.values.filter { it.lostRing != null }) {
            val found = (held.values + inFlight).any { it.id == promise.id && it.promised == promise.lostRing }
            if (found) promise.ring = promise.lostRing
            promise.lostRing = null
        }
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
                store.rows[it.id]?.alarm?.isEnabled != true
        }
        for (promise in over) {
            promise.isOn = false
            promise.ring = null
            if (promise.id !in store.rows) promises.remove(promise.id)
        }
    }

    private fun snooze(id: Int, minutes: Int) = note("snooze $id for $minutes", listOf(id)) {
        promises[id]?.copy()?.let {
            it.isOn = true
            it.snoozedUntil = wall + minutes * MINUTE
            it.ring = it.nextRing(wall, zone)
            promises[id] = it
        }
        controller.snoozeAlarm(id, minutes)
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
        unknown.filter { it.ring!! <= wall }.forEach {
            it.lostRing = it.ring
            it.ring = it.nextRing(wall, zone)
        }
    }

    private fun elapse(millis: Long) {
        wall += millis
        elapsed += millis
    }

    private fun fire() {
        if (isDozing) return
        held.values.filter { it.ring <= wall && it.notBefore <= elapsed }.sortedBy { it.ring }.forEach {
            held.remove(it.id)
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
    }

    /** What is on its way to the app comes before the user can do something to the same alarm. */
    private fun arrive(ids: List<Int>) {
        while (inFlight.any { it.id in ids }) deliver()
    }

    private fun setClock(step: Long) {
        note("clock $step") {
            withoutRing { wall += step }
            inFlight.replaceAll { it.copy(isOutdated = true) }
            // A snooze takes as long as chosen. After a reboot nobody knows more than its end on the wall clock.
            val moved = promises.values.filter { it.snoozedUntil != null && store.rows[it.id]?.snoozeBoot == boot }
            moved.forEach {
                val isNext = it.ring == it.snoozedUntil
                it.snoozedUntil = it.snoozedUntil!! + step
                if (isNext) it.ring = it.snoozedUntil
            }
            val ids = moved.map { it.id }.toSet()
            val move = { entry: Entry ->
                if (entry.isSnooze && entry.id in ids) entry.copy(promised = entry.promised + step) else entry
            }
            inFlight.replaceAll(move)
            held.replaceAll { _, entry -> move(entry) }
        }
        fire()
        if (chance(2)) while (inFlight.isNotEmpty()) deliver()
        clockChanged(isZone = false) { controller.rescheduleEnabledAlarms(clockChanged = true) }
        while (inFlight.isNotEmpty()) deliver()
    }

    private fun travel(to: ZoneId) {
        zone = to
        clockChanged(isZone = true) { controller.rescheduleEnabledAlarms() }
    }

    private fun today() = Instant.ofEpochMilli(wall).atZone(zone).toLocalDate()

    private fun clockChanged(isZone: Boolean, reschedule: () -> Unit) = note("clock changed to $zone") {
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
        store.killProcess()
        executor.tasks.clear()
        controller = newController()
    }

    /** AlarmManager forgets everything, and time passes until the app may repair that. */
    private fun forget(offFor: Long) {
        killProcess()
        held.clear()
        intents.clear()
        inFlight.clear()
        ringing.clear()
        mutableRinging.value = RingingState()
        withoutRing { elapse(offFor) }
        // One that counted as missed before it arrived after all does not ring again.
        promises.values.filter { it.hasRung && it.ring == null && store.rows[it.id]?.alarm?.isEnabled == false }
            .forEach { it.isOn = false }
        promises.values.forEach {
            it.recover(wall, zone, isForgotten = true)
            it.isKeptOn = !it.isRepeating && it.hasRung && it.ring != null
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
        if (chance(2)) {
            controller.rescheduleEnabledAlarmsAsync()
        } else {
            controller.importAlarms(listOf(newAlarm(isOn = false)))
        }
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
            val id = inFlight.firstOrNull()?.id ?: return
            if (!dieWithin(::deliver)) return
            when (random.nextInt(3)) {
                0 -> dismiss(id)
                1 -> snooze(id, 5)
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
                    listOf(isSameRing, isStillDue).count { it }
                }
                ?: promise(id, row.alarm).apply { restart(wall, zone) }
            // A ring that is due may be gone if the user was about to turn it off.
            val wasTurnedOff = after[id]?.isOn != true && row.scheduledFor == UNKNOWN_SCHEDULE
            if (wasTurnedOff) promises.getValue(id).let { it.ring = it.nextRing(wall, zone) }
        }
    }

    private fun matches(alarm: Alarm, promise: Promise) =
        (alarm.isEnabled == promise.isOn || promise.ring.let { it != null && it <= wall }) &&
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
        val next = promises.values.filter { it.ring != null }.sortedBy { it.ring }
        val missing = next.firstOrNull(isMissing)?.ring ?: return
        if (next.takeWhile { it.ring!! < missing }.isEmpty()) fail("nothing rings before the first one that is missing")
        doAnything()
    }

    // Running the app

    private inline fun note(what: String, ids: List<Int> = emptyList(), block: () -> Unit) {
        log += "$wall: $what $ids"
        refused.clear()
        block()
        executor.drain()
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
                intents += alarm.id
                if (held.size + otherAlarms >= 500 && !isRefusing) fail("AlarmManager is full")
                if (isRefusing) {
                    refusedNow += alarm.id
                } else {
                    val notBefore = if (ring - wall < 5_000) elapsed + 5_000 else 0
                    held[alarm.id] = Entry(alarm.id, ring, isSnooze = ring == alarm.snoozedUntil, notBefore)
                }
            }
            refused += refusedNow
            return refusedNow
        }

        override fun cancelAlarmClock(alarm: Alarm) {
            mayDie()
            held.remove(alarm.id)
            intents.remove(alarm.id)
        }

        override fun mayBeScheduled(alarm: Alarm) = alarm.id in intents

        override fun hasDeliveredAllDue() = isExact && held.isNotEmpty() && held.values.all { it.ring > wall }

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
        override fun postMissedNotification(alarm: Alarm) = Unit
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
            promise.rangAt = wall // it just goes on
            return
        }
        // An ordinary ring does not wait to find out that the one before it was dismissed at the same moment.
        val isSimultaneous = delivered.let {
            it != null && wall - it.ring <= 2_000 && (promise.rangAt ?: 0) - it.ring in 0..2_000
        }
        val isLost = promise.lostRing != null && promise.lostRing == delivered?.ring
        val isRepeated = isSimultaneous || isLost || delivered.let { it != null && it.mayRepeat(promise) }
        if (!isExpected && !isRepeated && delivered?.isOutdated != true) fail("rang without a reason: $promise", id)
        promise.rang(maxOf(if (isExpected) ring!! else wall, delivered?.ring ?: 0))
        promise.ring = promise.nextRing(wall, zone)
        ringing[id] = elapsed
    }

    private fun Promise.rang(ring: Long) {
        rangAt = if (ring - wall in 0..MINUTE) ring else wall
        hasRung = true
        if (snoozedUntil.let { it != null && it <= wall + 5_000 }) snoozedUntil = null
    }

    private fun nextRings() = promises.values.filter { it.ring != null }.sortedWith(compareBy({ it.ring }, { it.id }))

    private fun mayRepeat(entry: Entry) = promises[entry.id]?.let { entry.mayRepeat(it) } == true

    /** One that is on its way or may ring again keeps its place until it arrives. */
    private fun countPlaces() = MAX_SCHEDULED_ALARMS - inFlight.size - held.values.count(::mayRepeat)

    /** Whether AlarmManager holds exactly the alarms that ring next, at their time. */
    private fun check(except: Set<Int> = emptySet()) {
        settle()
        val next = nextRings()
        val coming = (held.values + inFlight).groupBy { it.id }
        val wanted = next.take(MAX_SCHEDULED_ALARMS + inFlight.size).map { it.id }.toSet()
        held.values.firstOrNull { it.id !in wanted && it.id !in except && !mayRepeat(it) }?.let { entry ->
            fail("should not ring: $entry, ${promises[entry.id]}, row ${store.rows[entry.id]}", entry.id)
        }
        for (promise in next.take(countPlaces())) {
            val id = promise.id
            if (coming[id].orEmpty().none { it.fulfils(promise) } && id !in except) {
                fail("will not ring: $promise, AlarmManager has ${coming[id]}, row ${store.rows[id]}", id)
            }
        }
        // One whose time has come may be off, as its day is over or as it is on its way for too long, but it rings.
        val due = promises.values.filter { it.id in ringing || it.ring != null && it.ring!! <= wall }.toSet()
        promises.values.firstOrNull { it.isOn && it !in due && !store.rows.getValue(it.id).alarm.isEnabled }?.let {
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
