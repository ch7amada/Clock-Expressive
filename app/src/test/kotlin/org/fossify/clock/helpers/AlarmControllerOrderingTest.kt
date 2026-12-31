package org.fossify.clock.helpers

import org.fossify.clock.models.Alarm
import org.fossify.clock.services.RingingState
import org.fossify.clock.services.mutableRinging
import org.fossify.commons.helpers.EVERY_DAY_BIT
import org.fossify.commons.helpers.FRIDAY_BIT
import org.fossify.commons.helpers.SATURDAY_BIT
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset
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
        private val scheduled = HashMap<Int, Long>()
        private var nextId = (initial.maxOfOrNull { it.id } ?: 0) + 1
        var onGetForReschedule: (() -> Unit)? = null
        val ops = CopyOnWriteArrayList<String>()

        init {
            initial.forEach { alarms[it.id] = it.copy() }
        }

        override fun getAlarms(): List<Alarm> = alarms.values.map { it.copy() }

        fun getAlarmWithId(id: Int): Alarm? = alarms[id]?.copy()

        override fun getAlarmToRing(id: Int) = getAlarmWithId(id)

        override fun getAlarmForReschedule(id: Int) = alarms[id]?.let(::candidate)

        private fun candidate(alarm: Alarm) = DBHelper.RescheduleCandidate(
            alarm = alarm.copy(),
            wasEnabledInDb = alarm.isEnabled,
            scheduledFor = scheduled[alarm.id] ?: UNKNOWN_SCHEDULE,
        )

        override fun setScheduled(rings: Map<Int, Long>) = scheduled.putAll(rings)

        override fun setRang(id: Int, at: Long, endsSnooze: Boolean) = update(id) {
            it.copy(rangAt = at, snoozedUntil = if (endsSnooze) 0 else it.snoozedUntil)
        }

        override fun getEnabledAlarms(): List<Alarm> =
            alarms.values.filter { it.isEnabled }.map { it.copy() }

        override fun getAlarmsForReschedule(): List<DBHelper.RescheduleCandidate> {
            onGetForReschedule?.invoke()
            return alarms.values
                .map(::candidate)
                .filter { it.alarm.isEnabled || it.alarm.snoozedUntil > 0L || it.scheduledFor != NOT_SCHEDULED }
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
            scheduled.remove(alarm.id)
            ops.add("update:${alarm.id}:${alarm.isEnabled}")
            return alarm.id
        }

        override fun saveAlarms(alarms: List<Alarm>): List<Int> {
            ops.add("transaction")
            return alarms.map(::saveAlarm)
        }

        override fun restoreAlarms(alarms: List<Alarm>): List<Int> = alarms.map {
            if (it.id in this.alarms) return@map saveAlarm(it.copy(id = 0))
            this.alarms[it.id] = it.copy()
            scheduled.remove(it.id)
            it.id
        }

        override fun updateAlarms(alarms: List<Alarm>): Boolean {
            alarms.forEach(::saveAlarm)
            return true
        }

        override fun setSnooze(id: Int, until: Long) =
            update(id) { it.copy(isEnabled = it.isEnabled || until > 0, snoozedUntil = until) }

        override fun setSkippedDay(id: Int, epochDay: Long) = update(id) { it.copy(skippedDay = epochDay) }

        private fun update(id: Int, change: (Alarm) -> Alarm): Boolean {
            alarms[id] = change(alarms[id] ?: return false)
            scheduled.remove(id)
            return true
        }

        override fun deleteAlarms(alarms: List<Alarm>): Boolean {
            alarms.forEach { this.alarms.remove(it.id) }
            ops.add("delete:${alarms.joinToString(",") { it.id.toString() }}")
            return true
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
        val widgetUpdates = AtomicInteger(0)
        val uiRefreshes = AtomicInteger(0)
        val events = CopyOnWriteArrayList<String>()
        var onSchedule: (() -> Unit)? = null

        override fun getHeld(rings: List<ScheduledAlarm>) =
            rings.map { it.alarm.id }.filter { it in scheduledAlarms }.toSet()

        override fun scheduleAlarmClocks(alarms: List<ScheduledAlarm>): Set<Int> {
            onSchedule?.invoke()
            alarms.forEach { scheduled ->
                scheduledAlarms[scheduled.alarm.id] = scheduled.triggerTimeMillis
                events.add("schedule:${scheduled.alarm.id}:${scheduled.triggerTimeMillis}")
            }
            return emptySet()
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

        override fun notifyObservers(updateWidgets: Boolean, refreshUi: Boolean) {
            if (updateWidgets) widgetUpdates.incrementAndGet()
            if (refreshUi) {
                uiRefreshes.incrementAndGet()
                events.add("refreshUi")
            }
        }

        override fun showRemainingTimeToast(toastRequest: Int, remainingMillis: Long) = Unit

        override fun sendServiceAction(action: String, alarmId: Int) {
            events.add("${action.substringAfterLast('.')}:$alarmId")
        }

        override fun isRinging(alarmId: Int) = false

        override fun postMissedNotification(alarm: Alarm) = Unit

        override fun postToMain(action: () -> Unit) = action()
    }

    private fun newController(
        store: FakeAlarmStore,
        scheduler: FakeSchedulerGateway,
        nowMillis: () -> Long,
    ): Pair<AlarmController, ExecutorService> {
        val executor = newSerialExecutor("AlarmController")
        executorsToClose.add(executor)
        val controller = AlarmController(
            store = store,
            scheduler = scheduler,
            executor = executor,
            isMainThread = { true },
            env = AlarmClockEnv(
                nowMillis = nowMillis,
                zone = { ZoneOffset.UTC },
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
        val now = MIDNIGHT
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
        )

        controller.rescheduleEnabledAlarmsAsync(notifyUiIfUnchanged = false)
        assertTrue(rescheduleStarted.await(5, TimeUnit.SECONDS))

        // While reschedule holds the serial executor + lock, user rapidly toggles alarm #7 OFF then ON.
        controller.setAlarmEnabled(alarmId = 7, enabled = false, showToasts = false)
        controller.setAlarmEnabled(alarmId = 7, enabled = true, showToasts = true)

        allowRescheduleToFinish.countDown()
        awaitIdle(executor)

        assertTrue(store.getAlarmWithId(7)!!.isEnabled)
        assertEquals(now + 427 * 60_000L, scheduler.scheduledAlarms[7])
        assertEquals(listOf("update:7:false", "update:7:true"), store.ops)
    }

    @Test
    fun `rapid toggling sequence ends matching final user action`() {
        val now = MIDNIGHT
        val store = FakeAlarmStore(listOf(sampleAlarm(id = 1, timeInMinutes = 500, isEnabled = true)))
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = { now },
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
        val now = MIDNIGHT
        val store = FakeAlarmStore()
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = { now },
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
        val now = MIDNIGHT
        val existing = sampleAlarm(id = 1, timeInMinutes = 420, days = EVERY_DAY_BIT, isEnabled = false)
        val store = FakeAlarmStore(listOf(existing))
        val scheduler = FakeSchedulerGateway()
        val (controller, _) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = { now },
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
    fun `an alarm that rings during a large import does not wait for all of it`() {
        val clock = AtomicLong(MIDNIGHT)
        val store = FakeAlarmStore(listOf(sampleAlarm(id = 1, timeInMinutes = 1)))
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(store, scheduler, clock::get)
        controller.rescheduleEnabledAlarms()
        scheduler.events.clear()

        scheduler.onSchedule = {
            scheduler.onSchedule = null
            clock.set(MIDNIGHT + 60_000L)
            controller.onAlarmTriggered(1)
        }
        val count = controller.importAlarms((2..401).map { sampleAlarm(id = it, timeInMinutes = it) })
        repeat(400 / SCHEDULE_STEP + 1) { awaitIdle(executor) } // each step asks for the next one

        assertEquals(400, count)
        assertEquals("transaction", store.ops.first())
        assertEquals(1, store.ops.count { it == "transaction" })
        assertEquals((1..401).toSet(), scheduler.scheduledAlarms.keys)
        // The import tells about its end first, then the ring.
        val end = scheduler.events.withIndex().filter { it.value == "refreshUi" }[1].index
        val scheduledBefore = scheduler.events.take(end).count { it.startsWith("schedule:") }
        assertEquals("only what had begun and a step of its own", 2 * SCHEDULE_STEP, scheduledBefore)
    }

    @Test
    fun `undoing a deletion schedules only the restored alarms and refreshes once`() {
        val alarms = (1..20).map { sampleAlarm(id = it, timeInMinutes = 400 + it) }
        val store = FakeAlarmStore(alarms)
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(store, scheduler) { MIDNIGHT }
        controller.rescheduleEnabledAlarms()
        controller.deleteAlarms(alarms.takeLast(2))
        awaitIdle(executor)
        scheduler.events.clear()

        controller.restoreAlarms(alarms.takeLast(2), deletedAt = MIDNIGHT) { scheduler.events.add("result:$it") }
        awaitIdle(executor)
        assertEquals(
            listOf(
                "schedule:19:${MIDNIGHT + 419 * 60_000L}",
                "schedule:20:${MIDNIGHT + 420 * 60_000L}",
                "refreshUi",
                "result:[19, 20]",
            ),
            scheduler.events,
        )
    }

    @Test
    fun `an imported alarm is on if the backup has it on and never comes twice`() {
        val on = sampleAlarm(id = 0, label = "Same")
        val off = on.copy(isEnabled = false)
        listOf(listOf(on, off), listOf(off, on)).forEach { backup ->
            val store = FakeAlarmStore()
            val scheduler = FakeSchedulerGateway()
            val (controller, executor) = newController(store, scheduler) { MIDNIGHT }
            assertEquals(1, controller.importAlarms(backup))
            assertEquals(listOf(on.copy(id = 1)), store.getAlarms())
            assertEquals(setOf(1), scheduler.scheduledAlarms.keys)
            assertEquals(0, controller.importAlarms(backup))

            controller.setAlarmEnabled(1, enabled = false)
            awaitIdle(executor)
            assertEquals(0, controller.importAlarms(listOf(off)))
            assertEquals(1, controller.importAlarms(backup))
            assertEquals(listOf(on.copy(id = 1)), store.getAlarms())
            assertEquals(setOf(1), scheduler.scheduledAlarms.keys)
        }
    }

    @Test
    fun `importing does not turn on a second alarm if an equal one is on`() {
        val on = sampleAlarm(id = 2)
        val store = FakeAlarmStore(listOf(on.copy(id = 1, isEnabled = false), on))
        val (controller, _) = newController(store, FakeSchedulerGateway()) { MIDNIGHT }
        assertEquals(0, controller.importAlarms(listOf(on, on.copy(isEnabled = false))))
        assertEquals(listOf(false, true), store.getAlarms().map { it.isEnabled })
    }

    @Test
    fun `skipped alarm does not reappear as upcoming when an earlier alarm fires`() {
        // Timeline: 06:52 now, A at 06:55 (415), B at 07:00 (420), C at 08:00 (480)
        val dayStart = MIDNIGHT
        val dayMillis = 24 * 60 * 60_000L
        val clock = AtomicLong(dayStart + 412 * 60_000L) // 06:52

        val alarmA = sampleAlarm(id = 1, timeInMinutes = 415, days = FRIDAY_BIT or SATURDAY_BIT, isEnabled = true)
        val alarmB = sampleAlarm(id = 2, timeInMinutes = 420, days = FRIDAY_BIT or SATURDAY_BIT, isEnabled = true)
        val alarmC = sampleAlarm(id = 3, timeInMinutes = 480, days = FRIDAY_BIT or SATURDAY_BIT, isEnabled = true)

        val store = FakeAlarmStore(listOf(alarmA, alarmB, alarmC))
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = clock::get,
        )

        // User skips B (07:00) in advance at 06:52 -> B is moved to tomorrow 07:00.
        controller.skipNextOccurrence(alarmB.id)
        awaitIdle(executor)

        assertEquals(dayStart + dayMillis + 420 * 60_000L, scheduler.scheduledAlarms[alarmB.id])
        assertEquals(alarmA.id to dayStart + 415 * 60_000L, scheduler.upcomingAlarm)

        // At 06:55, alarm A fires -> A moves to tomorrow 06:55; upcoming must be C (08:00), NOT skipped B (07:00).
        clock.set(dayStart + 415 * 60_000L)
        controller.onAlarmTriggered(alarmA.id)
        awaitIdle(executor)

        assertEquals(alarmC.id to dayStart + 480 * 60_000L, scheduler.upcomingAlarm)
        assertEquals(dayStart + 480 * 60_000L, controller.getNextScheduledAlarm()?.triggerTimeMillis)
    }

    @Test
    fun `snoozed recurring alarm stays in upcoming selection and unrelated toggle avoids reposting upcoming`() {
        val now = MIDNIGHT
        val alarmA = sampleAlarm(id = 1, timeInMinutes = 420, days = EVERY_DAY_BIT, isEnabled = true)
        val alarmB = sampleAlarm(id = 2, timeInMinutes = 600, days = EVERY_DAY_BIT, isEnabled = false)
        val store = FakeAlarmStore(listOf(alarmA, alarmB))
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = { now },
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
        assertEquals(snoozeTime, controller.getNextScheduledAlarm()?.triggerTimeMillis)
    }

    @Test
    fun `skipNextOccurrence on disabled recurring alarm does not reschedule it`() {
        val now = MIDNIGHT
        val disabled = sampleAlarm(id = 1, timeInMinutes = 420, days = EVERY_DAY_BIT, isEnabled = false)
        val store = FakeAlarmStore(listOf(disabled))
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = { now },
        )

        controller.skipNextOccurrence(disabled.id)
        awaitIdle(executor)

        assertNull(scheduler.scheduledAlarms[disabled.id])
        assertNull(scheduler.upcomingAlarm)
    }

    @Test
    fun `toggling one-shot alarm off deletes it and cancels schedule`() {
        val now = MIDNIGHT
        val oneShot = sampleAlarm(id = 5, timeInMinutes = 500, days = TODAY_BIT, isEnabled = true, oneShot = true)
        val store = FakeAlarmStore(listOf(oneShot))
        val scheduler = FakeSchedulerGateway()
        val (controller, executor) = newController(
            store = store,
            scheduler = scheduler,
            nowMillis = { now },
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
        val (controller, executor) = newController(FakeAlarmStore(alarms), scheduler) { 1L }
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

    private companion object {
        const val MIDNIGHT = 1_799_971_200_000L // Friday 15 January 2027 in UTC
    }
}
