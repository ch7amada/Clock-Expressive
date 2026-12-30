package org.fossify.clock.helpers

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.widget.Toast
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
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
import org.fossify.clock.services.AlarmService
import org.fossify.commons.extensions.removeBit
import org.fossify.commons.extensions.showErrorToast
import org.greenrobot.eventbus.EventBus
import java.util.Calendar
import java.util.concurrent.atomic.AtomicInteger

internal data class ScheduledAlarm(
    val alarm: Alarm,
    val triggerTimeMillis: Long,
)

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

internal fun selectEarliestScheduledAlarm(scheduled: List<ScheduledAlarm>): ScheduledAlarm? =
    scheduled.minWithOrNull(compareBy<ScheduledAlarm> { it.triggerTimeMillis }.thenBy { it.alarm.id })

internal fun planAlarmReschedule(
    candidates: List<DBHelper.RescheduleCandidate>,
    currentDayMinutes: Int,
    nextTriggerTimeMillis: (Alarm) -> Long?,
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
        // Preserve existing behavior for skipped upcoming alarms on reschedule.
        val shouldSchedule = alarm.isSnoozed() || !alarm.isToday() || alarm.timeInMinutes > currentDayMinutes
        val triggerTimeMillis = if (shouldSchedule) nextTriggerTimeMillis(alarm) else null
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

/**
 * Centralized class for handling alarm operations including dismissal, cancellation, scheduling,
 * and state management.
 */
class AlarmController(
    private val context: Application,
    private val db: DBHelper,
    private val bus: EventBus,
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val latestToastRequest = AtomicInteger()
    private val scheduleLock = Any()
    private var remainingTimeToast: Toast? = null
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun runOffMainThread(block: () -> Unit) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            ioScope.launch { block() }
        } else {
            block()
        }
    }

    /**
     * Reschedules all enabled alarms in a single batch, including pending snoozes of one-time alarms.
     * Expired non-recurring alarms are cancelled and disabled in one DB write.
     * Schedules the shared upcoming-alarm notification once for the earliest upcoming alarm and
     * notifies widgets/observers at most once.
     */
    fun rescheduleEnabledAlarms(notifyUiIfUnchanged: Boolean = true): RescheduleSummary {
        val plan = synchronized(scheduleLock) {
            val candidates = db.getAlarmsForReschedule()
            val plan = planAlarmReschedule(
                candidates = candidates,
                currentDayMinutes = getCurrentDayMinutes(),
                nextTriggerTimeMillis = { getTimeOfNextAlarm(it)?.timeInMillis },
            )

            if (plan.expiredToDisable.isNotEmpty()) {
                plan.expiredToDisable.forEach { context.cancelAlarmClockOnly(it) }
                db.disableAlarms(plan.expiredToDisable.map { it.id })
            }

            if (plan.toSchedule.isNotEmpty()) {
                val openAlarmTabIntent = context.getOpenAlarmTabIntent()
                plan.toSchedule.forEach { scheduled ->
                    context.setupAlarmClockOnly(
                        alarm = scheduled.alarm,
                        triggerTimeMillis = scheduled.triggerTimeMillis,
                        openAlarmTabIntent = openAlarmTabIntent,
                    )
                }
                plan.earliestUpcoming?.let { earliest ->
                    context.setupUpcomingAlarm(earliest.alarm, earliest.triggerTimeMillis)
                }
            } else {
                context.cancelUpcomingAlarm()
            }
            plan
        }

        context.updateWidgets()
        if (notifyUiIfUnchanged || plan.expiredToDisable.isNotEmpty()) {
            bus.post(AlarmEvent.Refresh)
        }

        return RescheduleSummary(
            hasEnabledAlarms = plan.hasEnabledAlarms,
            earliestTriggerTimeMillis = plan.earliestUpcoming?.triggerTimeMillis,
        )
    }

    /**
     * Schedules the next occurrence of the given alarm based on its properties (time, repetition).
     *
     * @param alarm The alarm to schedule.
     * @param showToasts If true, a remaining time toast will be shown for the alarm.
     */
    fun scheduleNextOccurrence(alarm: Alarm, showToasts: Boolean = false) {
        val toastRequest = if (showToasts) latestToastRequest.incrementAndGet() else null
        runOffMainThread {
            val triggerTimeMillis = synchronized(scheduleLock) {
                val trigger = scheduleNextAlarmOnly(alarm)
                refreshUpcomingAlarmLocked()
                trigger
            }
            if (toastRequest != null && triggerTimeMillis != null) {
                mainHandler.post {
                    if (toastRequest != latestToastRequest.get()) return@post
                    remainingTimeToast?.cancel()
                    val toast = context.createRemainingTimeToast(triggerTimeMillis - System.currentTimeMillis())
                    remainingTimeToast = toast
                    toast.show()
                }
            }
            notifyObservers()
        }
    }

    /**
     * Cancels a single alarm and keeps the shared upcoming-alarm notification aligned with
     * the earliest remaining enabled alarm.
     */
    fun cancelAlarm(alarm: Alarm, notifyUi: Boolean = false) {
        runOffMainThread {
            synchronized(scheduleLock) {
                context.cancelAlarmClockOnly(alarm)
                refreshUpcomingAlarmLocked()
            }
            context.updateWidgets()
            if (notifyUi) {
                bus.post(AlarmEvent.Refresh)
            }
        }
    }

    /**
     * Cancels and deletes the given alarms from storage, then keeps the shared upcoming-alarm
     * notification and widgets up to date.
     */
    fun deleteAlarms(alarms: List<Alarm>, notifyUi: Boolean = false) {
        if (alarms.isEmpty()) return
        runOffMainThread {
            synchronized(scheduleLock) {
                db.deleteAlarms(ArrayList(alarms))
                refreshUpcomingAlarmLocked()
            }
            context.updateWidgets()
            if (notifyUi) {
                bus.post(AlarmEvent.Refresh)
            }
        }
    }

    /**
     * Skips (cancels) the *next scheduled occurrence* of an alarm before it rings.
     * If the alarm is repeating, it cancels the upcoming alert and schedules the *following*
     * occurrence based on repetition rules. If the alarm is a one-time alarm, it cancels and
     * disables or deletes it.
     *
     * @param alarmId The ID of the upcoming alarm trigger to skip/cancel.
     */
    fun skipNextOccurrence(alarmId: Int) {
        runOffMainThread {
            val skipped = synchronized(scheduleLock) {
                val alarm = db.getAlarmWithId(alarmId) ?: return@synchronized false
                context.cancelAlarmClockOnly(alarm)

                // Schedule the *next* occurrence based on the original repeating schedule.
                var overrideAlarm: ScheduledAlarm? = null
                if (alarm.isRecurring()) {
                    // TODO: This is a bit of a hack. Skipped alarms should be tracked properly.
                    val todayBitmask = getTodayBit()
                    if (alarm.days and todayBitmask != 0) {
                        // If there are other days set, schedule based on those remaining days.
                        val remainingDays = alarm.days.removeBit(todayBitmask)
                        if (remainingDays > 0) {
                            val alarmForScheduling = alarm.copy(days = remainingDays)
                            val trigger = scheduleNextAlarmOnly(alarmForScheduling)
                            if (trigger != null) {
                                overrideAlarm = ScheduledAlarm(alarmForScheduling, trigger)
                            }
                        } else {
                            // Today was the ONLY weekday set. Skipping it means no weekdays are left.
                            // TODO: But does this mean the alarm won't be scheduled for next week?
                        }
                    } else {
                        // Not scheduled for today anyway, just reschedule the alarm.
                        val trigger = scheduleNextAlarmOnly(alarm)
                        if (trigger != null) {
                            overrideAlarm = ScheduledAlarm(alarm, trigger)
                        }
                    }
                } else {
                    disableOrDeleteOneTimeAlarm(alarm)
                }

                refreshUpcomingAlarmLocked(skippedAlarmId = alarm.id, replacement = overrideAlarm)
                true
            }

            if (skipped) {
                notifyObservers()
            }
        }
    }

    /**
     * Handles the triggering of an alarm.
     * If the alarm is repeating, it schedules the next occurrence immediately.
     * Then, it starts the service for sounding the alarm.
     *
     * @param alarmId The ID of the alarm that was triggered.
     */
    fun onAlarmTriggered(alarmId: Int) {
        sendIntentToService(AlarmService.ACTION_START_ALARM, alarmId)

        runOffMainThread {
            val rescheduled = synchronized(scheduleLock) {
                val alarm = db.getAlarmWithId(alarmId) ?: return@synchronized false
                if (alarm.isRecurring()) {
                    scheduleNextAlarmOnly(alarm)
                    refreshUpcomingAlarmLocked()
                    true
                } else {
                    false
                }
            }
            if (rescheduled) {
                notifyObservers()
            }
        }
    }

    /**
     * Silences the currently ringing alarm by stopping the alarm service.
     */
    fun silenceAlarm(alarmId: Int) {
        sendIntentToService(AlarmService.ACTION_STOP_ALARM, alarmId)
    }

    /**
     * Dismisses an alarm that is currently ringing or has just finished ringing.
     *
     * - Stops the alarm sound/vibration service.
     * - If the alarm is *not* repeating, it is cancelled in the system scheduler and then
     * disabled or deleted via [disableOrDeleteOneTimeAlarm].
     *
     * @param alarmId The ID of the alarm to dismiss.
     */
    fun stopAlarm(alarmId: Int) {
        sendIntentToService(AlarmService.ACTION_STOP_ALARM, alarmId)
        bus.post(AlarmEvent.Stopped(alarmId))

        runOffMainThread {
            synchronized(scheduleLock) {
                val alarm = db.getAlarmWithId(alarmId)

                // We don't reschedule alarms here.
                if (alarm != null && !alarm.isRecurring()) {
                    context.cancelAlarmClockOnly(alarm)
                    disableOrDeleteOneTimeAlarm(alarm)
                }
                refreshUpcomingAlarmLocked()
            }

            notifyObservers()
        }
    }

    /**
     * Snoozes an alarm that is currently ringing.
     *
     * - Stops the alarm sound/vibration service.
     * - Schedules the alarm to ring again after [snoozeMinutes] using [setupAlarmClockOnly]
     *   with a calculated future trigger time.
     *
     * @param alarmId The ID of the alarm to snooze.
     * @param snoozeMinutes The number of minutes from now until the alarm should ring again.
     */
    fun snoozeAlarm(alarmId: Int, snoozeMinutes: Int) {
        sendIntentToService(AlarmService.ACTION_STOP_ALARM, alarmId)
        bus.post(AlarmEvent.Stopped(alarmId))

        runOffMainThread {
            synchronized(scheduleLock) {
                val alarm = db.getAlarmWithId(alarmId)
                // Only one-time alarm snoozes are persisted in DB.
                if (alarm != null) {
                    val triggerTimeMillis = Calendar.getInstance()
                        .apply { add(Calendar.MINUTE, snoozeMinutes) }
                        .timeInMillis

                    if (!alarm.isRecurring()) db.snoozeOneTimeAlarm(alarmId, triggerTimeMillis)
                    context.setupAlarmClockOnly(alarm = alarm, triggerTimeMillis = triggerTimeMillis)
                    refreshUpcomingAlarmLocked(
                        skippedAlarmId = alarm.id,
                        replacement = ScheduledAlarm(alarm, triggerTimeMillis),
                    )
                }
            }

            notifyObservers()
        }
    }

    /**
     * Handles disabling or deleting a *one-time* (non-repeating) alarm based on `oneShot` property.
     * This is typically called after a one-time alarm has rung and been dismissed or stopped,
     * or when it's explicitly skipped.
     *
     * @param alarm The one-time alarm to disable or delete. Must not be repeating.
     */
    private fun disableOrDeleteOneTimeAlarm(alarm: Alarm) {
        require(!alarm.isRecurring()) {
            "Alarm ${alarm.id} is repeating but was passed to disableOrDeleteOneTimeAlarm()"
        }

        if (alarm.oneShot) {
            alarm.isEnabled = false
            db.deleteAlarms(arrayListOf(alarm))
        } else {
            db.updateAlarmEnabledState(alarm.id, false)
        }
    }

    private fun scheduleNextAlarmOnly(alarm: Alarm): Long? {
        val triggerTimeMillis = getTimeOfNextAlarm(alarm)?.timeInMillis ?: return null
        context.setupAlarmClockOnly(alarm = alarm, triggerTimeMillis = triggerTimeMillis)
        return triggerTimeMillis
    }

    private fun refreshUpcomingAlarmLocked(
        skippedAlarmId: Int? = null,
        replacement: ScheduledAlarm? = null,
    ) {
        val nowMillis = System.currentTimeMillis()
        val currentDayMinutes = getCurrentDayMinutes()
        val enabled = db.getEnabledAlarms()
        val scheduled = ArrayList<ScheduledAlarm>(enabled.size + 1)
        for (alarm in enabled) {
            val eligible = alarm.id != skippedAlarmId &&
                (alarm.isSnoozed() || !alarm.isToday() || alarm.timeInMinutes > currentDayMinutes)
            val trigger = if (eligible) getTimeOfNextAlarm(alarm)?.timeInMillis else null
            if (trigger != null && trigger > nowMillis) {
                scheduled.add(ScheduledAlarm(alarm, trigger))
            }
        }
        if (replacement != null && replacement.triggerTimeMillis > nowMillis) {
            scheduled.add(replacement)
        }
        val earliest = selectEarliestScheduledAlarm(scheduled)
        if (earliest != null) {
            context.setupUpcomingAlarm(earliest.alarm, earliest.triggerTimeMillis)
        } else {
            context.cancelUpcomingAlarm()
        }
    }

    private fun notifyObservers() {
        context.updateWidgets()
        bus.post(AlarmEvent.Refresh)
    }

    private fun sendIntentToService(action: String, alarmId: Int) {
        try {
            val serviceIntent = Intent(context, AlarmService::class.java).apply {
                this.action = action
                putExtra(ALARM_ID, alarmId)
            }

            when (action) {
                AlarmService.ACTION_START_ALARM -> context.startForegroundService(serviceIntent)
                AlarmService.ACTION_STOP_ALARM -> context.startService(serviceIntent)
                else -> throw IllegalArgumentException("Unknown action: $action")
            }
        } catch (e: Exception) {
            context.showErrorToast(e)
        }
    }

    companion object {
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
