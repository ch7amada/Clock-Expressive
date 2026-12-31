package org.fossify.clock.helpers

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import org.fossify.clock.extensions.cancelAlarmClockOnly
import org.fossify.clock.extensions.cancelUpcomingAlarm
import org.fossify.clock.extensions.createRemainingTimeToast
import org.fossify.clock.extensions.dbHelper
import org.fossify.clock.extensions.getHeldAlarms
import org.fossify.clock.extensions.getOpenAlarmTabIntent
import org.fossify.clock.extensions.setupAlarmClockOnly
import org.fossify.clock.extensions.setupUpcomingAlarm
import org.fossify.clock.extensions.updateWidgets
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.AlarmEvent
import org.fossify.clock.services.AlarmService
import org.fossify.clock.services.mutableRinging
import org.fossify.commons.extensions.showErrorToast
import org.greenrobot.eventbus.EventBus
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

internal data class ScheduledAlarm(
    val alarm: Alarm,
    val triggerTimeMillis: Long,
)

internal data class ReschedulePlan(
    /** Rows to write, without rings and snoozes that are over. A one-time alarm with nothing left is off. */
    val changed: List<Alarm>,
    /** Rings that nobody heard because the phone was off or changed its time zone, newest first. */
    val missed: List<ScheduledAlarm>,
    /** Next one first, in case there are more than Android allows. */
    val toSchedule: List<ScheduledAlarm>,
    val earliestUpcoming: ScheduledAlarm?,
    val hasEnabledAlarms: Boolean,
)

data class RescheduleSummary(
    val hasEnabledAlarms: Boolean,
    val earliestTriggerTimeMillis: Long?,
)

/** Reports failure, for example when the storage is full, with an empty or negative result. It never throws. */
internal interface AlarmStore {
    fun getAlarms(): List<Alarm>
    fun getAlarmForReschedule(id: Int): DBHelper.RescheduleCandidate?
    /** Null only if it was deleted, a substitute if it cannot be read. */
    fun getAlarmToRing(id: Int): Alarm?
    fun getEnabledAlarms(): List<Alarm>
    fun getAlarmsForReschedule(): List<DBHelper.RescheduleCandidate>

    /** See [DBHelper.RescheduleCandidate.scheduledFor]. All other changes set it to [UNKNOWN_SCHEDULE]. */
    fun setScheduled(rings: Map<Int, Long>)
    fun setRang(id: Int, at: Long, endsSnooze: Boolean): Boolean

    fun saveAlarm(alarm: Alarm): Int
    /** Saves all or none and returns their ids. */
    fun saveAlarms(alarms: List<Alarm>): List<Int>
    /** Inserts all or none with the ids they had, or new ones if those are taken, and returns their ids. */
    fun restoreAlarms(alarms: List<Alarm>): List<Int>
    fun updateAlarms(alarms: List<Alarm>): Boolean
    /** Ends the snooze if [until] is 0. */
    fun setSnooze(id: Int, until: Long): Boolean
    fun setSkippedDay(id: Int, epochDay: Long): Boolean
    fun deleteAlarms(alarms: List<Alarm>): Boolean
    fun replaceSoundUri(deletedUri: String, defaultTitle: String, defaultUri: String)
}

internal interface AlarmSchedulerGateway {
    /** @return the ids of those that AlarmManager refused, for which it keeps what it had */
    fun scheduleAlarmClocks(alarms: List<ScheduledAlarm>): Set<Int>
    fun cancelAlarmClock(alarm: Alarm)

    /** @return the ids of those [rings] that AlarmManager has neither delivered nor dropped */
    fun getHeld(rings: List<ScheduledAlarm>): Set<Int>
    fun scheduleUpcomingAlarm(alarm: Alarm, triggerTimeMillis: Long)
    fun cancelUpcomingAlarm()
    fun notifyObservers(updateWidgets: Boolean, refreshUi: Boolean)
    fun showRemainingTimeToast(toastRequest: Int, remainingMillis: Long)
    fun sendServiceAction(action: String, alarmId: Int)
    fun isRinging(alarmId: Int): Boolean
    fun postMissedNotification(alarm: Alarm)
    fun postToMain(action: () -> Unit)
}

internal class AlarmClockEnv(
    val nowMillis: () -> Long = System::currentTimeMillis,
    val zone: () -> ZoneId = ZoneId::systemDefault,
)

/** AlarmManager is not more precise than this for an app. */
private const val MAX_EARLY_RING = 5_000L

/** What is overdue when it is scheduled comes later than this, as AlarmManager makes apps wait for 5 seconds. */
private const val MAX_USUAL_DELAY = 2_000L
private const val MAX_MISSED_NOTIFICATIONS = 5

/**
 * AlarmManager refuses more than 500 alarms of an app. The rest is for the upcoming notification and timers. Alarms
 * that ring later than these are scheduled as soon as one of these has rung or was changed.
 */
internal const val MAX_SCHEDULED_ALARMS = 490

/** How many alarms are scheduled at a time, so that one that rings meanwhile does not have to wait for all of them. */
internal const val SCHEDULE_STEP = 50

private val nextFirst = compareBy<ScheduledAlarm>({ it.triggerTimeMillis }, { it.alarm.id })

internal fun selectEarliestScheduledAlarm(scheduled: List<ScheduledAlarm>): ScheduledAlarm? =
    scheduled.minWithOrNull(nextFirst)

/** The alarm that rings next. Everything that shows a next alarm has to use this. */
internal fun selectUpcomingAlarm(alarms: List<Alarm>, nowMillis: Long, zone: ZoneId): ScheduledAlarm? =
    selectEarliestScheduledAlarm(
        alarms.filter { it.isEnabled }.mapNotNull { alarm ->
            getNextRing(alarm, nowMillis, zone)?.let { ScheduledAlarm(alarm, it) }
        },
    )

/**
 * Decides what to do with every alarm that is on or snoozed.
 *
 * @param clockChanged the clock was set, but not the time zone. AlarmManager then rings alarms that were jumped over
 * by itself, so they are not missed.
 * @param isHandled whether an alarm is ringing or has just been dismissed
 * @param isDue whether AlarmManager still has to deliver a ring whose time has come. It keeps its moment.
 */
internal fun planAlarmReschedule(
    candidates: List<DBHelper.RescheduleCandidate>,
    nowMillis: Long,
    zone: ZoneId,
    clockChanged: Boolean = false,
    isHandled: (alarm: Alarm) -> Boolean = { false },
    isDue: (candidate: DBHelper.RescheduleCandidate) -> Boolean = { false },
): ReschedulePlan {
    val changed = ArrayList<Alarm>()
    val missed = ArrayList<ScheduledAlarm>()
    val toSchedule = ArrayList<ScheduledAlarm>(candidates.size)

    for (candidate in candidates) {
        val alarm = candidate.alarm
        if (isDue(candidate)) {
            toSchedule.add(ScheduledAlarm(alarm, abs(candidate.scheduledFor)))
            candidate.getRowOfDueAlarm(nowMillis, zone)?.let(changed::add)
            continue
        }
        val overdueSince = candidate.takeIf { it.wasEnabledInDb && !isHandled(alarm) }
            ?.let { getOverdueSince(alarm, it.savedOn, nowMillis, zone) }
        val isStillDue = overdueSince != null && nowMillis - overdueSince <= MAX_RING_DELAY
        val isMissed = overdueSince != null && !isStillDue && !clockChanged
        val ring = when {
            isStillDue -> overdueSince
            alarm.isEnabled -> getNextRing(alarm, nowMillis, zone)
            else -> null
        }

        if (isMissed) missed.add(ScheduledAlarm(alarm, overdueSince))
        if (ring != null) toSchedule.add(ScheduledAlarm(alarm, ring))
        when {
            isMissed || !candidate.wasEnabledInDb -> changed.add(alarm.copy(isEnabled = ring != null, snoozedUntil = 0))
            // It was cut off before it was dismissed, so it has to ring again.
            isStillDue && overdueSince <= alarm.rangAt -> changed.add(alarm.copy(rangAt = 0))
            candidate.isOutdated && alarm.isEnabled -> changed.add(alarm)
        }
    }

    return ReschedulePlan(
        changed = changed,
        missed = missed.sortedByDescending { it.triggerTimeMillis },
        toSchedule = toSchedule.sortedWith(nextFirst),
        earliestUpcoming = selectEarliestScheduledAlarm(toSchedule.filter { it.triggerTimeMillis > nowMillis }),
        hasEnabledAlarms = candidates.any { it.alarm.isEnabled },
    )
}

/** What to write for an alarm that is about to ring, null if its row still means the same. */
private fun DBHelper.RescheduleCandidate.getRowOfDueAlarm(nowMillis: Long, zone: ZoneId): Alarm? = when {
    !isOutdated || !wasEnabledInDb -> null
    alarm.isEnabled -> alarm
    alarm.snoozedUntil != 0L -> alarm.apply { keepOnlySnooze(nowMillis, zone) }
    else -> null
}

/** Whether both are the same apart from being on or off. */
private fun matchesImportedAlarm(alarm: Alarm, existingAlarm: Alarm): Boolean {
    // One-time days are relative to the day they were saved on, so they differ between backups.
    val daysMatch = alarm.days == existingAlarm.days || (!alarm.isRecurring() && !existingAlarm.isRecurring())
    val soundMatches = alarm.soundTitle == existingAlarm.soundTitle && alarm.soundUri == existingAlarm.soundUri
    val metaMatches = alarm.vibrate == existingAlarm.vibrate &&
        alarm.label == existingAlarm.label &&
        alarm.oneShot == existingAlarm.oneShot
    return alarm.timeInMinutes == existingAlarm.timeInMinutes && daysMatch && soundMatches && metaMatches
}

/** The [alarms] of a backup that have to be saved: new ones without an id, and [existing] ones that get turned on. */
internal fun mergeImportedAlarms(
    alarms: List<Alarm>,
    existing: List<Alarm>,
    nowMillis: Long,
    zone: ZoneId,
): List<Alarm> {
    val known = existing.toMutableList()
    val toSave = ArrayList<Alarm>()
    for (alarm in alarms) {
        val same = known.filter { matchesImportedAlarm(alarm, it) }
        val target = when {
            same.isEmpty() -> alarm.copy(id = 0).also(known::add)
            alarm.isEnabled && same.none { it.isEnabled } -> same.first()
            else -> continue
        }
        target.isEnabled = alarm.isEnabled
        // The day of a one-time alarm is not part of the backup, and its time may have passed.
        updateNonRecurringAlarmDay(target, nowMillis, zone)
        if (same.isEmpty() || target.id > 0) toSave.add(target) // else it is a new one that is in there already
    }
    return toSave
}

/**
 * Single app-scoped owner of all alarm mutations and scheduling. Everything runs in strict call order on a dedicated
 * serial executor, independent of any fragment or activity lifecycle.
 *
 * Whatever happens to an alarm only changes its row. Then [sync] brings AlarmManager in line with the rows, and nothing
 * else does that. Each row also says what AlarmManager has confirmed to hold for it. So [sync] touches only what
 * differs, leaves alone what is about to ring, and goes on where a process that died has stopped.
 */
class AlarmController internal constructor(
    private val store: AlarmStore,
    private val scheduler: AlarmSchedulerGateway,
    private val executor: ExecutorService,
    private val isMainThread: () -> Boolean,
    private val env: AlarmClockEnv = AlarmClockEnv(),
) {
    private data class ScheduledUpcoming(val alarmId: Int, val triggerTimeMillis: Long)

    private val latestToastRequest = AtomicInteger()

    /** Only saves repeating the notification. */
    private var lastScheduledUpcoming: ScheduledUpcoming? = null

    /** Whether this process has made sure that AlarmManager did not lose anything before. */
    private var isVerified = false

    /** Alarms that rang in this process. If another one took a ring, that may have been cut off with it. */
    private val heardAlarms = HashSet<Int>()

    constructor(
        context: Application,
        db: DBHelper,
        bus: EventBus,
    ) : this(
        store = DbAlarmStore(db),
        scheduler = AndroidAlarmSchedulerGateway(context, bus),
        executor = newSerialExecutor("AlarmController"),
        isMainThread = { Looper.myLooper() == Looper.getMainLooper() },
        env = AlarmClockEnv(),
    )

    private fun runOrdered(block: () -> Unit) {
        if (isMainThread()) {
            executor.execute(block)
        } else {
            executor.submit(block).get()
        }
    }

    private fun <T> runOrderedSync(block: () -> T): T =
        executor.submit(Callable(block)).get()

    /** Waits for the changes that were asked for before. */
    fun awaitChanges() = runOrderedSync {}

    /** Has to come before the database is replaced, as the new rows do not know what AlarmManager holds. */
    fun cancelAllAlarms() = runOrderedSync {
        cancel(store.getAlarmsForReschedule())
        applyUpcomingAlarm(earliest = null, forceSchedule = false)
        isVerified = false
    }

    /**
     * Returns the earliest upcoming enabled alarm, honoring skips and snoozes.
     */
    internal fun getNextScheduledAlarm(): ScheduledAlarm? =
        selectUpcomingAlarm(store.getEnabledAlarms(), env.nowMillis(), env.zone())

    /**
     * Reschedules all enabled alarms in a single batch, blocking until complete (for receivers).
     *
     * @param clockChanged the clock was set, see [planAlarmReschedule]
     */
    fun rescheduleEnabledAlarms(clockChanged: Boolean = false): RescheduleSummary = runOrderedSync {
        performReschedule(notifyUiIfUnchanged = true, forceUpcoming = true, clockChanged = clockChanged)
    }

    /**
     * App-scoped asynchronous reschedule (for activity launch), independent of activity lifecycle.
     */
    fun rescheduleEnabledAlarmsAsync(
        notifyUiIfUnchanged: Boolean = true,
        onComplete: ((RescheduleSummary) -> Unit)? = null,
    ) {
        executor.execute {
            val summary = performReschedule(notifyUiIfUnchanged, forceUpcoming = false, clockChanged = false)
            if (onComplete != null) {
                scheduler.postToMain { onComplete(summary) }
            }
        }
    }

    /** Trusts nobody: turns off what is over and gives every alarm to AlarmManager again. */
    private fun performReschedule(
        notifyUiIfUnchanged: Boolean,
        forceUpcoming: Boolean,
        clockChanged: Boolean,
    ): RescheduleSummary {
        val now = env.nowMillis()
        val candidates = store.getAlarmsForReschedule()
        val late = getLate(candidates, now)
        val plan = plan(candidates, now, late, clockChanged)
        if (plan.changed.isNotEmpty()) store.updateAlarms(plan.changed)

        val current = if (plan.changed.isEmpty()) candidates else store.getAlarmsForReschedule()
        applyRings(current, plan.toSchedule, now, late, force = true)
        isVerified = candidates.isNotEmpty()
        applyUpcomingAlarm(earliest = plan.earliestUpcoming, forceSchedule = forceUpcoming)

        reportMissed(plan)
        scheduler.notifyObservers(
            updateWidgets = true,
            refreshUi = notifyUiIfUnchanged || plan.changed.isNotEmpty(),
        )

        return RescheduleSummary(
            hasEnabledAlarms = plan.hasEnabledAlarms,
            earliestTriggerTimeMillis = plan.earliestUpcoming?.triggerTimeMillis,
        )
    }

    private fun plan(
        candidates: List<DBHelper.RescheduleCandidate>,
        now: Long,
        late: Map<Int, Long>,
        clockChanged: Boolean = false,
    ) = planAlarmReschedule(
        candidates = candidates,
        nowMillis = now,
        zone = env.zone(),
        clockChanged = clockChanged,
        isHandled = {
            scheduler.isRinging(it.id) || (it.id in heardAlarms && abs(now - it.rangAt) <= MAX_RING_DELAY)
        },
        isDue = { isDue(it, now, late) },
    )

    private fun ReschedulePlan.getOverdue(now: Long): Map<Int, Long> =
        toSchedule.filter { it.triggerTimeMillis <= now }.associate { it.alarm.id to it.triggerTimeMillis }

    private fun reportMissed(plan: ReschedulePlan) {
        plan.missed.take(MAX_MISSED_NOTIFICATIONS).asReversed().forEach { scheduler.postMissedNotification(it.alarm) }
    }

    /**
     * Brings AlarmManager in line with the rows. If there is a lot to do, the rest follows as further tasks.
     *
     * @param now when the operation began. An alarm whose time comes while it runs has to be scheduled as well.
     * @param overdue rings that have to come at once, by alarm
     * @param isRush whether rings that AlarmManager has just sent may not have arrived yet, although they are late
     * @return when the alarms ring, by alarm
     */
    private fun sync(now: Long, overdue: Map<Int, Long> = emptyMap(), isRush: Boolean = false): Map<Int, Long> {
        val zone = env.zone()
        val verified = readVerified(now)
        val late = getLate(verified, now, isRush)
        // The process ended before it could note these rings, or AlarmManager has dropped them. It is too late for them
        // now, so they count as missed, and the alarms go on with their next ring.
        val lost = plan(verified.filter { it.isOpen(now) && !isDue(it, now, late) }, now, late)
        if (lost.changed.isNotEmpty()) store.updateAlarms(lost.changed)
        val candidates = if (lost.changed.isEmpty()) verified else store.getAlarmsForReschedule()
        val atOnce = overdue + lost.getOverdue(now)
        val next = ArrayList<ScheduledAlarm>(candidates.size)
        val rings = ArrayList<ScheduledAlarm>(candidates.size)
        for (candidate in candidates) {
            val alarm = candidate.alarm
            val ring = if (alarm.isEnabled) getNextRing(alarm, now, zone) else null
            ring?.let { next.add(ScheduledAlarm(alarm, it)) }
            val due = atOnce[alarm.id] ?: abs(candidate.scheduledFor).takeIf { isDue(candidate, now, late) }
            (due ?: ring)?.let { rings.add(ScheduledAlarm(alarm, it)) }
        }
        rings.sortWith(nextFirst)

        val hasMore = applyRings(candidates, rings, now, late)
        applyUpcomingAlarm(earliest = selectEarliestScheduledAlarm(next), forceSchedule = false)
        reportMissed(lost)
        if (hasMore) executor.execute { sync(env.nowMillis()) }
        return rings.associate { it.alarm.id to it.triggerTimeMillis }
    }

    /** After a reboot, or if the user stopped the app, the rows say more than AlarmManager still knows. */
    private fun readVerified(now: Long): List<DBHelper.RescheduleCandidate> {
        val candidates = store.getAlarmsForReschedule()
        if (isVerified || candidates.isEmpty()) return candidates // empty also if they could not be read
        isVerified = true
        val ahead = candidates.filter { it.scheduledFor > now }
        val held = scheduler.getHeld(ahead.map { ScheduledAlarm(it.alarm, it.scheduledFor) })
        val lost = ahead.map { it.alarm.id }.filter { it !in held }
        if (lost.isEmpty()) return candidates
        noteUnknown(lost)
        return store.getAlarmsForReschedule()
    }

    /**
     * Alarms whose time has come, but which AlarmManager still has to deliver, and when it does that.
     *
     * @param isRush see [sync]
     */
    private fun getLate(
        candidates: List<DBHelper.RescheduleCandidate>,
        now: Long,
        isRush: Boolean = false,
    ): Map<Int, Long> {
        val overdue = candidates.filter { it.scheduledFor in 1..now }.map { ScheduledAlarm(it.alarm, it.scheduledAt) }
        val held = if (isRush) null else scheduler.getHeld(overdue)
        return overdue.filter { held == null || it.alarm.id in held }.associate { it.alarm.id to it.triggerTimeMillis }
    }

    /** Whether the time of a ring has come, but nobody has noted yet that it rang. */
    private fun DBHelper.RescheduleCandidate.isOpen(now: Long) =
        scheduledFor != UNKNOWN_SCHEDULE && abs(scheduledFor) in 1..now

    /**
     * Whether a ring that [isOpen] is still to come. However late it is, nothing may move one that AlarmManager holds
     * but its delivery or a change of the alarm itself. Any other one has to ring at once, unless it is too late.
     */
    private fun isDue(
        candidate: DBHelper.RescheduleCandidate,
        now: Long,
        late: Map<Int, Long> = getLate(listOf(candidate), now),
    ): Boolean = candidate.isOpen(now) &&
        (candidate.alarm.id in late || now - abs(candidate.scheduledFor) <= MAX_RING_DELAY)

    /**
     * Gives AlarmManager the first of the [rings], as many as it accepts, and takes everything else away. That comes
     * first, so that there are never too many.
     *
     * @param rings of all alarms, next one first
     * @param late see [getLate]. These stay as they are, even if their rows were written again, unless the clock was
     * set back and AlarmManager waits for the old end of a snooze again.
     * @param force whether to do it all, also what AlarmManager should know already
     * @return whether there is more to do
     */
    private fun applyRings(
        candidates: List<DBHelper.RescheduleCandidate>,
        rings: List<ScheduledAlarm>,
        now: Long,
        late: Map<Int, Long>,
        force: Boolean = false,
    ): Boolean {
        val held = candidates.associate { it.alarm.id to it.scheduledFor }
        val wanted = rings.take(MAX_SCHEDULED_ALARMS)
        val wantedIds = wanted.mapTo(HashSet()) { it.alarm.id }
        cancel(candidates.filter { it.alarm.id !in wantedIds && (force || it.scheduledFor != NOT_SCHEDULED) })

        val (untouched, others) = wanted.partition { (late[it.alarm.id] ?: Long.MAX_VALUE) <= now }
        note(
            untouched.filter { held[it.alarm.id] != it.triggerTimeMillis }
                .associate { it.alarm.id to it.triggerTimeMillis },
        )
        val missing = others.filter { (alarm, ring) -> force || ring <= now || held[alarm.id] != ring }
        // What is overdue must not wait, as it would be forgotten.
        val overdue = missing.count { it.triggerTimeMillis <= now }
        val step = if (force) missing else missing.take(maxOf(SCHEDULE_STEP, overdue))
        schedule(step, held)
        return step.size < missing.size
    }

    private fun cancel(candidates: List<DBHelper.RescheduleCandidate>) {
        noteUnknown(candidates.filter { it.scheduledFor > 0 }.map { it.alarm.id })
        candidates.forEach { scheduler.cancelAlarmClock(it.alarm) }
        note(candidates.filter { it.scheduledFor != NOT_SCHEDULED }.associate { it.alarm.id to NOT_SCHEDULED })
    }

    /** @param held what AlarmManager has now, by alarm */
    private fun schedule(alarms: List<ScheduledAlarm>, held: Map<Int, Long>) {
        val changes = alarms.filter { held[it.alarm.id] != it.triggerTimeMillis }
        // Whatever AlarmManager may hold has to be known before, also if the process ends in between.
        note(
            changes.filter { (held[it.alarm.id] ?: NOT_SCHEDULED) >= NOT_SCHEDULED }
                .associate { it.alarm.id to -it.triggerTimeMillis },
        )
        var refused = scheduler.scheduleAlarmClocks(alarms)
        if (refused.isNotEmpty()) {
            refused = scheduler.scheduleAlarmClocks(alarms.filter { it.alarm.id in refused })
        }
        // Whatever is refused counts as not scheduled, so the next sync tries it again.
        note(
            changes.associate { it.alarm.id to it.triggerTimeMillis } +
                alarms.filter { it.alarm.id in refused }.associate { it.alarm.id to -it.triggerTimeMillis },
        )
    }

    private fun noteUnknown(alarmIds: List<Int>) = note(alarmIds.associateWith { UNKNOWN_SCHEDULE })

    private fun note(rings: Map<Int, Long>) {
        if (rings.isNotEmpty()) store.setScheduled(rings)
    }

    private fun applyUpcomingAlarm(earliest: ScheduledAlarm?, forceSchedule: Boolean) {
        if (earliest == null) {
            scheduler.cancelUpcomingAlarm()
            lastScheduledUpcoming = null
            return
        }
        val target = ScheduledUpcoming(earliest.alarm.id, earliest.triggerTimeMillis)
        if (!forceSchedule && lastScheduledUpcoming == target) {
            return
        }
        scheduler.scheduleUpcomingAlarm(earliest.alarm, earliest.triggerTimeMillis)
        lastScheduledUpcoming = target
    }

    /**
     * Inserts or updates an alarm in storage and schedules it.
     */
    fun saveAlarm(
        alarm: Alarm,
        showToasts: Boolean = alarm.isEnabled,
        onResult: ((Int) -> Unit)? = null,
    ) {
        val toastRequest = if (showToasts) latestToastRequest.incrementAndGet() else null
        val alarmCopy = alarm.copy()
        executor.execute {
            val now = env.nowMillis()
            restartSchedule(alarmCopy, now)
            val savedId = store.saveAlarm(alarmCopy)
            if (savedId != -1) {
                maybeShowToast(toastRequest, sync(now)[savedId])
                scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
            }
            if (onResult != null) {
                scheduler.postToMain { onResult(savedId) }
            }
        }
    }

    /** The new schedule counts, unless the alarm is snoozed and just its label or sound was changed. */
    private fun restartSchedule(alarm: Alarm, now: Long) {
        updateNonRecurringAlarmDay(alarm, now, env.zone())
        val stored = if (alarm.id > 0) store.getAlarmForReschedule(alarm.id)?.alarm else null
        if (stored?.keepsSnooze(edited = alarm, now) == true) {
            alarm.snoozedUntil = stored.snoozedUntil
            alarm.rangAt = stored.rangAt
            if (!alarm.isRecurring()) {
                // It has already rung on its day, so it must not get another one.
                alarm.days = stored.days
                alarm.skippedDay = stored.skippedDay
            }
        }
    }

    /**
     * Toggles an alarm's enabled state (or deletes a disabled one-shot alarm) and schedules or cancels it.
     */
    fun setAlarmEnabled(
        alarmId: Int,
        enabled: Boolean,
        showToasts: Boolean = enabled,
        onResult: ((Boolean) -> Unit)? = null,
    ) {
        val toastRequest = if (showToasts) latestToastRequest.incrementAndGet() else null
        executor.execute {
            val now = env.nowMillis()
            val alarm = store.getAlarmForReschedule(alarmId)?.alarm?.copy(isEnabled = enabled)
            val isUpdated = when {
                alarm == null -> false
                !enabled && alarm.oneShot -> delete(listOf(alarm))
                else -> {
                    updateNonRecurringAlarmDay(alarm, now, env.zone())
                    store.saveAlarm(alarm) != -1
                }
            }
            val rings = if (alarm != null) sync(now) else emptyMap()

            if (isUpdated && !enabled) {
                stopRinging(listOf(alarmId))
            }
            if (isUpdated) {
                maybeShowToast(toastRequest, rings[alarmId])
                scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
            }
            if (onResult != null) {
                scheduler.postToMain { onResult(isUpdated) }
            }
        }
    }

    /**
     * Imports the alarms of a backup, all or none, and schedules them. Alarms that differ only in being on or off are
     * the same one, both within the backup and compared to the existing ones. It is on if the backup has it on, as it
     * is worse to miss an alarm than to turn one off again.
     *
     * @return how many alarms were added or turned on
     */
    fun importAlarms(alarms: List<Alarm>): Int {
        if (alarms.isEmpty()) return 0
        return runOrderedSync {
            val now = env.nowMillis()
            val imported = mergeImportedAlarms(alarms, store.getAlarms(), now, env.zone())
            val savedCount = if (imported.isEmpty()) 0 else store.saveAlarms(imported).count { it != -1 }
            if (savedCount > 0) {
                sync(now)
                scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
            }
            savedCount
        }
    }

    /**
     * Resets alarms referencing a deleted sound URI to the default sound, serialized with other
     * alarm mutations.
     */
    fun resetDeletedSoundUri(deletedUri: String, defaultTitle: String, defaultUri: String) {
        runOrdered {
            store.replaceSoundUri(deletedUri, defaultTitle, defaultUri)
        }
    }

    /**
     * Cancels and deletes the given alarms from storage, then refreshes upcoming alarm & widgets.
     */
    fun deleteAlarms(alarms: List<Alarm>, notifyUi: Boolean = true) {
        if (alarms.isEmpty()) return
        val toDelete = alarms.map { it.copy() }
        runOrdered {
            delete(toDelete)
            sync(env.nowMillis())
            stopRinging(toDelete.map { it.id })
            scheduler.notifyObservers(updateWidgets = true, refreshUi = notifyUi)
        }
    }

    /** AlarmManager comes first, as without a row nobody would know what it holds. If this fails, [sync] repairs it. */
    private fun delete(alarms: List<Alarm>): Boolean {
        noteUnknown(alarms.map { it.id })
        alarms.forEach(scheduler::cancelAlarmClock)
        return store.deleteAlarms(alarms)
    }

    /**
     * Undoes [deleteAlarms]. The alarms keep their ids, and with them their place in the list. Other than with
     * [saveAlarm], snoozes and skips go on, and an alarm whose time came since [deletedAt] rings at once.
     */
    fun restoreAlarms(alarms: List<Alarm>, deletedAt: Long, onResult: (ids: List<Int>) -> Unit) {
        executor.execute {
            val now = env.nowMillis()
            val zone = env.zone()
            val (deletedOn, today) = listOf(deletedAt, now).map {
                Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toEpochDay()
            }
            val copies = alarms.map { alarm ->
                val copy = alarm.copy()
                refreshNonRecurringAlarm(copy, today - deletedOn, now, zone)
                if (alarm.isEnabled && alarm.isRecurring()) {
                    // Only the end of a snooze can be overdue, see getOverdueSince.
                    getNextRing(alarm, deletedAt, zone)?.takeIf { it <= now }?.let { copy.snoozedUntil = it }
                }
                copy
            }
            val ids = store.restoreAlarms(copies)
            val restored = ids.toSet()
            // Whatever is due came while it was deleted, even if it rang shortly before, so nothing is handled.
            val plan = planAlarmReschedule(
                candidates = store.getAlarmsForReschedule().filter { it.alarm.id in restored },
                nowMillis = now,
                zone = zone,
            )
            if (plan.changed.isNotEmpty()) store.updateAlarms(plan.changed)
            sync(now, overdue = plan.getOverdue(now))
            reportMissed(plan)
            scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
            scheduler.postToMain { onResult(ids) }
        }
    }

    /**
     * Skips the next ring of an alarm, be it a snooze or a regular one, and schedules the one after it. Asking again
     * before the skipped ring is over changes nothing, so that never more than one ring gets lost.
     *
     * @param ringAt if not 0, only a ring at this moment is skipped
     */
    fun skipNextOccurrence(alarmId: Int, ringAt: Long = 0) {
        runOrdered {
            val now = env.nowMillis()
            val candidate = store.getAlarmForReschedule(alarmId)
            val alarm = candidate?.alarm?.takeIf { it.isEnabled }
            val isAsked = alarm != null && (ringAt == 0L || ringAt == getNextRing(alarm, now, env.zone()))
            val skipped = isAsked && skipNextRing(candidate, now)
            sync(now)
            if (skipped) {
                scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
            }
        }
    }

    private fun skipNextRing(candidate: DBHelper.RescheduleCandidate, now: Long): Boolean {
        val alarm = candidate.alarm
        val next = getNextRing(alarm, now, env.zone())
        val afterSnooze = getNextRing(alarm.copy(snoozedUntil = 0), now, env.zone())
        val isSnoozeNext = next != null && next == alarm.snoozedUntil
        return when {
            isSnoozeNext && afterSnooze != null -> store.setSnooze(alarm.id, 0)
            !alarm.isRecurring() -> disableOrDeleteOneTimeAlarm(alarm)
            // The one that is overdue is meant, not the one after it.
            isDue(candidate, now) -> store.setRang(alarm.id, now, endsSnooze = alarm.snoozedUntil in 1..now)
            else -> {
                val day = getNextRingDay(alarm.copy(skippedDay = 0), now, env.zone())?.toEpochDay()
                day != null && (day == alarm.skippedDay || store.setSkippedDay(alarm.id, day))
            }
        }
    }

    /**
     * Handles the triggering of an alarm: starts AlarmService immediately, then schedules what follows and refreshes
     * the upcoming notification.
     *
     * @param isSnooze whether it was scheduled for the end of a snooze. AlarmManager only knows the wall clock, so
     * after that was set forward it is too early for a snooze, which then does not ring yet.
     * @param ringAt when it should ring, 0 if that is not known. If it is late, it may have been scheduled again
     * meanwhile and come twice.
     */
    fun onAlarmTriggered(alarmId: Int, isSnooze: Boolean = false, ringAt: Long = 0) {
        val isLate = ringAt != 0L && env.nowMillis() - ringAt > MAX_USUAL_DELAY
        // An ordinary ring does not wait for the database.
        val stored = if (isSnooze || isLate) store.getAlarmForReschedule(alarmId)?.alarm else null
        val isTooEarly = isSnooze && stored?.isSnoozing() == true
        // A snooze that is still there did not ring, whatever the clock said when the alarm rang before.
        val hasRung = isLate && stored != null && ringAt <= stored.rangAt && !(isSnooze && stored.snoozedUntil != 0L)
        val rings = !isTooEarly && !hasRung
        if (rings) {
            scheduler.sendServiceAction(AlarmService.ACTION_START_ALARM, alarmId)
        }

        runOrdered {
            val now = env.nowMillis()
            if (lastScheduledUpcoming?.alarmId == alarmId) {
                lastScheduledUpcoming = null
            }
            if (rings) noteRang(alarmId, ringAt, now, isSnooze) else noteUnknown(listOf(alarmId))
            // If this one is that late, for example after the clock was set forward, others may be as well.
            sync(now, isRush = ringAt != 0L && now - ringAt > MAX_RING_DELAY)
            scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
        }
    }

    private fun Alarm.isSnoozing() = snoozedUntil > env.nowMillis() + MAX_EARLY_RING

    private fun noteRang(alarmId: Int, ringAt: Long, now: Long, isSnooze: Boolean = false) {
        heardAlarms += alarmId
        val alarm = store.getAlarmForReschedule(alarmId)?.alarm // null also if it cannot be read
        store.setRang(
            id = alarmId,
            // It is still ahead if the clock was corrected a little on the way here.
            at = if (ringAt - now in 0..MAX_RING_DELAY) ringAt else now,
            endsSnooze = if (alarm == null) isSnooze else alarm.snoozedUntil != 0L && !alarm.isSnoozing(),
        )
    }

    /** If the process ended before it could note the ring that is now over, that may be on its way again. */
    private fun noteForgottenRing(alarmId: Int, now: Long) {
        val candidate = store.getAlarmForReschedule(alarmId) ?: return
        if (isDue(candidate, now)) noteRang(alarmId, abs(candidate.scheduledFor), now)
    }

    /**
     * Silences the currently ringing alarm without stopping the service or dismissing the alarm.
     */
    fun silenceAlarm(alarmId: Int) {
        scheduler.sendServiceAction(AlarmService.ACTION_SILENCE_ALARM, alarmId)
    }

    /**
     * Resumes sound and vibration for a silenced alarm (for example after cancelling the snooze picker).
     */
    fun resumeAlarm(alarmId: Int) {
        scheduler.sendServiceAction(AlarmService.ACTION_RESUME_ALARM, alarmId)
    }

    /**
     * Dismisses an alarm that is currently ringing or has just finished ringing.
     */
    fun stopAlarm(alarmId: Int) {
        scheduler.sendServiceAction(AlarmService.ACTION_STOP_ALARM, alarmId)

        runOrdered {
            val now = env.nowMillis()
            noteForgottenRing(alarmId, now)
            val alarm = store.getAlarmForReschedule(alarmId)?.alarm
            // If it was edited while ringing, a new ring lies ahead that has nothing to do with this one.
            val hasNewRing = alarm != null && alarm.isEnabled && getNextRing(alarm, now, env.zone()) != null
            if (alarm != null && !alarm.isRecurring() && !hasNewRing) {
                disableOrDeleteOneTimeAlarm(alarm)
            }
            sync(now)

            scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
        }
    }

    private fun stopRinging(alarmIds: List<Int>) {
        mutableRinging.value.alarms.filter { it.id in alarmIds }.forEach {
            scheduler.sendServiceAction(AlarmService.ACTION_STOP_ALARM, it.id)
        }
    }

    /**
     * Snoozes an alarm that is currently ringing. The snooze is stored, as it has to outlive the process.
     */
    fun snoozeAlarm(alarmId: Int, snoozeMinutes: Int) {
        scheduler.sendServiceAction(AlarmService.ACTION_STOP_ALARM, alarmId)

        runOrdered {
            val now = env.nowMillis()
            noteForgottenRing(alarmId, now)
            val alarm = store.getAlarmToRing(alarmId)
            // A one-time alarm may be off because it rang past midnight, others only if somebody turned them off.
            if (alarm != null && (alarm.isEnabled || !alarm.isRecurring())) {
                alarm.snoozedUntil = now + snoozeMinutes * MILLIS_PER_MINUTE
                val isDayOver = !alarm.isEnabled
                if (isDayOver) alarm.keepOnlySnooze(now, env.zone())
                val isStored = isDayOver && store.updateAlarms(listOf(alarm)) ||
                    store.setSnooze(alarmId, alarm.snoozedUntil)
                if (!isStored) {
                    // The row may not even be readable.
                    val ring = getNextRing(alarm, now, env.zone()).takeIf { alarm.isEnabled } ?: alarm.snoozedUntil
                    scheduler.scheduleAlarmClocks(listOf(ScheduledAlarm(alarm, ring)))
                }
            }
            sync(now)

            scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
        }
    }

    private fun disableOrDeleteOneTimeAlarm(alarm: Alarm): Boolean {
        require(!alarm.isRecurring()) {
            "Alarm ${alarm.id} is repeating but was passed to disableOrDeleteOneTimeAlarm()"
        }

        return if (alarm.oneShot) {
            delete(listOf(alarm))
        } else {
            store.updateAlarms(listOf(alarm.copy(isEnabled = false, snoozedUntil = 0)))
        }
    }

    private fun maybeShowToast(toastRequest: Int?, triggerTimeMillis: Long?) {
        if (toastRequest == null || triggerTimeMillis == null) return
        val remaining = triggerTimeMillis - env.nowMillis()
        scheduler.postToMain {
            if (toastRequest != latestToastRequest.get()) return@postToMain
            scheduler.showRemainingTimeToast(toastRequest, remaining)
        }
    }

    companion object {
        private const val MILLIS_PER_MINUTE = 60_000L

        @Volatile
        private var instance: AlarmController? = null

        fun getInstance(context: Context): AlarmController {
            val appContext = context.applicationContext as Application
            return instance ?: synchronized(this) {
                instance ?: AlarmController(
                    context = appContext,
                    db = appContext.dbHelper,
                    bus = EventBus.getDefault(),
                ).also { instance = it }
            }
        }
    }
}

private class DbAlarmStore(private val db: DBHelper) : AlarmStore {
    override fun getAlarms(): List<Alarm> = attempt(onFailure = emptyList()) { db.getAlarms() }
    override fun getAlarmForReschedule(id: Int) = attempt(onFailure = null) { db.getAlarmForReschedule(id) }
    override fun getAlarmToRing(id: Int): Alarm? = db.getAlarmToRing(id)
    override fun getEnabledAlarms(): List<Alarm> = attempt(onFailure = emptyList()) { db.getEnabledAlarms() }
    override fun getAlarmsForReschedule() = attempt(onFailure = emptyList()) { db.getAlarmsForReschedule() }
    override fun setScheduled(rings: Map<Int, Long>) = attempt(onFailure = Unit, isSilent = true) {
        db.setScheduled(rings)
    }

    override fun setRang(id: Int, at: Long, endsSnooze: Boolean) = attempt(onFailure = false, isSilent = true) {
        db.setRang(id, at, endsSnooze)
    }

    override fun saveAlarm(alarm: Alarm): Int = attempt(onFailure = -1) {
        when {
            alarm.id <= 0 -> db.insertAlarm(alarm)
            db.updateAlarm(alarm) -> alarm.id
            else -> -1
        }
    }

    override fun saveAlarms(alarms: List<Alarm>) = attempt(onFailure = alarms.map { -1 }) { db.saveAlarms(alarms) }
    override fun restoreAlarms(alarms: List<Alarm>) =
        attempt(onFailure = alarms.map { -1 }) { db.restoreAlarms(alarms) }

    override fun updateAlarms(alarms: List<Alarm>) = attempt(onFailure = false) {
        db.updateAlarms(alarms)
        true
    }

    override fun setSnooze(id: Int, until: Long) = attempt(onFailure = false) { db.setSnooze(id, until) }
    override fun setSkippedDay(id: Int, epochDay: Long) = attempt(onFailure = false) { db.setSkippedDay(id, epochDay) }
    override fun deleteAlarms(alarms: List<Alarm>) = attempt(onFailure = false) {
        db.deleteAlarms(alarms)
        true
    }

    override fun replaceSoundUri(deletedUri: String, defaultTitle: String, defaultUri: String) =
        attempt(onFailure = Unit) { db.replaceSoundUri(deletedUri, defaultTitle, defaultUri) }

    /**
     * Alarms have to ring, stop and be scheduled also if the storage is full.
     *
     * @param isSilent for what the user did not ask for
     */
    @Suppress("TooGenericExceptionCaught") // a database that was closed as broken throws other exceptions
    private fun <T> attempt(onFailure: T, isSilent: Boolean = false, block: () -> T): T = try {
        block()
    } catch (e: RuntimeException) {
        if (!isSilent) db.context.showErrorToast(e)
        onFailure
    }
}

private class AndroidAlarmSchedulerGateway(
    private val context: Application,
    private val bus: EventBus,
) : AlarmSchedulerGateway {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var remainingTimeToast: Toast? = null

    override fun scheduleAlarmClocks(alarms: List<ScheduledAlarm>): Set<Int> {
        if (alarms.isEmpty()) return emptySet()
        val openAlarmTabIntent = context.getOpenAlarmTabIntent()
        val failures = LinkedHashMap<Int, Exception>()
        for ((alarm, triggerTimeMillis) in alarms) {
            context.setupAlarmClockOnly(alarm, triggerTimeMillis, openAlarmTabIntent)?.let { failures[alarm.id] = it }
        }
        failures.values.firstOrNull()?.let { context.showErrorToast(it) } // not one for each alarm
        return failures.keys
    }

    override fun getHeld(rings: List<ScheduledAlarm>) = context.getHeldAlarms(rings)

    override fun cancelAlarmClock(alarm: Alarm) {
        context.cancelAlarmClockOnly(alarm)
    }

    override fun scheduleUpcomingAlarm(alarm: Alarm, triggerTimeMillis: Long) {
        context.setupUpcomingAlarm(alarm, triggerTimeMillis)
    }

    override fun cancelUpcomingAlarm() {
        context.cancelUpcomingAlarm()
    }

    override fun notifyObservers(updateWidgets: Boolean, refreshUi: Boolean) {
        if (updateWidgets) {
            context.updateWidgets()
        }
        if (refreshUi) {
            bus.post(AlarmEvent.Refresh)
        }
    }

    override fun showRemainingTimeToast(toastRequest: Int, remainingMillis: Long) {
        remainingTimeToast?.cancel()
        val toast = context.createRemainingTimeToast(remainingMillis)
        remainingTimeToast = toast
        toast.show()
    }

    @Suppress("TooGenericExceptionCaught")
    override fun sendServiceAction(action: String, alarmId: Int) {
        try {
            val serviceIntent = Intent(context, AlarmService::class.java).apply {
                this.action = action
                putExtra(ALARM_ID, alarmId)
            }

            when (action) {
                AlarmService.ACTION_START_ALARM -> try {
                    context.startForegroundService(serviceIntent)
                } catch (_: IllegalStateException) {
                    // Android 12+ refuses this after an inexact alarm, but the app may still do something shortly.
                    context.startService(serviceIntent)
                }

                AlarmService.ACTION_STOP_ALARM,
                AlarmService.ACTION_SILENCE_ALARM,
                AlarmService.ACTION_RESUME_ALARM -> context.startService(serviceIntent)
                else -> throw IllegalArgumentException("Unknown action: $action")
            }
        } catch (e: Exception) {
            context.showErrorToast(e)
        }
    }

    override fun isRinging(alarmId: Int) = AlarmService.ringing.value.alarms.any { it.id == alarmId }

    override fun postMissedNotification(alarm: Alarm) {
        AlarmNotificationHelper(context).postMissedAlarmNotification(alarm)
    }

    override fun postToMain(action: () -> Unit) {
        mainHandler.post(action)
    }
}
