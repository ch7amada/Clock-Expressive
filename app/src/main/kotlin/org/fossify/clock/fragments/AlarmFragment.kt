package org.fossify.clock.fragments

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fossify.clock.R
import org.fossify.clock.activities.MainActivity
import org.fossify.clock.activities.SimpleActivity
import org.fossify.clock.dialogs.ChangeAlarmSortDialog
import org.fossify.clock.dialogs.EditAlarmDialog
import org.fossify.clock.extensions.alarmController
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.createNewAlarm
import org.fossify.clock.extensions.dbHelper
import org.fossify.clock.extensions.firstDayOrder
import org.fossify.clock.extensions.getFormattedTime
import org.fossify.clock.extensions.handleFullScreenNotificationsPermission
import org.fossify.clock.helpers.DEFAULT_ALARM_MINUTES
import org.fossify.clock.helpers.SORT_BY_ALARM_TIME
import org.fossify.clock.helpers.SORT_BY_DATE_AND_TIME
import org.fossify.clock.helpers.getTimeOfNextAlarm
import org.fossify.clock.helpers.updateNonRecurringAlarmDay
import org.fossify.clock.models.Alarm
import org.fossify.clock.models.AlarmEvent
import org.fossify.clock.ui.alarm.AlarmListItem
import org.fossify.clock.ui.alarm.AlarmScreen
import org.fossify.clock.ui.dialogs.showFirstAlarmWarning
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.commons.extensions.getSelectedDaysString
import org.fossify.commons.extensions.toast
import org.fossify.commons.helpers.EVERY_DAY_BIT
import org.fossify.commons.helpers.SORT_BY_CUSTOM
import org.fossify.commons.helpers.SORT_BY_DATE_CREATED
import org.fossify.commons.models.AlarmSound
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode
import java.util.Calendar
import org.fossify.commons.R as CommonsR

class AlarmFragment : Fragment() {
    private var alarms: List<Alarm> = emptyList()
    private var rows by mutableStateOf<List<AlarmListItem>?>(null)
    private var selectedIds by mutableStateOf(emptySet<Int>())
    private var alarmLoad: Job? = null
    private var reloadOnResume = false
    private var currentEditAlarmDialog: EditAlarmDialog? = null
    private val dateChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = setupAlarms()
    }
    private val selectionBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = clearSelection()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = ComposeView(requireContext()).apply {
        id = R.id.alarms_list
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            ClockTheme {
                AlarmScreen(
                    alarms = rows,
                    selectedIds = selectedIds,
                    onAdd = ::addAlarm,
                    onClick = ::onAlarmClick,
                    onLongClick = ::toggleSelection,
                    onToggle = ::toggleAlarm,
                    onMove = ::moveAlarm,
                    onDelete = ::deleteSelectedAlarms,
                    onClearSelection = ::clearSelection,
                )
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, selectionBackCallback)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EventBus.getDefault().register(this)
    }

    override fun onDestroy() {
        EventBus.getDefault().unregister(this)
        super.onDestroy()
    }

    override fun onDestroyView() {
        clearSelection()
        super.onDestroyView()
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(Intent.ACTION_DATE_CHANGED).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }
        ContextCompat.registerReceiver(
            requireContext(), dateChangeReceiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        reloadOnResume = false
        setupAlarms()
    }

    override fun onStop() {
        requireContext().unregisterReceiver(dateChangeReceiver)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (reloadOnResume) {
            reloadOnResume = false
            setupAlarms()
        }
    }

    override fun onPause() {
        reloadOnResume = true
        super.onPause()
    }

    fun showSortingDialog() {
        val activity = activity as? SimpleActivity ?: return
        ChangeAlarmSortDialog(activity) { setupAlarms() }
    }

    private fun setupAlarms() {
        val context = context ?: return
        val owner = viewLifecycleOwnerLiveData.value ?: return
        alarmLoad?.cancel()
        alarmLoad = owner.lifecycleScope.launch {
            val (sortedAlarms, builtRows) = withContext(Dispatchers.IO) {
                val loadedAlarms = context.dbHelper.getAlarms()
                val config = context.config
                val sorted = when (config.alarmSort) {
                    SORT_BY_ALARM_TIME -> loadedAlarms.sortedBy { it.timeInMinutes }
                    SORT_BY_DATE_CREATED -> loadedAlarms.sortedBy { it.id }
                    SORT_BY_DATE_AND_TIME -> loadedAlarms.sortedWith(
                        compareBy<Alarm> { context.firstDayOrder(it.days) }.thenBy { it.timeInMinutes },
                    )

                    SORT_BY_CUSTOM -> {
                        val order = config.alarmsCustomSorting.split(", ")
                            .mapNotNull(String::toIntOrNull)
                            .withIndex()
                            .associate { (index, id) -> id to index }
                        if (order.isEmpty()) {
                            loadedAlarms.sortedBy { it.id }
                        } else {
                            loadedAlarms.sortedBy { order[it.id] ?: Int.MAX_VALUE }
                        }
                    }

                    else -> loadedAlarms
                }
                sorted to buildAlarmRows(context, sorted)
            }
            this@AlarmFragment.alarms = sortedAlarms
            rows = builtRows
            clearSelection()
        }
    }

    private fun publishAlarms(alarms: List<Alarm>) {
        val context = context ?: return
        this.alarms = alarms
        rows = buildAlarmRows(context, alarms)
    }

    private fun buildAlarmRows(context: Context, alarms: List<Alarm>): List<AlarmListItem> {
        val now = Calendar.getInstance()
        val nextAlarmId = alarms.asSequence()
            .filter { it.isEnabled }
            .mapNotNull { alarm -> getTimeOfNextAlarm(alarm)?.let { alarm.id to it } }
            .filter { (_, occurrence) -> occurrence > now }
            .minWithOrNull(compareBy({ it.second }, { it.first }))
            ?.first
        val everyDayText = context.getString(CommonsR.string.every_day)
        val notScheduledText = context.getString(R.string.not_scheduled)
        val todayText = context.getString(CommonsR.string.today)
        val tomorrowText = context.getString(CommonsR.string.tomorrow)
        return alarms.map { alarm ->
            val days = when {
                alarm.days == EVERY_DAY_BIT -> everyDayText
                alarm.isRecurring() -> context.getSelectedDaysString(alarm.days)
                !alarm.isEnabled -> notScheduledText
                alarm.isToday() -> todayText
                else -> tomorrowText
            }
            AlarmListItem(
                id = alarm.id,
                time = context.getFormattedTime(
                    alarm.timeInMinutes * SECONDS_PER_MINUTE,
                    showSeconds = false,
                    makeAmPmSmaller = false,
                ).toString(),
                days = days,
                label = alarm.label,
                enabled = alarm.isEnabled,
                isNext = alarm.id == nextAlarmId,
            )
        }
    }

    private fun addAlarm() {
        val newAlarm = requireContext().createNewAlarm(DEFAULT_ALARM_MINUTES, 0).apply {
            isEnabled = true
        }
        openEditAlarm(newAlarm)
    }

    private fun onAlarmClick(id: Int) {
        if (selectedIds.isNotEmpty()) {
            toggleSelection(id)
        } else {
            alarms.firstOrNull { it.id == id }?.let { openEditAlarm(it.copy()) }
        }
    }

    private fun toggleSelection(id: Int) {
        updateSelection(if (id in selectedIds) selectedIds - id else selectedIds + id)
    }

    internal fun clearSelection() = updateSelection(emptySet())

    private fun updateSelection(ids: Set<Int>) {
        selectedIds = ids
        selectionBackCallback.isEnabled = ids.isNotEmpty()
    }

    private fun openEditAlarm(alarm: Alarm) {
        val activity = activity as? SimpleActivity ?: return
        currentEditAlarmDialog = EditAlarmDialog(
            activity = activity,
            alarm = alarm,
            onDismiss = { currentEditAlarmDialog = null },
        ) {
            alarm.id = it
            setupAlarms()
            checkAlarmState(alarm)
        }
    }

    private fun deleteSelectedAlarms() {
        val activity = activity as? SimpleActivity ?: return
        val toDelete = alarms.filter { it.id in selectedIds }
        if (toDelete.isEmpty()) return

        publishAlarms(alarms.filterNot { it.id in selectedIds })
        clearSelection()
        activity.alarmController.deleteAlarms(toDelete, notifyUi = true)
        (activity as? MainActivity)?.updateClockTabAlarm()
    }

    private fun moveAlarm(fromId: Int, toId: Int) {
        val config = context?.config ?: return
        if (selectedIds.isEmpty() || fromId == toId) return

        val from = alarms.indexOfFirst { it.id == fromId }
        val to = alarms.indexOfFirst { it.id == toId }
        if (from < 0 || to < 0) return

        val reordered = alarms.toMutableList().apply { add(to, removeAt(from)) }
        config.alarmsCustomSorting = reordered.joinToString { it.id.toString() }
        if (config.alarmSort != SORT_BY_CUSTOM) config.alarmSort = SORT_BY_CUSTOM
        publishAlarms(reordered)
    }

    private fun toggleAlarm(id: Int, enabled: Boolean) {
        val activity = activity as? SimpleActivity ?: return
        val alarm = alarms.firstOrNull { it.id == id } ?: return

        if (alarm.isRecurring() && !activity.config.wasAlarmWarningShown) {
            showFirstAlarmWarning(activity) {
                activity.config.wasAlarmWarningShown = true
                updateAlarmEnabledState(id, enabled)
            }
        } else {
            val updatedNonRecurring = if (!alarm.isRecurring()) {
                alarm.copy().also(::updateNonRecurringAlarmDay)
            } else {
                null
            }
            if (updatedNonRecurring != null) {
                replaceAlarm(updatedNonRecurring)
            }
            updateAlarmEnabledState(id, enabled, updatedNonRecurring)
        }
    }

    private fun updateAlarmEnabledState(
        id: Int,
        enabled: Boolean,
        updatedNonRecurring: Alarm? = null,
    ) {
        val activity = activity as? SimpleActivity ?: return
        val owner = viewLifecycleOwnerLiveData.value ?: return
        activity.handleFullScreenNotificationsPermission { granted ->
            if (!granted) {
                setupAlarms()
                return@handleFullScreenNotificationsPermission
            }

            val baseAlarm = updatedNonRecurring ?: alarms.firstOrNull { it.id == id }
                ?: return@handleFullScreenNotificationsPermission
            val alarm = baseAlarm.copy(isEnabled = enabled)
            if (!enabled && alarm.oneShot) {
                publishAlarms(alarms.filterNot { it.id == id })
            } else {
                replaceAlarm(alarm)
            }

            owner.lifecycleScope.launch {
                val updated = withContext(Dispatchers.IO) {
                    if (updatedNonRecurring != null) {
                        activity.dbHelper.updateAlarm(updatedNonRecurring)
                    }
                    activity.dbHelper.updateAlarmEnabledState(id, enabled)
                }
                if (updated) {
                    if (!enabled && alarm.oneShot) {
                        activity.alarmController.deleteAlarms(listOf(alarm), notifyUi = true)
                        (activity as? MainActivity)?.updateClockTabAlarm()
                    } else {
                        checkAlarmState(alarm)
                    }
                } else {
                    activity.toast(CommonsR.string.unknown_error_occurred)
                    setupAlarms()
                }
            }
        }
    }

    private fun replaceAlarm(alarm: Alarm) {
        publishAlarms(alarms.map { if (it.id == alarm.id) alarm else it })
        // A query already in flight may have read the row before the write.
        if (alarmLoad?.isActive == true) setupAlarms()
    }

    private fun checkAlarmState(alarm: Alarm) {
        val activity = activity as? MainActivity ?: return
        if (alarm.isEnabled) {
            activity.alarmController.scheduleNextOccurrence(alarm = alarm, showToasts = true)
        } else {
            activity.alarmController.cancelAlarm(alarm)
        }
        activity.updateClockTabAlarm()
    }

    fun updateAlarmSound(alarmSound: AlarmSound) {
        currentEditAlarmDialog?.updateSelectedAlarmSound(alarmSound)
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onMessageEvent(@Suppress("unused") event: AlarmEvent.Refresh) {
        setupAlarms()
    }

    private companion object {
        const val SECONDS_PER_MINUTE = 60
    }
}
