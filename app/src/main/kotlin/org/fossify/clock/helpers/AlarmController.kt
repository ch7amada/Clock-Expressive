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
import org.fossify.clock.extensions.hideNotification
import org.fossify.clock.extensions.setupAlarmClockOnly
import org.fossify.clock.extensions.setupUpcomingAlarm
import org.fossify.clock.extensions.updateWidgets
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.AlarmEvent
import org.fossify.clock.services.AlarmService
import org.fossify.commons.extensions.removeBit
import org.fossify.commons.extensions.showErrorToast
import org.greenrobot.eventbus.EventBus
import java.util.concurrent.Callable
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

internal data class ScheduledAlarm(
    val alarm: Alarm,
    val triggerTimeMillis: Long,
)

internal sealed class AlarmTriggerOverride {
    data class ExactTrigger(val triggerTimeMillis: Long) : AlarmTriggerOverride()
    data class SuppressedUntil(val suppressedUntilMillis: Long) : AlarmTriggerOverride()
}

internal data class ReschedulePlan(
    val expiredToDisable: List<Alarm>,
    val toSchedule: List<ScheduledAlarm>,
    val earliestUpcoming: ScheduledAlarm?,
    val hasEnabledAlarms: Boolean,
)

data class RescheduleSummary(
    val hasEnabledAlarms: Boolean,
    val earliestTriggerTimeMillis: Long?,
)

internal interface AlarmStore {
    fun getAlarms(): List<Alarm>
    fun getAlarmWithId(id: Int): Alarm?
    fun getEnabledAlarms(): List<Alarm>
    fun getAlarmsForReschedule(): List<DBHelper.RescheduleCandidate>
    fun saveAlarm(alarm: Alarm): Int
    fun updateAlarmEnabledState(id: Int, isEnabled: Boolean): Boolean
    fun snoozeOneTimeAlarm(id: Int, snoozedUntil: Long)
    fun disableAlarms(ids: Collection<Int>): Int
    fun deleteAlarms(alarms: List<Alarm>)
    fun replaceSoundUri(deletedUri: String, defaultTitle: String, defaultUri: String)
}

internal interface AlarmSchedulerGateway {
    fun scheduleAlarmClocks(alarms: List<ScheduledAlarm>)
    fun cancelAlarmClock(alarm: Alarm)
    fun scheduleUpcomingAlarm(alarm: Alarm, triggerTimeMillis: Long)
    fun cancelUpcomingAlarm()
    fun hideUpcomingNotification()
    fun notifyObservers(updateWidgets: Boolean, refreshUi: Boolean)
    fun showRemainingTimeToast(toastRequest: Int, remainingMillis: Long)
    fun postAlarmStopped(alarmId: Int)
    fun sendServiceAction(action: String, alarmId: Int)
    fun postToMain(action: () -> Unit)
}

internal class AlarmClockEnv(
    val nowMillis: () -> Long = System::currentTimeMillis,
    val currentDayMinutes: () -> Int = ::getCurrentDayMinutes,
    val todayBit: () -> Int = ::getTodayBit,
    val nextTriggerTimeMillis: (Alarm) -> Long? = { getTimeOfNextAlarm(it)?.timeInMillis },
    val updateNonRecurringDay: (Alarm) -> Unit = ::updateNonRecurringAlarmDay,
)

internal fun selectEarliestScheduledAlarm(scheduled: List<ScheduledAlarm>): ScheduledAlarm? =
    scheduled.minWithOrNull(compareBy<ScheduledAlarm> { it.triggerTimeMillis }.thenBy { it.alarm.id })

internal fun selectUpcomingAlarm(
    enabledAlarms: List<Alarm>,
    nowMillis: Long,
    currentDayMinutes: Int,
    overrides: Map<Int, AlarmTriggerOverride> = emptyMap(),
    nextTriggerTimeMillis: (Alarm) -> Long?,
): ScheduledAlarm? {
    val scheduled = ArrayList<ScheduledAlarm>(enabledAlarms.size)
    for (alarm in enabledAlarms) {
        if (!alarm.isEnabled) continue
        val trigger = resolveEffectiveTrigger(
            alarm = alarm,
            nowMillis = nowMillis,
            currentDayMinutes = currentDayMinutes,
            override = overrides[alarm.id],
            nextTriggerTimeMillis = nextTriggerTimeMillis,
        )
        if (trigger != null && trigger > nowMillis) {
            scheduled.add(ScheduledAlarm(alarm, trigger))
        }
    }
    return selectEarliestScheduledAlarm(scheduled)
}

internal fun planAlarmReschedule(
    candidates: List<DBHelper.RescheduleCandidate>,
    currentDayMinutes: Int,
    nextTriggerTimeMillis: (Alarm) -> Long?,
    nowMillis: Long = 0L,
    overrides: Map<Int, AlarmTriggerOverride> = emptyMap(),
): ReschedulePlan {
    val expiredToDisable = ArrayList<Alarm>()
    val toSchedule = ArrayList<ScheduledAlarm>(candidates.size)
    var hasEnabledAlarms = false

    for (candidate in candidates) {
        val alarm = candidate.alarm
        if (!alarm.isEnabled) {
            if (!alarm.isRecurring() && (candidate.wasEnabledInDb || candidate.hadPendingSnoozeInDb)) {
                expiredToDisable.add(alarm)
            }
            continue
        }
        hasEnabledAlarms = true
        val triggerTimeMillis = resolveEffectiveTrigger(
            alarm = alarm,
            nowMillis = nowMillis,
            currentDayMinutes = currentDayMinutes,
            override = overrides[alarm.id],
            nextTriggerTimeMillis = nextTriggerTimeMillis,
        )
        if (triggerTimeMillis != null) {
            toSchedule.add(ScheduledAlarm(alarm, triggerTimeMillis))
        }
    }

    return ReschedulePlan(
        expiredToDisable = expiredToDisable,
        toSchedule = toSchedule,
        earliestUpcoming = selectEarliestScheduledAlarm(toSchedule),
        hasEnabledAlarms = hasEnabledAlarms,
    )
}

private fun resolveEffectiveTrigger(
    alarm: Alarm,
    nowMillis: Long,
    currentDayMinutes: Int,
    override: AlarmTriggerOverride?,
    nextTriggerTimeMillis: (Alarm) -> Long?,
): Long? = when (override) {
    is AlarmTriggerOverride.ExactTrigger -> {
        if (override.triggerTimeMillis > nowMillis) {
            override.triggerTimeMillis
        } else {
            resolveDefaultTrigger(alarm, nowMillis, currentDayMinutes, nextTriggerTimeMillis)
        }
    }

    is AlarmTriggerOverride.SuppressedUntil -> {
        if (nowMillis < override.suppressedUntilMillis) {
            null
        } else {
            resolveDefaultTrigger(alarm, nowMillis, currentDayMinutes, nextTriggerTimeMillis)
        }
    }

    null -> resolveDefaultTrigger(alarm, nowMillis, currentDayMinutes, nextTriggerTimeMillis)
}

private fun resolveDefaultTrigger(
    alarm: Alarm,
    nowMillis: Long,
    currentDayMinutes: Int,
    nextTriggerTimeMillis: (Alarm) -> Long?,
): Long? {
    val eligible = alarm.isSnoozed() || !alarm.isToday() || alarm.timeInMinutes > currentDayMinutes
    if (!eligible) return null
    val trigger = nextTriggerTimeMillis(alarm) ?: return null
    return trigger.takeIf { it > nowMillis }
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
    private val triggerOverrides = HashMap<Int, AlarmTriggerOverride>()
    private var lastScheduledUpcoming: ScheduledUpcoming? = null

    constructor(
        context: Application,
        db: DBHelper,
        bus: EventBus,
    ) : this(
        store = DbAlarmStore(db),
        scheduler = AndroidAlarmSchedulerGateway(context, bus),
        executor = createSerialExecutor(),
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

    /**
     * Returns the trigger time of the earliest upcoming enabled alarm, honoring active skip and
     * snooze overrides.
     */
    fun getNextScheduledTriggerMillis(): Long? = synchronized(scheduleLock) {
        val now = env.nowMillis()
        pruneExpiredOverridesLocked(now)
        selectUpcomingAlarm(
            enabledAlarms = store.getEnabledAlarms(),
            nowMillis = now,
            currentDayMinutes = env.currentDayMinutes(),
            overrides = triggerOverrides,
            nextTriggerTimeMillis = env.nextTriggerTimeMillis,
        )?.triggerTimeMillis
    }

    /**
     * Reschedules all enabled alarms in a single batch, blocking until complete (for receivers).
     */
    fun rescheduleEnabledAlarms(
        notifyUiIfUnchanged: Boolean = true,
        preserveOverrides: Boolean = false,
    ): RescheduleSummary = runOrderedSync {
        performReschedule(notifyUiIfUnchanged, preserveOverrides)
    }

    /**
     * App-scoped asynchronous reschedule (for activity launch), independent of activity lifecycle.
     */
    fun rescheduleEnabledAlarmsAsync(
        notifyUiIfUnchanged: Boolean = true,
        preserveOverrides: Boolean = false,
        onComplete: ((RescheduleSummary) -> Unit)? = null,
    ) {
        executor.execute {
            val summary = performReschedule(notifyUiIfUnchanged, preserveOverrides)
            if (onComplete != null) {
                scheduler.postToMain { onComplete(summary) }
            }
        }
    }

    private fun performReschedule(
        notifyUiIfUnchanged: Boolean,
        preserveOverrides: Boolean,
    ): RescheduleSummary {
        val plan = synchronized(scheduleLock) {
            if (!preserveOverrides) {
                triggerOverrides.clear()
            }
            val now = env.nowMillis()
            pruneExpiredOverridesLocked(now)
            val candidates = store.getAlarmsForReschedule()
            val plan = planAlarmReschedule(
                candidates = candidates,
                currentDayMinutes = env.currentDayMinutes(),
                nextTriggerTimeMillis = env.nextTriggerTimeMillis,
                nowMillis = now,
                overrides = triggerOverrides,
            )

            if (plan.expiredToDisable.isNotEmpty()) {
                plan.expiredToDisable.forEach { expired ->
                    triggerOverrides.remove(expired.id)
                    scheduler.cancelAlarmClock(expired)
                    hideUpcomingIfMatchesLocked(expired.id)
                }
                store.disableAlarms(plan.expiredToDisable.map { it.id })
            }

            if (plan.toSchedule.isNotEmpty()) {
                scheduler.scheduleAlarmClocks(plan.toSchedule)
            }
            applyUpcomingAlarmLocked(
                earliest = plan.earliestUpcoming,
                forceSchedule = !preserveOverrides,
            )
            plan
        }

        scheduler.notifyObservers(
            updateWidgets = true,
            refreshUi = notifyUiIfUnchanged || plan.expiredToDisable.isNotEmpty(),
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
                if (alarmCopy.id > 0) {
                    triggerOverrides.remove(alarmCopy.id)
                }
                val savedId = store.saveAlarm(alarmCopy)
                if (savedId == -1) {
                    return@synchronized MutationOutcome(savedId = -1, triggerTimeMillis = null)
                }
                val persisted = store.getAlarmWithId(savedId)
                val trigger = reconcileAlarmLocked(
                    alarmId = savedId,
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
                triggerOverrides.remove(alarmId)

                if (!enabled && current.oneShot) {
                    scheduler.cancelAlarmClock(current)
                    hideUpcomingIfMatchesLocked(alarmId)
                    store.deleteAlarms(listOf(current))
                    refreshUpcomingAlarmLocked()
                    return@synchronized ToggleOutcome(updated = true, triggerTimeMillis = null)
                }

                val updated = if (!current.isRecurring()) {
                    val nextAlarm = current.copy(isEnabled = enabled).also(env.updateNonRecurringDay)
                    store.saveAlarm(nextAlarm) != -1
                } else {
                    store.updateAlarmEnabledState(alarmId, enabled)
                }
                if (!updated) {
                    return@synchronized ToggleOutcome(updated = false, triggerTimeMillis = null)
                }

                val persisted = store.getAlarmWithId(alarmId)
                val trigger = reconcileAlarmLocked(
                    alarmId = alarmId,
                    persisted = persisted,
                    fallback = current,
                )
                refreshUpcomingAlarmLocked()
                ToggleOutcome(updated = true, triggerTimeMillis = trigger)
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
                val dayMinutes = env.currentDayMinutes()
                val now = env.nowMillis()
                var count = 0

                for (alarm in alarms) {
                    if (!isAlarmAlreadyInserted(alarm, existingAlarms)) {
                        val newId = store.saveAlarm(alarm.copy(id = 0))
                        if (newId != -1) {
                            count++
                            triggerOverrides.remove(newId)
                            val persisted = store.getAlarmWithId(newId)
                            if (persisted != null) {
                                existingAlarms.add(persisted)
                                collectImportedScheduleLocked(persisted, now, dayMinutes, toSchedule)
                            }
                        }
                    }
                }

                if (toSchedule.isNotEmpty()) {
                    scheduler.scheduleAlarmClocks(toSchedule)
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
        currentDayMinutes: Int,
        toSchedule: MutableList<ScheduledAlarm>,
    ) {
        if (persisted.isEnabled) {
            val trigger = resolveDefaultTrigger(
                alarm = persisted,
                nowMillis = nowMillis,
                currentDayMinutes = currentDayMinutes,
                nextTriggerTimeMillis = env.nextTriggerTimeMillis,
            )
            if (trigger != null) {
                toSchedule.add(ScheduledAlarm(persisted, trigger))
            } else {
                scheduler.cancelAlarmClock(persisted)
            }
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
                triggerOverrides.remove(alarm.id)
                val persisted = store.getAlarmWithId(alarm.id)
                val trigger = reconcileAlarmLocked(
                    alarmId = alarm.id,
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
     * Cancels a single alarm and keeps the shared upcoming-alarm notification aligned.
     */
    fun cancelAlarm(alarm: Alarm, notifyUi: Boolean = false) {
        runOrdered {
            synchronized(scheduleLock) {
                triggerOverrides.remove(alarm.id)
                scheduler.cancelAlarmClock(alarm)
                hideUpcomingIfMatchesLocked(alarm.id)
                refreshUpcomingAlarmLocked()
            }
            scheduler.notifyObservers(updateWidgets = true, refreshUi = notifyUi)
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
                toDelete.forEach { alarm ->
                    triggerOverrides.remove(alarm.id)
                    scheduler.cancelAlarmClock(alarm)
                    hideUpcomingIfMatchesLocked(alarm.id)
                }
                store.deleteAlarms(toDelete)
                refreshUpcomingAlarmLocked()
            }
            scheduler.notifyObservers(updateWidgets = true, refreshUi = notifyUi)
        }
    }

    /**
     * Skips (cancels) the next scheduled occurrence of an alarm before it rings, recording an
     * override so subsequent refreshes do not resurrect a phantom upcoming notification.
     */
    fun skipNextOccurrence(alarmId: Int) {
        runOrdered {
            val skipped = synchronized(scheduleLock) {
                val alarm = store.getAlarmWithId(alarmId) ?: return@synchronized false
                scheduler.cancelAlarmClock(alarm)
                hideUpcomingIfMatchesLocked(alarm.id)

                if (!alarm.isEnabled) {
                    triggerOverrides.remove(alarm.id)
                    refreshUpcomingAlarmLocked()
                    return@synchronized false
                }

                if (alarm.isRecurring()) {
                    skipRecurringAlarmLocked(alarm)
                } else {
                    triggerOverrides.remove(alarm.id)
                    disableOrDeleteOneTimeAlarmLocked(alarm)
                }

                refreshUpcomingAlarmLocked()
                true
            }

            if (skipped) {
                scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
            }
        }
    }

    private fun skipRecurringAlarmLocked(alarm: Alarm) {
        val todayBitmask = env.todayBit()
        if (alarm.days and todayBitmask != 0) {
            val remainingDays = alarm.days.removeBit(todayBitmask)
            if (remainingDays > 0) {
                val alarmForScheduling = alarm.copy(days = remainingDays)
                val trigger = scheduleNextAlarmOnlyLocked(alarmForScheduling)
                if (trigger != null) {
                    triggerOverrides[alarm.id] = AlarmTriggerOverride.ExactTrigger(trigger)
                } else {
                    triggerOverrides.remove(alarm.id)
                }
            } else {
                val todayTrigger = env.nextTriggerTimeMillis(alarm)
                if (todayTrigger != null && todayTrigger > env.nowMillis()) {
                    triggerOverrides[alarm.id] = AlarmTriggerOverride.SuppressedUntil(todayTrigger)
                } else {
                    triggerOverrides.remove(alarm.id)
                }
            }
        } else {
            val trigger = scheduleNextAlarmOnlyLocked(alarm)
            if (trigger != null) {
                triggerOverrides[alarm.id] = AlarmTriggerOverride.ExactTrigger(trigger)
            } else {
                triggerOverrides.remove(alarm.id)
            }
        }
    }

    /**
     * Handles the triggering of an alarm: starts AlarmService immediately, then reschedules
     * repeating alarms and refreshes the upcoming notification.
     */
    fun onAlarmTriggered(alarmId: Int) {
        scheduler.sendServiceAction(AlarmService.ACTION_START_ALARM, alarmId)

        runOrdered {
            val rescheduled = synchronized(scheduleLock) {
                triggerOverrides.remove(alarmId)
                if (lastScheduledUpcoming?.alarmId == alarmId) {
                    lastScheduledUpcoming = null
                }
                val alarm = store.getAlarmWithId(alarmId) ?: return@synchronized false
                if (alarm.isRecurring() && alarm.isEnabled) {
                    scheduleNextAlarmOnlyLocked(alarm)
                    refreshUpcomingAlarmLocked()
                    true
                } else {
                    false
                }
            }
            if (rescheduled) {
                scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
            }
        }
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
        scheduler.postAlarmStopped(alarmId)

        runOrdered {
            synchronized(scheduleLock) {
                triggerOverrides.remove(alarmId)
                if (lastScheduledUpcoming?.alarmId == alarmId) {
                    lastScheduledUpcoming = null
                }
                val alarm = store.getAlarmWithId(alarmId)
                if (alarm != null && !alarm.isRecurring()) {
                    scheduler.cancelAlarmClock(alarm)
                    disableOrDeleteOneTimeAlarmLocked(alarm)
                }
                refreshUpcomingAlarmLocked()
            }

            scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
        }
    }

    /**
     * Snoozes an alarm that is currently ringing and records its snooze trigger so upcoming-alarm
     * recalculations preserve recurring snoozes too.
     */
    fun snoozeAlarm(alarmId: Int, snoozeMinutes: Int) {
        scheduler.sendServiceAction(AlarmService.ACTION_STOP_ALARM, alarmId)
        scheduler.postAlarmStopped(alarmId)

        runOrdered {
            synchronized(scheduleLock) {
                val alarm = store.getAlarmWithId(alarmId)
                if (alarm != null) {
                    val triggerTimeMillis = env.nowMillis() + snoozeMinutes * MILLIS_PER_MINUTE
                    if (!alarm.isRecurring()) {
                        store.snoozeOneTimeAlarm(alarmId, triggerTimeMillis)
                    }
                    triggerOverrides[alarm.id] = AlarmTriggerOverride.ExactTrigger(triggerTimeMillis)
                    scheduler.scheduleAlarmClocks(listOf(ScheduledAlarm(alarm, triggerTimeMillis)))
                    refreshUpcomingAlarmLocked()
                }
            }

            scheduler.notifyObservers(updateWidgets = true, refreshUi = true)
        }
    }

    private fun reconcileAlarmLocked(alarmId: Int, persisted: Alarm?, fallback: Alarm): Long? {
        if (persisted == null || !persisted.isEnabled) {
            scheduler.cancelAlarmClock(persisted ?: fallback)
            hideUpcomingIfMatchesLocked(alarmId)
            return null
        }
        val trigger = scheduleNextAlarmOnlyLocked(persisted)
        if (trigger == null) {
            scheduler.cancelAlarmClock(persisted)
        }
        return trigger
    }

    private fun disableOrDeleteOneTimeAlarmLocked(alarm: Alarm) {
        require(!alarm.isRecurring()) {
            "Alarm ${alarm.id} is repeating but was passed to disableOrDeleteOneTimeAlarmLocked()"
        }

        if (alarm.oneShot) {
            alarm.isEnabled = false
            store.deleteAlarms(listOf(alarm))
        } else {
            store.updateAlarmEnabledState(alarm.id, false)
        }
    }

    private fun scheduleNextAlarmOnlyLocked(alarm: Alarm): Long? {
        val triggerTimeMillis = env.nextTriggerTimeMillis(alarm) ?: return null
        scheduler.scheduleAlarmClocks(listOf(ScheduledAlarm(alarm, triggerTimeMillis)))
        return triggerTimeMillis
    }

    private fun refreshUpcomingAlarmLocked(forceSchedule: Boolean = false) {
        val now = env.nowMillis()
        pruneExpiredOverridesLocked(now)
        val earliest = selectUpcomingAlarm(
            enabledAlarms = store.getEnabledAlarms(),
            nowMillis = now,
            currentDayMinutes = env.currentDayMinutes(),
            overrides = triggerOverrides,
            nextTriggerTimeMillis = env.nextTriggerTimeMillis,
        )
        applyUpcomingAlarmLocked(earliest = earliest, forceSchedule = forceSchedule)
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

    private fun hideUpcomingIfMatchesLocked(alarmId: Int) {
        if (lastScheduledUpcoming?.alarmId == alarmId) {
            scheduler.hideUpcomingNotification()
        }
    }

    private fun pruneExpiredOverridesLocked(nowMillis: Long) {
        if (triggerOverrides.isEmpty()) return
        val iterator = triggerOverrides.entries.iterator()
        while (iterator.hasNext()) {
            val expired = when (val override = iterator.next().value) {
                is AlarmTriggerOverride.ExactTrigger -> override.triggerTimeMillis <= nowMillis
                is AlarmTriggerOverride.SuppressedUntil -> override.suppressedUntilMillis <= nowMillis
            }
            if (expired) {
                iterator.remove()
            }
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
        private val workerCounter = AtomicLong(0L)

        @Volatile
        private var instance: AlarmController? = null

        internal fun createSerialExecutor(): ExecutorService =
            Executors.newSingleThreadExecutor { runnable ->
                Thread(runnable, "AlarmController-${workerCounter.incrementAndGet()}").apply {
                    isDaemon = true
                }
            }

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
    override fun getAlarms(): List<Alarm> = db.getAlarms()
    override fun getAlarmWithId(id: Int): Alarm? = db.getAlarmWithId(id)
    override fun getEnabledAlarms(): List<Alarm> = db.getEnabledAlarms()
    override fun getAlarmsForReschedule(): List<DBHelper.RescheduleCandidate> = db.getAlarmsForReschedule()
    override fun saveAlarm(alarm: Alarm): Int = when {
        alarm.id <= 0 -> db.insertAlarm(alarm)
        db.updateAlarm(alarm) -> alarm.id
        else -> -1
    }

    override fun updateAlarmEnabledState(id: Int, isEnabled: Boolean): Boolean =
        db.updateAlarmEnabledState(id, isEnabled)

    override fun snoozeOneTimeAlarm(id: Int, snoozedUntil: Long) = db.snoozeOneTimeAlarm(id, snoozedUntil)
    override fun disableAlarms(ids: Collection<Int>): Int = db.disableAlarms(ids)
    override fun deleteAlarms(alarms: List<Alarm>) = db.deleteAlarms(ArrayList(alarms))
    override fun replaceSoundUri(deletedUri: String, defaultTitle: String, defaultUri: String) {
        db.getAlarmsWithUri(deletedUri).forEach { alarm ->
            alarm.soundTitle = defaultTitle
            alarm.soundUri = defaultUri
            db.updateAlarm(alarm)
        }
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

    override fun hideUpcomingNotification() {
        context.hideNotification(UPCOMING_ALARM_NOTIFICATION_ID)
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

    override fun postAlarmStopped(alarmId: Int) {
        bus.post(AlarmEvent.Stopped(alarmId))
    }

    @Suppress("TooGenericExceptionCaught")
    override fun sendServiceAction(action: String, alarmId: Int) {
        try {
            val serviceIntent = Intent(context, AlarmService::class.java).apply {
                this.action = action
                putExtra(ALARM_ID, alarmId)
            }

            when (action) {
                AlarmService.ACTION_START_ALARM -> context.startForegroundService(serviceIntent)
                AlarmService.ACTION_STOP_ALARM,
                AlarmService.ACTION_SILENCE_ALARM,
                AlarmService.ACTION_RESUME_ALARM -> context.startService(serviceIntent)
                else -> throw IllegalArgumentException("Unknown action: $action")
            }
        } catch (e: Exception) {
            if (action == AlarmService.ACTION_STOP_ALARM) {
                context.hideNotification(ALARM_NOTIFICATION_ID)
                context.hideNotification(AlarmService.ALT_ALARM_NOTIFICATION_ID)
            } else {
                context.showErrorToast(e)
            }
        }
    }

    override fun postToMain(action: () -> Unit) {
        mainHandler.post(action)
    }
}
