package org.fossify.clock.helpers

import org.fossify.clock.models.Alarm
import org.fossify.clock.services.RingingState
import org.fossify.clock.services.mutableRinging
import org.fossify.commons.helpers.EVERY_DAY_BIT
import org.fossify.commons.helpers.MONDAY_BIT
import org.fossify.commons.helpers.TUESDAY_BIT
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class AlarmControllerOrderingTest {

    private val executorsToClose = mutableListOf<ExecutorService>()

    @After
    fun tearDown() {
        executorsToClose.forEach { it.shutdownNow() }
        mutableRinging.value = RingingState()
    }

    private fun sampleAlarm(
        id: Int,
        timeInMinutes: Int = 420,
        days: Int = EVERY_DAY_BIT,
        isEnabled: Boolean = true,
        oneShot: Boolean = false,
        snoozedUntil: Long = 0L,
        label: String = "Alarm $id",
    ) = Alarm(
        id = id,
        timeInMinutes = timeInMinutes,
        days = days,
        isEnabled = isEnabled,
        vibrate = false,
        soundTitle = "Default",
        soundUri = "silent",
        label = label,
        oneShot = oneShot,
        snoozedUntil = snoozedUntil,
    )

    private class FakeAlarmStore(initial: List<Alarm> = emptyList()) : AlarmStore {
        private val alarms = LinkedHashMap<Int, Alarm>()
        private var nextId = (initial.maxOfOrNull { it.id } ?: 0) + 1
        var onGetForReschedule: (() -> Unit)? = null
        val ops = CopyOnWriteArrayList<String>()

        init {
            initial.forEach { alarms[it.id] = it.copy() }
        }

        override fun getAlarms(): List<Alarm> = alarms.values.map { it.copy() }

        override fun getAlarmWithId(id: Int): Alarm? = alarms[id]?.copy()

        override fun getEnabledAlarms(): List<Alarm> =
            alarms.values.filter { it.isEnabled }.map { it.copy() }

        override fun getAlarmsForReschedule(): List<DBHelper.RescheduleCandidate> {
            onGetForReschedule?.invoke()
            return alarms.values
                .filter { it.isEnabled || it.snoozedUntil > 0L }
                .map { DBHelper.RescheduleCandidate(it.copy(), it.isEnabled, it.snoozedUntil > 0L) }
        }

        override fun saveAlarm(alarm: Alarm): Int {
            if (alarm.id <= 0) {
                val id = nextId++
                val stored = alarm.copy(id = id)
                alarms[id] = stored
                ops.add("insert:$id:${stored.isEnabled}")
                return id
            }
            if (!alarms.containsKey(alarm.id)) return -1
            alarms[alarm.id] = alarm.copy()
            ops.add("update:${alarm.id}:${alarm.isEnabled}")
            return alarm.id
        }

        override fun updateAlarmEnabledState(id: Int, isEnabled: Boolean): Boolean {
            val existing = alarms[id] ?: return false
            val updated = existing.copy(
                isEnabled = isEnabled,
                snoozedUntil = if (!isEnabled) 0L else existing.snoozedUntil,
            )
            alarms[id] = updated
            ops.add("toggle:$id:$isEnabled")
            return true
        }

        override fun snoozeOneTimeAlarm(id: Int, snoozedUntil: Long) {
            val existing = alarms[id] ?: return
            alarms[id] = existing.copy(isEnabled = true, snoozedUntil = snoozedUntil)
            ops.add("snooze:$id:$snoozedUntil")
        }

        override fun disableAlarms(ids: Collection<Int>): Int {
            var count = 0
            ids.forEach { id ->
                val existing = alarms[id]
                if (existing != null) {
                    alarms[id] = existing.copy(isEnabled = false, snoozedUntil = 0L)
                    count++
                }
            }
            ops.add("disable:${ids.joinToString(",")}")
            return count
        }

        override fun deleteAlarms(alarms: List<Alarm>) {
            alarms.forEach { this.alarms.remove(it.id) }
            ops.add("delete:${alarms.joinToString(",") { it.id.toString() }}")
        }

        override fun replaceSoundUri(deletedUri: String, defaultTitle: String, defaultUri: String) {
            alarms.values.filter { it.soundUri == deletedUri }.forEach { existing ->
                alarms[existing.id] = existing.copy(soundTitle = defaultTitle, soundUri = defaultUri)
            }
        }
    }

    private class FakeSchedulerGateway : AlarmSchedulerGateway {
        val scheduledAlarms = LinkedHashMap<Int, Long>()
        var upcomingAlarm: Pair<Int, Long>? = null
        val upcomingCalls = CopyOnWriteArrayList<Pair<Int, Long>>()
        val hiddenNotifications = AtomicInteger(0)
        val widgetUpdates = AtomicInteger(0)
        val uiRefreshes = AtomicInteger(0)
        val events = CopyOnWriteArrayList<String>()

        override fun scheduleAlarmClocks(alarms: List<ScheduledAlarm>) {
            alarms.forEach { scheduled ->
                scheduledAlarms[scheduled.alarm.id] = scheduled.triggerTimeMillis
                events.add("schedule:${scheduled.alarm.id}:${scheduled.triggerTimeMillis}")
            }
        }

        override fun cancelAlarmClock(alarm: Alarm) {
            scheduledAlarms.remove(alarm.id)
            events.add("cancel:${alarm.id}")
        }

        override fun scheduleUpcomingAlarm(alarm: Alarm, triggerTimeMillis: Long) {
            upcomingAlarm = alarm.id to triggerTimeMillis
            upcomingCalls.add(alarm.id to triggerTimeMillis)
            events.add("upcoming:${alarm.id}:$triggerTimeMillis")
        }

        override fun cancelUpcomingAlarm() {
            upcomingAlarm = null
            events.add("cancelUpcoming")
        }

        override fun hideUpcomingNotification() {
            hiddenNotifications.incrementAndGet()
            events.add("hideUpcoming")
        }

        override fun notifyObservers(updateWidgets: Boolean, refreshUi: Boolean) {
            if (updateWidgets) widgetUpdates.incrementAndGet()
            if (refreshUi) uiRefreshes.incrementAndGet()
        }

        override fun showRemainingTimeToast(toastRequest: Int, remainingMillis: Long) = Unit

        override fun sendServiceAction(action: String, alarmId: Int) {
            events.add("${action.substringAfterLast('.')}:$alarmId")
        }

        override fun postToMain(action: () -> Unit) = action()
    }

    private fun newController(
        store: FakeAlarmStore,
        scheduler: FakeSchedulerGateway,
        nowMillis: () -> Long,
        currentDayMinutes: () -> Int = { 410 },
        todayBit: () -> Int = { MONDAY_BIT },
        nextTrigger: (Alarm) -> Long?,
    ): Pair<AlarmController, ExecutorService> {
        val executor = AlarmController.createSerialExecutor()
        executorsToClose.add(executor)
        val controller = AlarmController(
            store = store,
            scheduler = scheduler,
            executor = executor,
            isMainThread = { true },
            env = AlarmClockEnv(
                nowMillis = nowMillis,
                currentDayMinutes = currentDayMinutes,
                todayBit = todayBit,
                nextTriggerTimeMillis = nextTrigger,
                updateNonRecurringDay = { alarm ->
                    alarm.snoozedUntil = 0L
                    if (!alarm.isRecurring()) {
                        alarm.days = if (alarm.timeInMinutes > currentDayMinutes()) TODAY_BIT else TOMORROW_BIT
                    }
                },
            ),
        )
        return controller to executor
    }

    private fun awaitIdle(executor: ExecutorService) {
        val latch = CountDownLatch(1)
        executor.execute { latch.countDown() }
        assertTrue("Executor did not drain in time", latch.await(5, TimeUnit.SECONDS))
    }

    @Test
    fun `quick OFF then ON queued behind 50-alarm launch reschedule ends ON and scheduled`() {
        val now = 1_800_000_000_000L
        val alarms = (1..50).map { id ->
            sampleAlarm(id = id, timeInMinutes = 420 + id, days = EVERY_DAY_BIT, isEnabled = true)
        }
        val store = FakeAlarmStore(alarms)
        val scheduler = FakeSchedulerGateway()

        val rescheduleStarted = CountDownLatch(1)
        val allowRescheduleToFinish = CountDownLatch(1)
        store.onGetForReschedule = {
            rescheduleStarted.countDown()
            assertTrue(allowRescheduleToFinish.await(5, TimeUnit.SECONDS))
        }

        val (controller, executor) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = { now },
            nextTrigger = { alarm -> now + alarm.timeInMinutes * 60_000L },
        )

        controller.rescheduleEnabledAlarmsAsync(notifyUiIfUnchanged = false, preserveOverrides = true)
        assertTrue(rescheduleStarted.await(5, TimeUnit.SECONDS))

        // While reschedule holds the serial executor + lock, user rapidly toggles alarm #7 OFF then ON.
        controller.setAlarmEnabled(alarmId = 7, enabled = false, showToasts = false)
        controller.setAlarmEnabled(alarmId = 7, enabled = true, showToasts = true)

        allowRescheduleToFinish.countDown()
        awaitIdle(executor)

        assertTrue(store.getAlarmWithId(7)!!.isEnabled)
        assertEquals(now + 427 * 60_000L, scheduler.scheduledAlarms[7])
        assertEquals(listOf("toggle:7:false", "toggle:7:true"), store.ops)
    }

    @Test
    fun `rapid toggling sequence ends matching final user action`() {
        val now = 1_800_000_000_000L
        val store = FakeAlarmStore(listOf(sampleAlarm(id = 1, timeInMinutes = 500, isEnabled = true)))
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = { now },
            nextTrigger = { alarm -> now + alarm.timeInMinutes * 60_000L },
        )

        controller.setAlarmEnabled(1, false)
        controller.setAlarmEnabled(1, true)
        controller.setAlarmEnabled(1, false)
        awaitIdle(executor)

        assertFalse(store.getAlarmWithId(1)!!.isEnabled)
        assertNull(scheduler.scheduledAlarms[1])
        assertNull(scheduler.upcomingAlarm)

        controller.setAlarmEnabled(1, true)
        controller.setAlarmEnabled(1, false)
        controller.setAlarmEnabled(1, true)
        awaitIdle(executor)

        assertTrue(store.getAlarmWithId(1)!!.isEnabled)
        assertEquals(now + 500 * 60_000L, scheduler.scheduledAlarms[1])
        assertEquals(1 to now + 500 * 60_000L, scheduler.upcomingAlarm)
    }

    @Test
    fun `saveAlarm writes DB re-reads and schedules or cancels atomically`() {
        val now = 1_800_000_000_000L
        val store = FakeAlarmStore()
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = { now },
            nextTrigger = { alarm -> now + alarm.timeInMinutes * 60_000L },
        )

        var createdId = -1
        val newAlarm = sampleAlarm(id = 0, timeInMinutes = 480, isEnabled = true)
        controller.saveAlarm(newAlarm, showToasts = true) { createdId = it }
        awaitIdle(executor)

        assertTrue(createdId > 0)
        assertTrue(store.getAlarmWithId(createdId)!!.isEnabled)
        assertEquals(now + 480 * 60_000L, scheduler.scheduledAlarms[createdId])
        assertEquals(createdId to now + 480 * 60_000L, scheduler.upcomingAlarm)

        // Updating to disabled cancels both AlarmManager entry and upcoming notification.
        val disabled = store.getAlarmWithId(createdId)!!.copy(isEnabled = false)
        controller.saveAlarm(disabled, showToasts = false)
        awaitIdle(executor)

        assertFalse(store.getAlarmWithId(createdId)!!.isEnabled)
        assertNull(scheduler.scheduledAlarms[createdId])
        assertNull(scheduler.upcomingAlarm)
    }

    @Test
    fun `importAlarms deduplicates and schedules enabled imported alarms immediately`() {
        val now = 1_800_000_000_000L
        val existing = sampleAlarm(id = 1, timeInMinutes = 420, days = EVERY_DAY_BIT, isEnabled = false)
        val store = FakeAlarmStore(listOf(existing))
        val scheduler = FakeSchedulerGateway()
        val (controller, _) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = { now },
            nextTrigger = { alarm -> now + alarm.timeInMinutes * 60_000L },
        )

        val importedCount = controller.importAlarms(
            listOf(
                existing.copy(id = 99), // duplicate of existing
                sampleAlarm(id = 100, timeInMinutes = 450, days = EVERY_DAY_BIT, isEnabled = true, label = "Work"),
                sampleAlarm(id = 101, timeInMinutes = 460, days = EVERY_DAY_BIT, isEnabled = false, label = "Off"),
            ),
        )

        assertEquals(2, importedCount)
        assertEquals(3, store.getAlarms().size)
        val enabledImported = store.getAlarms().first { it.label == "Work" }
        val disabledImported = store.getAlarms().first { it.label == "Off" }
        assertEquals(now + 450 * 60_000L, scheduler.scheduledAlarms[enabledImported.id])
        assertNull(scheduler.scheduledAlarms[disabledImported.id])
        assertEquals(enabledImported.id to now + 450 * 60_000L, scheduler.upcomingAlarm)
        assertEquals(1, scheduler.widgetUpdates.get())
        assertEquals(1, scheduler.uiRefreshes.get())
    }

    @Test
    fun `skipped alarm does not reappear as upcoming when an earlier alarm fires`() {
        // Timeline: 06:52 now, A at 06:55 (415), B at 07:00 (420), C at 08:00 (480)
        val dayStart = 1_800_000_000_000L
        val dayMillis = 24 * 60 * 60_000L
        val clock = AtomicLong(dayStart + 412 * 60_000L) // 06:52
        val dayMinutes = AtomicInteger(412)

        val alarmA = sampleAlarm(id = 1, timeInMinutes = 415, days = MONDAY_BIT or TUESDAY_BIT, isEnabled = true)
        val alarmB = sampleAlarm(id = 2, timeInMinutes = 420, days = MONDAY_BIT or TUESDAY_BIT, isEnabled = true)
        val alarmC = sampleAlarm(id = 3, timeInMinutes = 480, days = MONDAY_BIT or TUESDAY_BIT, isEnabled = true)

        val store = FakeAlarmStore(listOf(alarmA, alarmB, alarmC))
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = clock::get,
            currentDayMinutes = dayMinutes::get,
            todayBit = { MONDAY_BIT },
            nextTrigger = { alarm ->
                val todayTrigger = dayStart + alarm.timeInMinutes * 60_000L
                val includesToday = (alarm.days and MONDAY_BIT) != 0
                if (includesToday && todayTrigger > clock.get()) {
                    todayTrigger
                } else {
                    dayStart + dayMillis + alarm.timeInMinutes * 60_000L
                }
            },
        )

        // User skips B (07:00) in advance at 06:52 -> B is moved to tomorrow 07:00.
        controller.skipNextOccurrence(alarmB.id)
        awaitIdle(executor)

        assertEquals(dayStart + dayMillis + 420 * 60_000L, scheduler.scheduledAlarms[alarmB.id])
        assertEquals(alarmA.id to dayStart + 415 * 60_000L, scheduler.upcomingAlarm)

        // At 06:55, alarm A fires -> A moves to tomorrow 06:55; upcoming must be C (08:00), NOT skipped B (07:00).
        clock.set(dayStart + 415 * 60_000L)
        dayMinutes.set(415)
        controller.onAlarmTriggered(alarmA.id)
        awaitIdle(executor)

        assertEquals(alarmC.id to dayStart + 480 * 60_000L, scheduler.upcomingAlarm)
        assertEquals(dayStart + 480 * 60_000L, controller.getNextScheduledTriggerMillis())
    }

    @Test
    fun `snoozed recurring alarm stays in upcoming selection and unrelated toggle avoids reposting upcoming`() {
        val now = 1_800_000_000_000L
        val alarmA = sampleAlarm(id = 1, timeInMinutes = 420, days = EVERY_DAY_BIT, isEnabled = true)
        val alarmB = sampleAlarm(id = 2, timeInMinutes = 600, days = EVERY_DAY_BIT, isEnabled = false)
        val store = FakeAlarmStore(listOf(alarmA, alarmB))
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = { now },
            nextTrigger = { alarm -> now + alarm.timeInMinutes * 60_000L },
        )

        // Snooze recurring alarm A for 10 minutes.
        controller.snoozeAlarm(alarmA.id, snoozeMinutes = 10)
        awaitIdle(executor)

        val snoozeTime = now + 10 * 60_000L
        assertEquals(alarmA.id to snoozeTime, scheduler.upcomingAlarm)
        assertEquals(1, scheduler.upcomingCalls.size)

        // Toggling unrelated alarm B (much later) keeps A's snooze AND does NOT re-call scheduleUpcomingAlarm.
        controller.setAlarmEnabled(alarmB.id, enabled = true, showToasts = false)
        awaitIdle(executor)

        assertEquals(alarmA.id to snoozeTime, scheduler.upcomingAlarm)
        assertEquals(1, scheduler.upcomingCalls.size)
        assertEquals(snoozeTime, controller.getNextScheduledTriggerMillis())
    }

    @Test
    fun `skipNextOccurrence on disabled recurring alarm does not reschedule it`() {
        val now = 1_800_000_000_000L
        val disabled = sampleAlarm(id = 1, timeInMinutes = 420, days = EVERY_DAY_BIT, isEnabled = false)
        val store = FakeAlarmStore(listOf(disabled))
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = { now },
            nextTrigger = { alarm -> now + alarm.timeInMinutes * 60_000L },
        )

        controller.skipNextOccurrence(disabled.id)
        awaitIdle(executor)

        assertNull(scheduler.scheduledAlarms[disabled.id])
        assertNull(scheduler.upcomingAlarm)
    }

    @Test
    fun `toggling one-shot alarm off deletes it and cancels schedule`() {
        val now = 1_800_000_000_000L
        val oneShot = sampleAlarm(id = 5, timeInMinutes = 500, days = TODAY_BIT, isEnabled = true, oneShot = true)
        val store = FakeAlarmStore(listOf(oneShot))
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = { now },
            nextTrigger = { alarm -> now + alarm.timeInMinutes * 60_000L },
        )

        controller.setAlarmEnabled(5, enabled = false, showToasts = false)
        awaitIdle(executor)

        assertNull(store.getAlarmWithId(5))
        assertNull(scheduler.scheduledAlarms[5])
        assertNull(scheduler.upcomingAlarm)
    }

    @Test
    fun `switching off or deleting an alarm stops it if it rings`() {
        val alarms = (1..3).map { sampleAlarm(id = it) }
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(FakeAlarmStore(alarms), scheduler, { 1L }) { 2L }
        fun stops() = scheduler.events.filter { it.startsWith("STOP_ALARM") }

        mutableRinging.value = RingingState().start(alarms[0]).start(alarms[1])
        controller.setAlarmEnabled(1, enabled = true)
        controller.deleteAlarms(listOf(alarms[2]))
        awaitIdle(executor)
        assertEquals(emptyList<String>(), stops())

        controller.setAlarmEnabled(1, enabled = false)
        controller.deleteAlarms(listOf(alarms[1]))
        awaitIdle(executor)
        assertEquals(listOf("STOP_ALARM:1", "STOP_ALARM:2"), stops())
    }
}
