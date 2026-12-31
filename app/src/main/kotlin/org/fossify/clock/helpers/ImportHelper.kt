package org.fossify.clock.helpers

import android.content.Context
import android.net.Uri
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.decodeFromStream
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.AlarmTimerBackup
import org.fossify.clock.models.Timer
import org.fossify.clock.models.TimerEvent
import org.fossify.clock.models.TimerState
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.helpers.EVERY_DAY_BIT
import org.greenrobot.eventbus.EventBus
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

class ImportHelper(
    private val context: Context,
    private val alarmController: AlarmController,
    private val timerHelper: TimerHelper,
) {

    enum class ImportResult {
        IMPORT_INCOMPLETE,
        IMPORT_FAIL,
        IMPORT_OK
    }

    fun importData(uri: Uri): ImportResult {
        return try {
            val backup = context.contentResolver.openInputStream(uri)?.use(::readBackup)
            when {
                backup == null || (backup.alarms.isEmpty() && backup.timers.isEmpty()) -> ImportResult.IMPORT_FAIL
                alarmController.importAlarms(backup.alarms) + insertTimers(backup.timers) > 0 -> ImportResult.IMPORT_OK
                else -> ImportResult.IMPORT_INCOMPLETE
            }
        } catch (e: Exception) {
            context.showErrorToast(e)
            ImportResult.IMPORT_FAIL
        }
    }

    /** Runs in the background, so the callbacks of [timerHelper] do not come later. */
    private fun insertTimers(timers: List<Timer>): Int {
        if (timers.isEmpty()) return 0
        val known = ArrayList<Timer>()
        timerHelper.getTimers(known::addAll)
        var insertedCount = 0
        timers.forEach { timer ->
            if (isTimerAlreadyInserted(timer, known)) return@forEach
            known += timer
            timerHelper.insertOrUpdateTimer(timer) { id ->
                if (id != -1L) insertedCount++
            }
        }
        if (insertedCount > 0) {
            EventBus.getDefault().post(TimerEvent.Refresh)
        }
        return insertedCount
    }

    private fun isTimerAlreadyInserted(timer: Timer, existingTimers: List<Timer>): Boolean {
        for (existingTimer in existingTimers) {
            if (timer.seconds == existingTimer.seconds &&
                timer.vibrate == existingTimer.vibrate &&
                timer.soundUri == existingTimer.soundUri &&
                timer.soundTitle == existingTimer.soundTitle &&
                timer.label == existingTimer.label &&
                timer.createdAt == existingTimer.createdAt
            ) {
                return true
            }
        }
        return false
    }
}

private const val MAX_BACKUP_BYTES = 5_000_000 // thousands of entries

private val backupJson = Json { ignoreUnknownKeys = true }

/** Reads the entries that make sense and leaves out all others, so that one of them does not cost the rest. */
internal fun readBackup(input: InputStream): AlarmTimerBackup {
    val root = readJson(input)
    return AlarmTimerBackup(
        alarms = root.entries<Alarm>("alarms").filter(::isValid).onEach(::updateNonRecurringAlarmDay),
        timers = root.entries<Timer>("timers").filter(::isValid).map(::withoutDeviceState),
    )
}

/** Any file can be picked, also one that is far too large or nested too deeply to be read. */
@OptIn(ExperimentalSerializationApi::class)
private fun readJson(input: InputStream): JsonObject = try {
    backupJson.decodeFromStream(LimitedInputStream(input))
} catch (e: VirtualMachineError) {
    throw IOException(e)
}

private class LimitedInputStream(input: InputStream) : FilterInputStream(input) {
    private var left = MAX_BACKUP_BYTES

    override fun read(): Int = super.read().also { if (it != -1) use(1) }

    override fun read(bytes: ByteArray, offset: Int, length: Int): Int = super.read(bytes, offset, length).also(::use)

    private fun use(count: Int) {
        left -= count
        if (left < 0) throw IOException("The file is too large")
    }
}

private inline fun <reified T> JsonObject.entries(key: String): List<T> =
    (this[key] as? JsonArray).orEmpty().mapNotNull {
        try {
            backupJson.decodeFromJsonElement<T>(it)
        } catch (@Suppress("SwallowedException") _: SerializationException) {
            null
        }
    }

private fun isValid(alarm: Alarm) = alarm.timeInMinutes in 0 until DAY_MINUTES &&
    alarm.days in TOMORROW_BIT..EVERY_DAY_BIT &&
    areTextsValid(alarm.label, alarm.soundTitle, alarm.soundUri)

private fun isValid(timer: Timer) = timer.seconds in 1..MAX_TIMER_SECONDS &&
    areTextsValid(timer.label, timer.soundTitle, timer.soundUri)

/** A row that is too long for the window of a database cursor would break every later query. */
private fun areTextsValid(vararg texts: String) = texts.all { it.length <= MAX_TEXT_LENGTH }

/** Ids and notification channels belong to the device of the backup, and an import should not start anything. */
private fun withoutDeviceState(timer: Timer): Timer {
    val state = when (val state = timer.state) {
        is TimerState.Running -> TimerState.Paused(state.duration, state.tick)
        else -> state
    }
    val canContinue = state is TimerState.Paused &&
        state.duration in 1..MAX_TIMER_SECONDS * 1000L &&
        state.tick in 1..state.duration
    return timer.copy(id = null, channelId = null, state = if (canContinue) state else TimerState.Idle)
}
