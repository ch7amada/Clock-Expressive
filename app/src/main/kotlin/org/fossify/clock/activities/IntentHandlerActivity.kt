package org.fossify.clock.activities

import android.content.Intent
import android.database.sqlite.SQLiteException
import android.os.Bundle
import android.provider.AlarmClock
import androidx.core.os.BundleCompat
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import org.fossify.clock.R
import org.fossify.clock.dialogs.EditAlarmDialog
import org.fossify.clock.dialogs.EditTimerDialog
import org.fossify.clock.dialogs.SelectAlarmDialog
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.createNewAlarm
import org.fossify.clock.extensions.createNewTimer
import org.fossify.clock.extensions.dbHelper
import org.fossify.clock.extensions.secondsToMillis
import org.fossify.clock.extensions.timerHelper
import org.fossify.clock.helpers.AlarmsToDismiss
import org.fossify.clock.helpers.DEFAULT_ALARM_MINUTES
import org.fossify.clock.helpers.INVALID_TIMER_ID
import org.fossify.clock.helpers.PICK_AUDIO_FILE_INTENT_ID
import org.fossify.clock.helpers.RequestExtras
import org.fossify.clock.helpers.findAlarmsToDismiss
import org.fossify.clock.helpers.findSameAlarm
import org.fossify.clock.helpers.getNextRing
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.Timer
import org.fossify.clock.models.TimerState
import org.fossify.clock.services.AlarmService
import org.fossify.clock.ui.dialogs.showPermissionExplanation
import org.fossify.commons.extensions.getFilenameFromUri
import org.fossify.commons.extensions.openNotificationSettings
import org.fossify.commons.extensions.showErrorToast
import org.fossify.commons.extensions.storeNewYourAlarmSound
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.SILENT
import org.fossify.commons.helpers.ensureBackgroundThread
import org.fossify.commons.models.AlarmSound
import java.time.ZoneId
import org.fossify.commons.R as CommonsR

/**
 * Carries out the requests of voice assistants and other apps that are documented in [AlarmClock]. It closes when all
 * of them are done, so each one has to end with [done].
 */
class IntentHandlerActivity : SimpleActivity() {
    private val requests = ArrayList<Intent>()
    private val waitingForPermission = ArrayList<Pair<Intent, () -> Unit>>()

    /** Shows editors one after another. The first one is open. */
    private val editors = ArrayDeque<() -> Unit>()
    private var updateEditorSound: ((AlarmSound) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        val incoming = takeIntent()
        super.onCreate(savedInstanceState)
        when {
            savedInstanceState != null -> {
                val unfinished = BundleCompat.getParcelableArrayList(savedInstanceState, REQUESTS, Intent::class.java)
                if (unfinished.isNullOrEmpty()) finish() else unfinished.forEach(::handleRequest)
            }

            // Opened from the recent apps, which must not set another timer.
            incoming.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0 -> {
                startActivity(Intent(this, MainActivity::class.java))
                finish()
            }

            else -> handleRequest(incoming)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleRequest(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        // A copy, because closing the dialogs of this instance ends their requests.
        outState.putParcelableArrayList(REQUESTS, ArrayList(requests))
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        super.onActivityResult(requestCode, resultCode, resultData)
        if (requestCode == PICK_AUDIO_FILE_INTENT_ID && resultCode == RESULT_OK && resultData != null) {
            updateEditorSound?.invoke(storeNewYourAlarmSound(resultData))
        }
    }

    private fun handleRequest(incoming: Intent) {
        @Suppress("DEPRECATION") // the type is checked afterwards
        val extras = RequestExtras { key -> incoming.extras?.get(key) }
        // Kept while the app is in the background, for which the original could be too large.
        val request = Intent(incoming.action, incoming.data?.let { "$URI_SCHEME:${incoming.dataId}".toUri() })
            .putExtras(extras.toBundle())
        requests.add(request)
        when (request.action) {
            AlarmClock.ACTION_SET_ALARM -> setAlarm(request, extras)
            AlarmClock.ACTION_SET_TIMER -> setTimer(request, extras)
            AlarmClock.ACTION_DISMISS_ALARM -> dismissAlarms(request, extras)
            AlarmClock.ACTION_DISMISS_TIMER -> dismissTimers(request)
            AlarmClock.ACTION_SNOOZE_ALARM -> snoozeAlarm(request, extras)
            else -> done(request)
        }
    }

    private fun done(request: Intent) = runOnUiThread {
        requests.removeAll { it === request }
        // Dialogs also close when the activity is about to be recreated, which then opens them again.
        if (requests.isEmpty() && !isChangingConfigurations) finish()
    }

    /** Runs [block] with the database, which can be damaged or have no space left. */
    private fun inBackground(request: Intent, block: () -> Unit) = ensureBackgroundThread {
        try {
            block()
        } catch (e: SQLiteException) {
            showErrorToast(e)
            done(request)
        }
    }

    private fun setAlarm(request: Intent, extras: RequestExtras) = inBackground(request) {
        val sound = extras.ringtone?.let(::getSound)
        val hourMinutes = extras.hour?.let { it * HOUR_MINUTES } ?: DEFAULT_ALARM_MINUTES
        val alarm = createNewAlarm(hourMinutes + (extras.minutes ?: 0), extras.days).apply {
            isEnabled = true
            vibrate = extras.vibrate ?: true
            label = extras.message.orEmpty()
            sound?.let {
                soundTitle = it.title
                soundUri = it.uri
            }
        }

        if (extras.timeOfDay == null || !extras.skipUi) {
            // Neither a new alarm, which starts with the last settings, nor an existing one.
            alarm.id = -1
            runOnUiThread { openEditor(request, alarm) }
            return@inBackground
        }

        val same = findSameAlarm(dbHelper.getAlarms(), extras, sound?.uri, AlarmService.ringing.value.alarms)
        if (same != null) {
            alarmController.setAlarmEnabled(same.id, true) { updated -> finishSaving(request, updated) }
        } else {
            alarm.oneShot = !alarm.isRecurring()
            alarmController.saveAlarm(alarm) { id -> finishSaving(request, id != -1) }
        }
    }

    private fun finishSaving(request: Intent, saved: Boolean) {
        if (!saved) toast(CommonsR.string.unknown_error_occurred)
        done(request)
    }

    /** Null if [ringtone] cannot be played, the default sound is better than none. */
    private fun getSound(ringtone: String): AlarmSound? {
        if (ringtone == AlarmClock.VALUE_RINGTONE_SILENT) {
            return AlarmSound(0, getString(CommonsR.string.no_sound), SILENT)
        }
        return try {
            val uri = ringtone.toUri()
            contentResolver.openAssetFileDescriptor(uri, "r")!!.close()
            AlarmSound(0, getFilenameFromUri(uri).ifEmpty { getString(CommonsR.string.alarm) }, ringtone)
        } catch (@Suppress("SwallowedException", "TooGenericExceptionCaught") _: Exception) {
            null
        }
    }

    private fun showEditor(show: () -> Unit) {
        editors.add(show)
        if (editors.size == 1) show()
    }

    private fun onEditorClosed() {
        updateEditorSound = null
        editors.removeFirst()
        // Editors also close when the activity is destroyed.
        if (lifecycle.currentState != Lifecycle.State.DESTROYED) editors.firstOrNull()?.invoke()
    }

    private fun openEditor(request: Intent, alarm: Alarm) {
        if (isFinishing || isDestroyed) return
        showEditor {
            val editor = EditAlarmDialog(
                activity = this,
                alarm = alarm,
                onDismiss = {
                    onEditorClosed()
                    done(request)
                },
            ) {}
            updateEditorSound = editor::updateSelectedAlarmSound
        }
    }

    private fun setTimer(request: Intent, extras: RequestExtras) {
        val timer = createNewTimer().apply {
            extras.timerSeconds?.let { seconds = it }
            extras.message?.let { label = it }
        }

        if (extras.timerSeconds == null || !extras.skipUi) {
            openEditor(request, timer.copy(id = INVALID_TIMER_ID))
            return
        }

        withNotificationPermission(request) {
            timerHelper.findTimers(timer.seconds, timer.label) { timers ->
                val idle = timers.firstOrNull { it.state is TimerState.Idle }
                if (idle != null) {
                    startTimer(request, idle.id!!, timer.seconds)
                } else {
                    timer.oneShot = true
                    timerHelper.insertOrUpdateTimer(timer) { id ->
                        config.timerLastConfig = timer
                        startTimer(request, id.toInt(), timer.seconds)
                    }
                }
            }
        }
    }

    private fun openEditor(request: Intent, timer: Timer) = showEditor {
        var saved = false
        val editor = EditTimerDialog(
            activity = this,
            timer = timer,
            onDismiss = {
                onEditorClosed()
                if (!saved) done(request)
            },
        ) { id ->
            saved = true
            withNotificationPermission(request) { startTimer(request, id.toInt(), timer.seconds) }
        }
        updateEditorSound = editor::updateAlarmSound
    }

    private fun startTimer(request: Intent, id: Int, seconds: Int) {
        if (id != INVALID_TIMER_ID) timerHelper.startTimer(id, seconds.secondsToMillis)
        done(request)
    }

    /** A timer cannot ring without notifications. Requests that arrive while the user is asked share the answer. */
    private fun withNotificationPermission(request: Intent, start: () -> Unit) {
        waitingForPermission.add(request to start)
        if (waitingForPermission.size > 1) return

        fun answer(action: (Pair<Intent, () -> Unit>) -> Unit) {
            val waiting = waitingForPermission.toList()
            waitingForPermission.clear()
            waiting.forEach(action)
        }
        handleNotificationPermission { granted ->
            if (granted) {
                answer { (_, start) -> start() }
            } else {
                showPermissionExplanation(
                    activity = this,
                    textId = CommonsR.string.allow_notifications_reminders,
                    positiveActionCallback = {
                        openNotificationSettings()
                        answer { (_, start) -> start() }
                    },
                    negativeActionCallback = { answer { (request, _) -> done(request) } },
                )
            }
        }
    }

    private fun dismissAlarms(request: Intent, extras: RequestExtras) = inBackground(request) {
        val ringing = AlarmService.ringing.value
        val active = (ringing.alarms + dbHelper.getAlarms().filter { it.isEnabled }).distinctBy { it.id }
        val found = if (request.data != null) {
            AlarmsToDismiss(active.filter { it.id == request.dataId }, certain = true)
        } else {
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            val rings = active.filter { it.isEnabled }.associate { it.id to getNextRing(it, now, zone) }
            val next = rings.values.filterNotNull().minOrNull()
            val nextIds = rings.filterValues { it != null && it == next }.keys
            findAlarmsToDismiss(active, extras, ringing.alarms.firstOrNull(), nextIds)
        }

        fun dismiss(alarm: Alarm) {
            // It may have started to ring while the user was asked.
            if (AlarmService.ringing.value.alarms.any { it.id == alarm.id }) {
                alarmController.stopAlarm(alarm.id)
            } else {
                alarmController.skipNextOccurrence(alarm.id)
            }
        }
        when {
            found.alarms.isEmpty() -> toast(R.string.no_alarms_found)
            found.certain -> found.alarms.forEach(::dismiss)
            else -> {
                runOnUiThread {
                    if (isFinishing || isDestroyed) return@runOnUiThread
                    SelectAlarmDialog(this, found.alarms, R.string.select_alarm_to_dismiss) { picked ->
                        picked?.let(::dismiss)
                        done(request)
                    }
                }
                return@inBackground
            }
        }
        done(request)
    }

    private fun dismissTimers(request: Intent) = timerHelper.getTimers { timers ->
        timers.filter { if (request.data != null) it.id == request.dataId else it.state is TimerState.Finished }
            .forEach { timerHelper.resetTimer(it.id!!) }
        done(request)
    }

    private fun snoozeAlarm(request: Intent, extras: RequestExtras) {
        AlarmService.ringing.value.alarms.firstOrNull()?.let { alarm ->
            alarmController.snoozeAlarm(alarm.id, extras.snoozeMinutes ?: config.snoozeMinutes)
        }
        done(request)
    }

    private val Intent.dataId get() = data?.takeIf { it.scheme == URI_SCHEME }?.schemeSpecificPart?.toIntOrNull()

    private companion object {
        const val URI_SCHEME = "id"
        const val REQUESTS = "requests"
        const val HOUR_MINUTES = 60
    }
}
