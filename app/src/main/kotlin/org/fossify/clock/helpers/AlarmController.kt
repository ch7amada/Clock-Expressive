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
import org.fossify.clock.extensions.getOpenAlarmTabIntent
import org.fossify.clock.extensions.setupAlarmClockOnly
import org.fossify.clock.extensions.setupUpcomingAlarm
import org.fossify.clock.extensions.updateWidgets
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.AlarmEvent
import org.fossify.clock.models.createUnreadableAlarm
import org.fossify.clock.services.AlarmService
import org.fossify.clock.services.mutableRinging
import org.fossify.commons.extensions.showErrorToast
import org.greenrobot.eventbus.EventBus
import java.time.Instant
import java.time.ZoneId
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.atomic.AtomicInteger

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
    fun getAlarmWithId(id: Int): Alarm?
    fun getEnabledAlarms(): List<Alarm>
    fun getAlarmsForReschedule(): List<DBHelper.RescheduleCandidate>
    fun saveAlarm(alarm: Alarm): Int
    fun updateAlarms(alarms: List<Alarm>): Boolean
    /** Ends the snooze if [until] is 0. */
    fun setSnooze(id: Int, until: Long): Boolean
    fun setSkippedDay(id: Int, epochDay: Long): Boolean
    fun deleteAlarms(alarms: List<Alarm>): Boolean
    fun replaceSoundUri(deletedUri: String, defaultTitle: String, defaultUri: String)
}

internal interface AlarmSchedulerGateway {
    fun scheduleAlarmClocks(alarms: List<ScheduledAlarm>)
    fun cancelAlarmClock(alarm: Alarm)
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

/** How long after its time an alarm still rings if nothing has made it ring yet. */
private const val MAX_RING_DELAY = 60_000L

/** AlarmManager is not more precise than this for an app. */
private const val MAX_EARLY_RING = 5_000L
private const val MAX_MISSED_NOTIFICATIONS = 5

internal fun selectEarliestScheduledAlarm(scheduled: List<ScheduledAlarm>): ScheduledAlarm? =
    scheduled.minWithOrNull(compareBy<ScheduledAlarm> { it.triggerTimeMillis }.thenBy { it.alarm.id })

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
 */
internal fun planAlarmReschedule(
    candidates: List<DBHelper.RescheduleCandidate>,
    nowMillis: Long,
    zone: ZoneId,
    clockChanged: Boolean = false,
    isHandled: (alarmId: Int) -> Boolean = { false },
): ReschedulePlan {
    val changed = ArrayList<Alarm>()
    val missed = ArrayList<ScheduledAlarm>()
    val toSchedule = ArrayList<ScheduledAlarm>(candidates.size)

    for (candidate in candidates) {
        val alarm = candidate.alarm
        val overdueSince = candidate.takeIf { it.wasEnabledInDb && !isHandled(alarm.id) }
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
            candidate.isOutdated && alarm.isEnabled -> changed.add(alarm)
        }
    }

    return ReschedulePlan(
        changed = changed,
        missed = missed.sortedByDescending { it.triggerTimeMillis },
        toSchedule = toSchedule.sortedBy { it.triggerTimeMillis },
        earliestUpcoming = selectEarliestScheduledAlarm(toSchedule.filter { it.triggerTimeMillis > nowMillis }),
        hasEnabledAlarms = candidates.any { it.alarm.isEnabled },
    )
}

internal fun isAlarmAlreadyInserted(alarm: Alarm, existingAlarms: List<Alarm>): Boolean =
    existingAlarms.any { matchesImportedAlarm(alarm, it) }

private fun matchesImportedAlarm(alarm: Alarm, existingAlarm: Alarm): Boolean {
    // One-time days are relative to the day they were saved on, so they differ between backups.
    val daysMatch = alarm.days == existingAlarm.days || (!alarm.isRecurring() && !existingAlarm.isRecurring())
    val soundMatches = alarm.soundTitle == existingAlarm.soundTitle && alarm.soundUri == existingAlarm.soundUri
    val metaMatches = alarm.vibrate == existingAlarm.vibrate &&
        alarm.label == existingAlarm.label &&
        alarm.oneShot == existingAlarm.oneShot
    return alarm.timeInMinutes == existingAlarm.timeInMinutes && daysMatch && soundMatches && metaMatches
}

/**
 * Single app-scoped owner of all alarm mutations and scheduling.
 * Every mutation (save, toggle, delete, import, reschedule, skip, stop, snooze) runs in strict
 * call order on a dedicated serial executor under a single lock, independent of any fragment or
 * activity lifecycle.
 */
class AlarmController internal constructor(
    private val store: AlarmStore,
    private val scheduler: AlarmSchedulerGateway,
    private val executor: ExecutorService,
    private val isMainThread: () -> Boolean,
    private val env: AlarmClockEnv = AlarmClockEnv(),
) {
    private data class ScheduledUpcoming(val alarmId: Int, val triggerTimeMillis: Long)
    private data class MutationOutcome(val savedId: Int, val triggerTimeMillis: Long?)
    private data class ToggleOutcome(val updated: Boolean, val triggerTimeMillis: Long?)

    private val latestToastRequest = AtomicInteger()
    private val scheduleLock = Any()
    private var lastScheduledUpcoming: ScheduledUpcoming? = null

    /** When alarms rang last, by alarm. */
    private val lastRings = HashMap<Int, Long>()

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

    /** If the clock is corrected a little right after an alarm rang, time stands still, so that it rings only once. */
    private fun now(): Long {
        val now = env.nowMillis()
        return lastRings.values.filter { it - now in 1..MAX_RING_DELAY }.maxOrNull() ?: now
    }

    private fun isHandled(alarmId: Int) =
        scheduler.isRinging(alarmId) || lastRings[alarmId]?.let { now() - it in 0..MAX_RING_DELAY } == true

    /**
     * Returns the earliest upcoming enabled alarm, honoring skips and snoozes.
     */
    internal fun getNextScheduledAlarm(): ScheduledAlarm? = synchronized(scheduleLock) {
        selectUpcomingAlarm(store.getEnabledAlarms(), now(), env.zone())
    }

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

    private fun performReschedule(
        notifyUiIfUnchanged: Boolean,
        forceUpcoming: Boolean,
        clockChanged: Boolean,
    ): RescheduleSummary {
        val plan = synchronized(scheduleLock) {
            val plan = planAlarmReschedule(
                candidates = store.getAlarmsForReschedule(),
                nowMillis = now(),
                zone = env.zone(),
                clockChanged = clockChanged,
                isHandled = ::isHandled,
            )

            if (plan.toSchedule.isNotEmpty()) {
                scheduler.scheduleAlarmClocks(plan.toSchedule)
            }
            plan.changed.filterNot { it.isEnabled }.forEach(scheduler::cancelAlarmClock)
            if (plan.changed.isNotEmpty()) {
                store.updateAlarms(plan.changed)
            }
            applyUpcomingAlarmLocked(earliest = plan.earliestUpcoming, forceSchedule = forceUpcoming)
            plan
        }

        plan.missed.take(MAX_MISSED_NOTIFICATIONS).asReversed().forEach { scheduler.postMissedNotification(it.alarm) }
        scheduler.notifyObservers(
            updateWidgets = true,
            refreshUi = notifyUiIfUnchanged || plan.changed.isNotEmpty(),
        )

        return RescheduleSummary(
            hasEnabledAlarms = plan.hasEnabledAlarms,
            earliestTriggerTimeMillis = plan.earliestUpcoming?.triggerTimeMillis,
        )
    }

    /**
     * Inserts or updates an alarm in storage, re-reads the persisted row, and reconciles
     * AlarmManager + upcoming notification atomically under the serial lock.
     */
    fun saveAlarm(
        alarm: Alarm,
        showToasts: Boolean = alarm.isEnabled,
        onResult: ((Int) -> Unit)? = null,
    ) {
        val toastRequest = if (showToasts) latestToastRequest.incrementAndGet() else null
        val alarmCopy = alarm.copy()
        executor.execute {
            val outcome = synchronized(scheduleLock) {
                restartScheduleLocked(alarmCopy)
                val savedId = store.saveAlarm(alarmCopy)
                if (savedId == -1) {
                    return@synchronized MutationOutcome(savedId = -1, triggerTimeMillis = null)
                }
                val persisted = store.getAlarmWithId(savedId)
                val trigger = reconcileAlarmLocked(
                    persisted = persisted,
                    fallback = alarmCopy.copy(id = savedId),
                )
                refreshUpcomingAlarmLocked()
                MutationOutcome(savedId = savedId, triggerTimeMillis = trigger)
            }

            if (outcome.savedId != -1) {
                maybeShowToast(toastRequest, outcome.triggerTimeMillis)
                scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
            }
            if (onResult != null) {
                scheduler.postToMain { onResult(outcome.savedId) }
            }
        }
    }

    /** The new schedule counts, unless the alarm is snoozed and just its label or sound was changed. */
    private fun restartScheduleLocked(alarm: Alarm) {
        updateNonRecurringAlarmDay(alarm, now(), env.zone())
        val stored = if (alarm.id > 0) store.getAlarmWithId(alarm.id) else null
        if (stored?.keepsSnooze(edited = alarm, now()) == true) {
            alarm.snoozedUntil = stored.snoozedUntil
            if (!alarm.isRecurring()) {
                // It has already rung on its day, so it must not get another one.
                alarm.days = stored.days
                alarm.skippedDay = stored.skippedDay
            }
        }
    }

    /**
     * Toggles an alarm's enabled state (or deletes a disabled one-shot alarm), re-reads the
     * persisted row, and reconciles AlarmManager + upcoming notification atomically in call order.
     */
    fun setAlarmEnabled(
        alarmId: Int,
        enabled: Boolean,
        showToasts: Boolean = enabled,
        onResult: ((Boolean) -> Unit)? = null,
    ) {
        val toastRequest = if (showToasts) latestToastRequest.incrementAndGet() else null
        executor.execute {
            val outcome = synchronized(scheduleLock) {
                val current = store.getAlarmWithId(alarmId)
                    ?: return@synchronized ToggleOutcome(updated = false, triggerTimeMillis = null)
                if (!enabled && current.oneShot) {
                    val deleted = store.deleteAlarms(listOf(current))
                    if (deleted) {
                        scheduler.cancelAlarmClock(current)
                        refreshUpcomingAlarmLocked()
                    }
                    return@synchronized ToggleOutcome(updated = deleted, triggerTimeMillis = null)
                }

                val nextAlarm = current.copy(isEnabled = enabled)
                updateNonRecurringAlarmDay(nextAlarm, now(), env.zone())
                if (store.saveAlarm(nextAlarm) == -1) {
                    return@synchronized ToggleOutcome(updated = false, triggerTimeMillis = null)
                }

                val persisted = store.getAlarmWithId(alarmId)
                val trigger = reconcileAlarmLocked(
                    persisted = persisted,
                    fallback = current,
                )
                refreshUpcomingAlarmLocked()
                ToggleOutcome(updated = true, triggerTimeMillis = trigger)
            }

            if (outcome.updated && !enabled) {
                stopRinging(listOf(alarmId))
            }
            if (outcome.updated) {
                maybeShowToast(toastRequest, outcome.triggerTimeMillis)
                scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
            }
            if (onResult != null) {
                scheduler.postToMain { onResult(outcome.updated) }
            }
        }
    }

    /**
     * Imports alarms from backup atomically: deduplicates, inserts, re-reads each persisted row,
     * schedules enabled alarms immediately, and updates the upcoming alarm + widgets + UI.
     */
    fun importAlarms(alarms: List<Alarm>): Int {
        if (alarms.isEmpty()) return 0
        return runOrderedSync {
            val insertedCount = synchronized(scheduleLock) {
                val existingAlarms = store.getAlarms().toMutableList()
                val toSchedule = ArrayList<ScheduledAlarm>()
                val now = now()
                var count = 0

                for (alarm in alarms) {
                    if (!isAlarmAlreadyInserted(alarm, existingAlarms)) {
                        // The day of a one-time alarm is not part of the backup, and its time may have passed.
                        val copy = alarm.copy(id = 0).also { updateNonRecurringAlarmDay(it, now, env.zone()) }
                        val newId = store.saveAlarm(copy)
                        if (newId != -1) {
                            count++
                            val persisted = store.getAlarmWithId(newId)
                            if (persisted != null) {
                                existingAlarms.add(persisted)
                                collectImportedScheduleLocked(persisted, now, toSchedule)
                            }
                        }
                    }
                }

                if (toSchedule.isNotEmpty()) {
                    // The next ones first, in case there are more than Android allows.
                    scheduler.scheduleAlarmClocks(toSchedule.sortedBy { it.triggerTimeMillis })
                }
                if (count > 0) {
                    refreshUpcomingAlarmLocked()
                }
                count
            }

            if (insertedCount > 0) {
                scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
            }
            insertedCount
        }
    }

    private fun collectImportedScheduleLocked(
        persisted: Alarm,
        nowMillis: Long,
        toSchedule: MutableList<ScheduledAlarm>,
    ) {
        val trigger = if (persisted.isEnabled) getNextRing(persisted, nowMillis, env.zone()) else null
        if (trigger != null) {
            toSchedule.add(ScheduledAlarm(persisted, trigger))
        } else {
            scheduler.cancelAlarmClock(persisted)
        }
    }

    /**
     * Resets alarms referencing a deleted sound URI to the default sound, serialized with other
     * alarm mutations.
     */
    fun resetDeletedSoundUri(deletedUri: String, defaultTitle: String, defaultUri: String) {
        runOrdered {
            synchronized(scheduleLock) {
                store.replaceSoundUri(deletedUri, defaultTitle, defaultUri)
            }
        }
    }

    /**
     * Schedules the next occurrence of the given alarm after re-reading its persisted state.
     */
    fun scheduleNextOccurrence(alarm: Alarm, showToasts: Boolean = false) {
        val toastRequest = if (showToasts) latestToastRequest.incrementAndGet() else null
        runOrdered {
            val triggerTimeMillis = synchronized(scheduleLock) {
                var persisted = store.getAlarmWithId(alarm.id)
                if (persisted != null && persisted.isEnabled && nextRing(persisted) == null) {
                    // The time of a new one-time alarm has passed before it got here.
                    updateNonRecurringAlarmDay(persisted, now(), env.zone())
                    store.saveAlarm(persisted)
                    persisted = store.getAlarmWithId(alarm.id)
                }
                val trigger = reconcileAlarmLocked(
                    persisted = persisted,
                    fallback = alarm,
                )
                refreshUpcomingAlarmLocked()
                trigger
            }
            maybeShowToast(toastRequest, triggerTimeMillis)
            scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
        }
    }

    /**
     * Cancels and deletes the given alarms from storage, then refreshes upcoming alarm & widgets.
     */
    fun deleteAlarms(alarms: List<Alarm>, notifyUi: Boolean = true) {
        if (alarms.isEmpty()) return
        val toDelete = alarms.map { it.copy() }
        runOrdered {
            synchronized(scheduleLock) {
                if (store.deleteAlarms(toDelete)) {
                    toDelete.forEach(scheduler::cancelAlarmClock)
                    refreshUpcomingAlarmLocked()
                }
            }
            stopRinging(toDelete.map { it.id })
            scheduler.notifyObservers(updateWidgets = true, refreshUi = notifyUi)
        }
    }

    /**
     * Undoes [deleteAlarms]. The alarms get new ids. Other than with [saveAlarm], snoozes and skips go on, and an alarm
     * whose time came since [deletedAt] rings at once.
     */
    fun restoreAlarms(alarms: List<Alarm>, deletedAt: Long, onResult: (ids: List<Int>) -> Unit) {
        executor.execute {
            val now = env.nowMillis()
            val zone = env.zone()
            val (deletedOn, today) = listOf(deletedAt, now).map {
                Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toEpochDay()
            }
            val ids = synchronized(scheduleLock) {
                alarms.map { alarm ->
                    val copy = alarm.copy(id = 0)
                    refreshNonRecurringAlarm(copy, today - deletedOn, now, zone)
                    if (alarm.isEnabled && alarm.isRecurring()) {
                        // Only the end of a snooze can be overdue, see getOverdueSince.
                        getNextRing(alarm, deletedAt, zone)?.takeIf { it <= now }?.let { copy.snoozedUntil = it }
                    }
                    store.saveAlarm(copy)
                }
            }
            performReschedule(notifyUiIfUnchanged = true, forceUpcoming = false, clockChanged = false)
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
            val skipped = synchronized(scheduleLock) {
                val alarm = store.getAlarmWithId(alarmId) ?: return@synchronized false
                if (!alarm.isEnabled) {
                    scheduler.cancelAlarmClock(alarm)
                    refreshUpcomingAlarmLocked()
                    return@synchronized false
                }

                if (ringAt != 0L && ringAt != nextRing(alarm)) return@synchronized false
                if (!skipNextRingLocked(alarm)) return@synchronized false
                reconcileAlarmLocked(persisted = store.getAlarmWithId(alarmId), fallback = alarm)
                refreshUpcomingAlarmLocked()
                true
            }

            if (skipped) {
                scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
            }
        }
    }

    private fun skipNextRingLocked(alarm: Alarm): Boolean {
        val next = nextRing(alarm)
        val afterSnooze = alarm.copy(snoozedUntil = 0)
        val isSnoozeNext = next != null && next == alarm.snoozedUntil
        return when {
            isSnoozeNext && nextRing(afterSnooze) != null -> store.setSnooze(alarm.id, 0)
            !alarm.isRecurring() -> disableOrDeleteOneTimeAlarmLocked(alarm)
            else -> {
                val day = getNextRingDay(alarm.copy(skippedDay = 0), now(), env.zone())?.toEpochDay()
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
     */
    fun onAlarmTriggered(alarmId: Int, isSnooze: Boolean = false) {
        val isTooEarly = isSnooze && store.getAlarmWithId(alarmId)?.isSnoozing() == true
        if (!isTooEarly) {
            scheduler.sendServiceAction(AlarmService.ACTION_START_ALARM, alarmId)
        }

        runOrdered {
            synchronized(scheduleLock) {
                if (lastScheduledUpcoming?.alarmId == alarmId) {
                    lastScheduledUpcoming = null
                }
                val alarm = store.getAlarmWithId(alarmId)
                if (!isTooEarly) {
                    lastRings[alarmId] = env.nowMillis()
                    if (alarm != null && alarm.snoozedUntil != 0L && !alarm.isSnoozing()) {
                        store.setSnooze(alarmId, 0)
                        alarm.snoozedUntil = 0
                    }
                }
                if (alarm != null) {
                    reconcileAlarmLocked(persisted = alarm, fallback = alarm)
                }
                refreshUpcomingAlarmLocked()
            }
            scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
        }
    }

    private fun Alarm.isSnoozing() = snoozedUntil > env.nowMillis() + MAX_EARLY_RING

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
            synchronized(scheduleLock) {
                val alarm = store.getAlarmWithId(alarmId)
                // If it was edited while ringing, a new ring lies ahead that has nothing to do with this one.
                val hasNewRing = alarm != null && alarm.isEnabled && nextRing(alarm) != null
                if (alarm != null && !alarm.isRecurring() && !hasNewRing) {
                    scheduler.cancelAlarmClock(alarm)
                    disableOrDeleteOneTimeAlarmLocked(alarm)
                }
                refreshUpcomingAlarmLocked()
            }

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
            synchronized(scheduleLock) {
                val alarm = store.getAlarmWithId(alarmId) ?: createUnreadableAlarm(alarmId)
                // A one-time alarm may be off because it rang past midnight, others only if somebody turned them off.
                if (alarm.isEnabled || !alarm.isRecurring()) {
                    alarm.snoozedUntil = env.nowMillis() + snoozeMinutes * MILLIS_PER_MINUTE
                    store.setSnooze(alarmId, alarm.snoozedUntil)
                    val next = nextRing(alarm).takeIf { alarm.isEnabled } ?: alarm.snoozedUntil
                    scheduler.scheduleAlarmClocks(listOf(ScheduledAlarm(alarm, next)))
                    refreshUpcomingAlarmLocked()
                }
            }

            scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
        }
    }

    private fun reconcileAlarmLocked(persisted: Alarm?, fallback: Alarm): Long? {
        val trigger = persisted?.takeIf { it.isEnabled }?.let(::nextRing)
        if (trigger == null) {
            scheduler.cancelAlarmClock(persisted ?: fallback)
        } else {
            scheduler.scheduleAlarmClocks(listOf(ScheduledAlarm(persisted, trigger)))
        }
        return trigger
    }

    private fun disableOrDeleteOneTimeAlarmLocked(alarm: Alarm): Boolean {
        require(!alarm.isRecurring()) {
            "Alarm ${alarm.id} is repeating but was passed to disableOrDeleteOneTimeAlarmLocked()"
        }

        return if (alarm.oneShot) {
            store.deleteAlarms(listOf(alarm))
        } else {
            store.updateAlarms(listOf(alarm.copy(isEnabled = false, snoozedUntil = 0)))
        }
    }

    private fun nextRing(alarm: Alarm) = getNextRing(alarm, now(), env.zone())

    private fun refreshUpcomingAlarmLocked() {
        val earliest = selectUpcomingAlarm(store.getEnabledAlarms(), now(), env.zone())
        applyUpcomingAlarmLocked(earliest = earliest, forceSchedule = false)
    }

    private fun applyUpcomingAlarmLocked(earliest: ScheduledAlarm?, forceSchedule: Boolean) {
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
    override fun getAlarmWithId(id: Int): Alarm? = attempt(onFailure = null) { db.getAlarmWithId(id) }
    override fun getEnabledAlarms(): List<Alarm> = attempt(onFailure = emptyList()) { db.getEnabledAlarms() }
    override fun getAlarmsForReschedule() = attempt(onFailure = emptyList()) { db.getAlarmsForReschedule() }
    override fun saveAlarm(alarm: Alarm): Int = attempt(onFailure = -1) {
        when {
            alarm.id <= 0 -> db.insertAlarm(alarm)
            db.updateAlarm(alarm) -> alarm.id
            else -> -1
        }
    }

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
        attempt(onFailure = Unit) {
            db.updateAlarms(
                db.getAlarmsWithUri(deletedUri).map { it.copy(soundTitle = defaultTitle, soundUri = defaultUri) },
            )
        }

    /** Alarms have to ring, stop and be scheduled also if the storage is full. */
    @Suppress("TooGenericExceptionCaught") // a database that was closed as broken throws other exceptions
    private fun <T> attempt(onFailure: T, block: () -> T): T = try {
        block()
    } catch (e: RuntimeException) {
        db.context.showErrorToast(e)
        onFailure
    }
}

private class AndroidAlarmSchedulerGateway(
    private val context: Application,
    private val bus: EventBus,
) : AlarmSchedulerGateway {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var remainingTimeToast: Toast? = null

    override fun scheduleAlarmClocks(alarms: List<ScheduledAlarm>) {
        val openAlarmTabIntent = context.getOpenAlarmTabIntent()
        alarms.forEach { scheduled ->
            context.setupAlarmClockOnly(
                alarm = scheduled.alarm,
                triggerTimeMillis = scheduled.triggerTimeMillis,
                openAlarmTabIntent = openAlarmTabIntent,
            )
        }
    }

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
