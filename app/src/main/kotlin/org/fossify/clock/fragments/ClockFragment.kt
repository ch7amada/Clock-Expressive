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
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.fossify.clock.R
import org.fossify.clock.activities.SimpleActivity
import org.fossify.clock.dialogs.AddTimeZonesDialog
import org.fossify.clock.dialogs.EditTimeZoneDialog
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.getClosestEnabledAlarmStringSync
import org.fossify.clock.extensions.getSelectedTimeZones
import org.fossify.clock.models.AlarmEvent
import org.fossify.clock.models.MyTimeZone
import org.fossify.clock.ui.clock.ClockScreen
import org.fossify.clock.ui.components.Deletion
import org.fossify.clock.ui.components.UndoBar
import org.fossify.clock.ui.theme.ClockTheme
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode
import java.util.TimeZone

class ClockFragment : Fragment() {
    private val clockTime = mutableLongStateOf(System.currentTimeMillis())
    private var clockMinute by mutableLongStateOf(Math.floorDiv(clockTime.longValue, MILLIS_PER_MINUTE))
    private var localTimeZone by mutableStateOf(TimeZone.getDefault())
    private var use24HourFormat by mutableStateOf(false)
    private var nextAlarm by mutableStateOf("")
    private var timeZones by mutableStateOf(emptyList<MyTimeZone>())
    private var selectedIds by mutableStateOf(emptySet<Int>())
    private var deletion by mutableStateOf<Deletion?>(null)
    private var ticker: Job? = null
    private var alarmJob: Job? = null
    private var reloadOnResume = false
    private val timeChangeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            localTimeZone = TimeZone.getDefault()
            val now = System.currentTimeMillis()
            clockTime.longValue = now
            clockMinute = Math.floorDiv(now, MILLIS_PER_MINUTE)
            updateAlarm()
        }
    }
    private val selectionBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = clearSelection()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        EventBus.getDefault().register(this)
    }

    override fun onDestroy() {
        EventBus.getDefault().unregister(this)
        super.onDestroy()
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View {
        val ctx = requireContext()
        use24HourFormat = ctx.config.use24HourFormat
        localTimeZone = TimeZone.getDefault()
        timeZones = ctx.getSelectedTimeZones(ctx.config.selectedTimeZones)
        val now = System.currentTimeMillis()
        clockTime.longValue = now
        clockMinute = Math.floorDiv(now, MILLIS_PER_MINUTE)
        return ComposeView(ctx).apply {
            id = R.id.clock_fragment
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                ClockTheme {
                    ClockScreen(
                        clockTime = clockTime,
                        clockMinute = clockMinute,
                        localTimeZone = localTimeZone,
                        use24HourFormat = use24HourFormat,
                        nextAlarm = nextAlarm,
                        timeZones = timeZones,
                        selectedIds = selectedIds,
                        onAdd = ::addTimeZones,
                        onClick = ::onTimeZoneClick,
                        onLongClick = ::toggleSelection,
                        onDelete = ::deleteSelectedZones,
                        onClearSelection = ::clearSelection,
                    )
                    UndoBar(deletion, onDone = { deletion = null })
                }
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, selectionBackCallback)
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(Intent.ACTION_TIMEZONE_CHANGED).apply {
            addAction(Intent.ACTION_TIME_CHANGED)
        }
        ContextCompat.registerReceiver(
            requireContext(),
            timeChangeReceiver,
            filter,
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        reloadOnResume = false
        refreshClockState()
    }

    override fun onStop() {
        requireContext().unregisterReceiver(timeChangeReceiver)
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        if (reloadOnResume) {
            reloadOnResume = false
            refreshClockState()
        }
        startTicker()
    }

    override fun onPause() {
        stopTicker()
        clearSelection()
        reloadOnResume = true
        super.onPause()
    }

    override fun onDestroyView() {
        stopTicker()
        alarmJob?.cancel()
        alarmJob = null
        clearSelection()
        deletion = null
        nextAlarm = ""
        super.onDestroyView()
    }

    private fun refreshClockState() {
        val context = context ?: return
        use24HourFormat = context.config.use24HourFormat
        localTimeZone = TimeZone.getDefault()
        val now = System.currentTimeMillis()
        clockTime.longValue = now
        clockMinute = Math.floorDiv(now, MILLIS_PER_MINUTE)
        updateTimeZones()
        updateAlarm()
    }

    private fun startTicker() {
        val owner = viewLifecycleOwnerLiveData.value ?: return
        stopTicker()
        ticker = owner.lifecycleScope.launch {
            while (true) {
                val now = System.currentTimeMillis()
                clockTime.longValue = now
                val minute = Math.floorDiv(now, MILLIS_PER_MINUTE)
                if (minute != clockMinute) {
                    clockMinute = minute
                }
                delay(MILLIS_PER_SECOND - Math.floorMod(now, MILLIS_PER_SECOND))
            }
        }
    }

    private fun stopTicker() {
        ticker?.cancel()
        ticker = null
    }

    fun updateAlarm() {
        val context = context ?: return
        val owner = viewLifecycleOwnerLiveData.value ?: return
        alarmJob?.cancel()
        alarmJob = owner.lifecycleScope.launch {
            val formatted = withContext(Dispatchers.IO) {
                context.getClosestEnabledAlarmStringSync()
            }
            nextAlarm = formatted
        }
    }

    private fun updateTimeZones() {
        val context = context ?: return
        val ids = context.config.selectedTimeZones
        timeZones = context.getSelectedTimeZones(ids)
        clearSelection()
    }

    private fun addTimeZones() {
        val activity = activity as? SimpleActivity ?: return
        AddTimeZonesDialog(activity, ::updateTimeZones)
    }

    private fun onTimeZoneClick(id: Int) {
        if (selectedIds.isNotEmpty()) {
            toggleSelection(id)
            return
        }

        val activity = activity as? SimpleActivity ?: return
        val zone = timeZones.firstOrNull { it.id == id } ?: return
        EditTimeZoneDialog(activity, zone, ::updateTimeZones)
    }

    private fun toggleSelection(id: Int) {
        selectedIds = if (id in selectedIds) selectedIds - id else selectedIds + id
        selectionBackCallback.isEnabled = selectedIds.isNotEmpty()
    }

    private fun clearSelection() {
        selectedIds = emptySet()
        selectionBackCallback.isEnabled = false
    }

    private fun deleteSelectedZones() {
        val config = context?.config ?: return
        val ids = selectedIds.map(Int::toString).toSet()
        val text = timeZones.filter { it.id in selectedIds }.joinToString { it.title }
        config.selectedTimeZones = config.selectedTimeZones - ids
        updateTimeZones()
        deletion = Deletion(text) {
            config.selectedTimeZones = config.selectedTimeZones + ids
            updateTimeZones()
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onMessageEvent(@Suppress("unused") event: AlarmEvent.Refresh) {
        updateAlarm()
    }

    private companion object {
        const val MILLIS_PER_SECOND = 1_000L
        const val MILLIS_PER_MINUTE = 60_000L
    }
}
