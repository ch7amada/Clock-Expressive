package org.fossify.clock.fragments

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.fossify.clock.R
import org.fossify.clock.activities.SimpleActivity
import org.fossify.clock.extensions.config
import org.fossify.clock.helpers.STOPWATCH_LIVE_LAP_ID
import org.fossify.clock.helpers.Stopwatch
import org.fossify.clock.models.Lap
import org.fossify.clock.models.liveLapIndex
import org.fossify.clock.ui.dialogs.showPermissionExplanation
import org.fossify.clock.ui.stopwatch.StopwatchLap
import org.fossify.clock.ui.stopwatch.StopwatchScreen
import org.fossify.clock.ui.stopwatch.StopwatchUiState
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.commons.extensions.flipBit
import org.fossify.commons.extensions.openNotificationSettings
import org.fossify.commons.helpers.SORT_DESCENDING

class StopwatchFragment : Fragment() {
    // The state changes with laps and actions only. The times change with every tick and are read where they are shown.
    private var uiState by mutableStateOf(StopwatchUiState())
    private var totalTime by mutableLongStateOf(0L)
    private var lapTime by mutableLongStateOf(0L)
    private var sortedLaps = emptyList<Lap>()
    private var liveLapIndex = 0
    private var ticker: Job? = null

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = ComposeView(requireContext()).apply {
        id = R.id.stopwatch_fragment
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            ClockTheme {
                StopwatchScreen(
                    state = uiState,
                    totalTime = ::totalTime,
                    lapTime = ::lapTime,
                    onToggle = ::togglePlayPause,
                    onReset = Stopwatch::reset,
                    onLap = ::recordLap,
                    onSort = ::changeSorting,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        val config = requireContext().config
        Lap.sorting = config.stopwatchLapsSort
        Stopwatch.addStateListener(stateListener)

        if (config.toggleStopwatch) {
            config.toggleStopwatch = false
            startStopWatch()
        }
    }

    override fun onPause() {
        Stopwatch.removeStateListener(stateListener)
        ticker?.cancel()
        super.onPause()
    }

    fun startStopWatch() {
        if (Stopwatch.state == Stopwatch.State.STOPPED) {
            togglePlayPause()
        }
    }

    private fun togglePlayPause() {
        val activity = activity as? SimpleActivity ?: return
        activity.handleNotificationPermission { granted ->
            if (granted) {
                Stopwatch.toggle()
            } else {
                showPermissionExplanation(
                    activity,
                    org.fossify.commons.R.string.allow_notifications_reminders,
                    activity::openNotificationSettings,
                )
            }
        }
    }

    private fun recordLap() {
        if (Stopwatch.state != Stopwatch.State.RUNNING) return
        Stopwatch.lap()
        updateTimes()
        publishLaps()
    }

    private fun changeSorting(column: Int) {
        val sorting = if (Lap.sorting and column != 0) {
            Lap.sorting.flipBit(SORT_DESCENDING)
        } else {
            column or SORT_DESCENDING
        }
        Lap.sorting = sorting
        requireContext().config.stopwatchLapsSort = sorting
        publishLaps()
    }

    private fun publishLaps() {
        sortedLaps = Stopwatch.laps.sorted()
        liveLapIndex = findLiveLapIndex()
        publishState()
    }

    private fun publishState() {
        val laps = if (sortedLaps.isEmpty()) {
            emptyList()
        } else {
            val live = StopwatchLap(STOPWATCH_LIVE_LAP_ID, number = sortedLaps.size + 1, lapTime = 0, totalTime = 0)
            sortedLaps.mapTo(ArrayList(sortedLaps.size + 1)) { StopwatchLap(it.id, it.id, it.lapTime, it.totalTime) }
                .apply { add(liveLapIndex, live) }
        }
        uiState = StopwatchUiState(Stopwatch.state, Lap.sorting, laps)
    }

    private fun findLiveLapIndex() = liveLapIndex(sortedLaps, Lap(STOPWATCH_LIVE_LAP_ID, lapTime, totalTime))

    private fun updateTimes() {
        totalTime = Stopwatch.totalTime
        lapTime = Stopwatch.lapTime
    }

    private suspend fun tick() {
        while (true) {
            updateTimes()
            // The live lap moves between the others when they are sorted by lap time.
            val index = findLiveLapIndex()
            if (index != liveLapIndex) {
                liveLapIndex = index
                publishState()
            }
            delay(TICK_MS - totalTime % TICK_MS)
        }
    }

    private val stateListener = Stopwatch.StateListener { state ->
        ticker?.cancel()
        updateTimes()
        publishLaps()
        if (state == Stopwatch.State.RUNNING) {
            ticker = lifecycleScope.launch { tick() }
        }
    }

    private companion object {
        const val TICK_MS = 100L // the last digit shown while running
    }
}
