package org.fossify.clock.fragments

import android.graphics.Rect
import android.os.Bundle
import android.os.SystemClock
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import org.fossify.clock.R
import org.fossify.clock.activities.SimpleActivity
import org.fossify.clock.dialogs.ChangeTimerSortDialog
import org.fossify.clock.dialogs.EditTimerDialog
import org.fossify.clock.extensions.config
import org.fossify.clock.extensions.createNewTimer
import org.fossify.clock.extensions.getFormattedDuration
import org.fossify.clock.extensions.hideTimerNotification
import org.fossify.clock.extensions.secondsToMillis
import org.fossify.clock.extensions.timerHelper
import org.fossify.clock.helpers.INVALID_TIMER_ID
import org.fossify.clock.helpers.SORT_BY_TIMER_DURATION
import org.fossify.clock.models.Timer
import org.fossify.clock.models.TimerEvent
import org.fossify.clock.models.TimerState
import org.fossify.clock.models.millisToNextSecond
import org.fossify.clock.ui.components.Deletion
import org.fossify.clock.ui.components.UndoBar
import org.fossify.clock.ui.dialogs.showPermissionExplanation
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.clock.ui.timer.TimerListItem
import org.fossify.clock.ui.timer.TimerScreen
import org.fossify.commons.extensions.getFormattedDuration
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.openNotificationSettings
import org.fossify.commons.helpers.SORT_BY_CUSTOM
import org.fossify.commons.helpers.SORT_BY_DATE_CREATED
import org.fossify.commons.models.AlarmSound
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode
import org.fossify.commons.R as CommonsR

class TimerFragment : Fragment() {
    private var timers by mutableStateOf(emptyList<Timer>())
    private var now by mutableLongStateOf(SystemClock.elapsedRealtime())
    private var rows by mutableStateOf<List<TimerListItem>?>(null)
    private var selectedIds by mutableStateOf(emptySet<Int>())
    private var deletion by mutableStateOf<Deletion?>(null)
    private var timerIdToScrollTo by mutableStateOf<Int?>(null)
    private var refreshRequest = 0L
    private val pendingDeletes = mutableSetOf<Int>()
    private val pendingResets = mutableStateMapOf<Int, Job>()
    private var currentEditTimerDialog: EditTimerDialog? = null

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
    ): View = ComposeView(requireContext()).apply {
        id = R.id.timers_list
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            ClockTheme {
                TimerScreen(
                    timers = rows,
                    time = ::getTimeText,
                    progress = ::getProgress,
                    pendingResetIds = pendingResets.keys.toSet(),
                    selectedIds = selectedIds,
                    timerIdToScrollTo = timerIdToScrollTo,
                    onAdd = ::addTimer,
                    onClick = ::onTimerClick,
                    onLongClick = ::toggleSelection,
                    onToggle = { timer ->
                        if (view === this@apply) toggleTimer(timer)
                    },
                    onReset = { id ->
                        if (view === this@apply) resetTimer(id)
                    },
                    onMove = ::moveTimer,
                    onDelete = ::deleteSelectedTimers,
                    onClearSelection = ::clearSelection,
                    onScrollComplete = { id ->
                        if (timerIdToScrollTo == id) timerIdToScrollTo = null
                    },
                )
                UndoBar(deletion, onDone = { deletion = null })
            }
        }
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, selectionBackCallback)
        refreshTimers()
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                val running = snapshotFlow { timers.mapNotNull { it.state as? TimerState.Running } }
                view.isOnScreen().combine(running) { visible, timers -> if (visible) timers else emptyList() }
                    .collectLatest(::tick)
            }
        }

        // The initial timer is created asynchronously on the first launch.
        if (requireContext().config.appRunCount == 1) {
            viewLifecycleOwner.lifecycleScope.launch {
                delay(1000)
                refreshTimers()
            }
        }
    }

    override fun onDestroyView() {
        clearSelection()
        deletion = null
        pendingResets.clear()
        timers = emptyList()
        rows = null
        super.onDestroyView()
    }

    override fun onResume() {
        super.onResume()
        refreshTimers()
    }

    fun showSortingDialog() {
        val activity = activity as? SimpleActivity ?: return
        ChangeTimerSortDialog(activity) { refreshTimers() }
    }

    private fun refreshTimers() {
        val activity = activity ?: return
        val owner = viewLifecycleOwnerLiveData.value ?: return
        val request = ++refreshRequest
        activity.timerHelper.getTimers { loadedTimers ->
            activity.runOnUiThread {
                if (request != refreshRequest || owner.lifecycle.currentState == Lifecycle.State.DESTROYED) {
                    return@runOnUiThread
                }

                // A refresh can see timers whose asynchronous delete has not finished.
                if (pendingDeletes.isNotEmpty()) {
                    pendingDeletes.retainAll(loadedTimers.mapNotNull { it.id }.toSet())
                }
                val availableTimers = loadedTimers.filter { it.id != null && it.id !in pendingDeletes }
                pendingResets.keys.toList().forEach { id ->
                    val timer = availableTimers.firstOrNull { it.id == id }
                    if (timer == null || timer.state is TimerState.Idle) {
                        pendingResets.remove(id)?.cancel()
                    }
                }
                val config = activity.config
                val sortedTimers = when (config.timerSort) {
                    SORT_BY_TIMER_DURATION -> availableTimers.sortedBy { it.seconds }
                    SORT_BY_DATE_CREATED -> availableTimers.sortedBy { it.id }
                    SORT_BY_CUSTOM -> {
                        val order = config.timersCustomSorting.split(", ")
                            .mapNotNull(String::toIntOrNull)
                            .distinct()
                            .withIndex()
                            .associate { (index, id) -> id to index }
                        if (order.isEmpty()) {
                            availableTimers.sortedBy { it.id }
                        } else {
                            availableTimers.sortedBy { order[it.id] ?: Int.MAX_VALUE }
                        }
                    }

                    else -> availableTimers
                }

                publishTimers(sortedTimers)
                if (selectedIds.isNotEmpty()) {
                    updateSelection(selectedIds.intersect(availableTimers.mapNotNull { it.id }.toSet()))
                }
            }
        }
    }

    /** The pager keeps hidden pages started. They already need the right time when a swipe or a tab change begins. */
    private fun View.isOnScreen() = callbackFlow {
        val visibleArea = Rect()
        val listener = ViewTreeObserver.OnPreDrawListener {
            trySend(getGlobalVisibleRect(visibleArea))
            true
        }
        viewTreeObserver.addOnPreDrawListener(listener)
        awaitClose { viewTreeObserver.removeOnPreDrawListener(listener) }
    }.conflate().distinctUntilChanged()

    /** Moves [now] on whenever the displayed second of a running timer changes. */
    private suspend fun tick(running: List<TimerState.Running>) {
        while (running.isNotEmpty()) {
            now = SystemClock.elapsedRealtime()
            delay(running.minOf { millisToNextSecond(it.remaining(now)) })
        }
    }

    // These are read while a row is composed or drawn, so a tick updates the text and the progress but not the row.
    private fun getTimeText(id: Int): String {
        val timer = timers.firstOrNull { it.id == id } ?: return ""
        return when (val state = timer.state) {
            is TimerState.Finished -> 0.getFormattedDuration()
            is TimerState.Idle -> timer.seconds.getFormattedDuration()
            is TimerState.Paused -> state.tick.getFormattedDuration()
            is TimerState.Running -> state.remaining(now).getFormattedDuration()
        }
    }

    private fun getProgress(id: Int): Float? = when (val state = timers.firstOrNull { it.id == id }?.state) {
        is TimerState.Running -> remainingProgress(state.remaining(now), state.duration)
        is TimerState.Paused -> remainingProgress(state.tick, state.duration)
        is TimerState.Finished -> 0f
        is TimerState.Idle, null -> null
    }

    private fun publishTimers(timers: List<Timer>) {
        this.timers = timers
        rows = timers.map { timer ->
            TimerListItem(
                id = checkNotNull(timer.id),
                label = timer.label,
                running = timer.state is TimerState.Running,
                paused = timer.state is TimerState.Paused,
                finished = timer.state is TimerState.Finished,
            )
        }
    }

    private fun remainingProgress(tick: Long, duration: Long): Float =
        if (duration > 0) (tick.toDouble() / duration).coerceIn(0.0, 1.0).toFloat() else 0f

    private fun addTimer() {
        val activity = activity as? SimpleActivity ?: return
        activity.hideKeyboard()
        openEditTimer(activity.createNewTimer())
    }

    private fun onTimerClick(id: Int) {
        if (selectedIds.isNotEmpty()) {
            toggleSelection(id)
        } else {
            timers.firstOrNull { it.id == id }?.let { openEditTimer(it.copy()) }
        }
    }

    private fun toggleSelection(id: Int) {
        if (timers.none { it.id == id }) return
        updateSelection(if (id in selectedIds) selectedIds - id else selectedIds + id)
    }

    internal fun clearSelection() = updateSelection(emptySet())

    private fun updateSelection(ids: Set<Int>) {
        selectedIds = ids
        selectionBackCallback.isEnabled = ids.isNotEmpty()
    }

    private fun moveTimer(fromId: Int, toId: Int) {
        val config = context?.config ?: return
        if (selectedIds.isEmpty() || fromId == toId) return
        val from = timers.indexOfFirst { it.id == fromId }
        val to = timers.indexOfFirst { it.id == toId }
        if (from < 0 || to < 0) return

        val reordered = timers.toMutableList().apply { add(to, removeAt(from)) }
        config.timersCustomSorting = reordered.joinToString { it.id.toString() }
        if (config.timerSort != SORT_BY_CUSTOM) config.timerSort = SORT_BY_CUSTOM
        publishTimers(reordered)
    }

    private fun toggleTimer(row: TimerListItem) {
        val id = row.id
        if (id in pendingResets) return
        val activity = activity as? SimpleActivity ?: return
        if (row.running) {
            // Nothing has to be shown for this, so it needs no permission.
            activity.timerHelper.pauseTimer(id)
            return
        }
        val owner = viewLifecycleOwnerLiveData.value ?: return
        activity.handleNotificationPermission { granted ->
            if (owner.lifecycle.currentState == Lifecycle.State.DESTROYED) return@handleNotificationPermission
            if (id in pendingResets) return@handleNotificationPermission
            if (granted) {
                val timer = timers.firstOrNull { it.id == id } ?: return@handleNotificationPermission
                val state = timer.state
                // A click from an older row must not invoke the action shown by a newer row.
                if (row.running != (state is TimerState.Running) || row.paused != (state is TimerState.Paused)) {
                    return@handleNotificationPermission
                }
                val event = when (state) {
                    is TimerState.Idle, is TimerState.Finished -> TimerEvent.Start(id, timer.seconds.secondsToMillis)
                    is TimerState.Paused -> TimerEvent.Start(id, state.tick)
                    is TimerState.Running -> return@handleNotificationPermission
                }
                EventBus.getDefault().post(event)
            } else {
                showPermissionExplanation(
                    activity = activity,
                    textId = CommonsR.string.allow_notifications_reminders,
                    positiveActionCallback = { activity.openNotificationSettings() },
                )
            }
        }
    }

    private fun resetTimer(id: Int) {
        if (id in pendingResets) return
        val activity = activity as? SimpleActivity ?: return
        val owner = viewLifecycleOwnerLiveData.value ?: return
        if (owner.lifecycle.currentState == Lifecycle.State.DESTROYED) return
        val timer = timers.firstOrNull { it.id == id } ?: return
        if (timer.state is TimerState.Idle) return

        // Claim the row before posting, since the Room refresh arrives asynchronously.
        pendingResets[id] = owner.lifecycleScope.launch {
            delay(2_000)
            pendingResets.remove(id)
            refreshTimers()
        }
        EventBus.getDefault().post(TimerEvent.Reset(id))
        activity.hideTimerNotification(id)
    }

    private fun deleteSelectedTimers() {
        val activity = activity as? SimpleActivity ?: return
        val ids = selectedIds
        if (ids.isEmpty()) return
        val toDelete = timers.filter { it.id in ids }
        pendingDeletes.addAll(ids)
        publishTimers(timers.filterNot { it.id in ids })
        clearSelection()
        ids.forEach { id ->
            EventBus.getDefault().post(TimerEvent.Delete(id))
            activity.hideTimerNotification(id)
        }
        val text = toDelete.joinToString { it.label.ifEmpty { it.seconds.getFormattedDuration() } }
        deletion = Deletion(text) { restoreTimers(toDelete) }
    }

    /** Running timers go on as if nothing had happened. */
    private fun restoreTimers(deleted: List<Timer>) {
        val timerHelper = context?.timerHelper ?: return
        pendingDeletes.removeAll(deleted.mapNotNull { it.id }.toSet())
        deleted.forEach { timer ->
            val state = timer.state.takeUnless { it is TimerState.Finished } ?: TimerState.Idle
            timerHelper.insertOrUpdateTimer(timer.copy(state = state))
        }
        refreshTimers()
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onMessageEvent(@Suppress("unused") event: TimerEvent.Refresh) {
        refreshTimers()
    }

    fun updateAlarmSound(alarmSound: AlarmSound) {
        currentEditTimerDialog?.updateAlarmSound(alarmSound)
    }

    fun updatePosition(timerId: Int) {
        timerIdToScrollTo = timerId.takeUnless { it == INVALID_TIMER_ID }
        if (timerIdToScrollTo != null) refreshTimers()
    }

    private fun openEditTimer(timer: Timer) {
        val activity = activity as? SimpleActivity ?: return
        if (currentEditTimerDialog != null) return
        currentEditTimerDialog = EditTimerDialog(activity, timer, onDismiss = { currentEditTimerDialog = null }) {
            refreshTimers()
        }
    }
}
