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
import org.fossify.clock.R
import org.fossify.clock.activities.SimpleActivity
import org.fossify.clock.extensions.config
import org.fossify.clock.helpers.Stopwatch
import org.fossify.clock.models.Lap
import org.fossify.clock.ui.dialogs.showPermissionExplanation
import org.fossify.clock.ui.stopwatch.StopwatchLap
import org.fossify.clock.ui.stopwatch.StopwatchScreen
import org.fossify.clock.ui.stopwatch.StopwatchUiState
import org.fossify.clock.ui.theme.ClockTheme
import org.fossify.commons.extensions.flipBit
import org.fossify.commons.extensions.openNotificationSettings
import org.fossify.commons.helpers.SORT_DESCENDING

class StopwatchFragment : Fragment() {
    private var uiState by mutableStateOf(StopwatchUiState())
    private var totalTime by mutableLongStateOf(0L)
    private var currentLapTime by mutableLongStateOf(0L)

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
                    totalTime = { totalTime },
                    currentLapTime = { currentLapTime },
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
        Stopwatch.addUpdateListener(updateListener)

        if (config.toggleStopwatch) {
            config.toggleStopwatch = false
            startStopWatch()
        }
    }

    override fun onPause() {
        Stopwatch.removeUpdateListener(updateListener)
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
        currentLapTime = 0
        totalTime = Stopwatch.laps.first().totalTime
        publishState()
    }

    private fun changeSorting(column: Int) {
        val sorting = if (Lap.sorting and column != 0) {
            Lap.sorting.flipBit(SORT_DESCENDING)
        } else {
            column or SORT_DESCENDING
        }
        Lap.sorting = sorting
        requireContext().config.stopwatchLapsSort = sorting
        publishState()
    }

    private fun publishState(status: Stopwatch.State = Stopwatch.state) {
        val laps = if (status == Stopwatch.State.STOPPED) emptyList() else Stopwatch.laps.sorted()
        uiState = StopwatchUiState(
            status = status,
            sorting = Lap.sorting,
            laps = laps.map { StopwatchLap(it.id, it.lapTime, it.totalTime) },
        )
    }

    private val updateListener = object : Stopwatch.UpdateListener {
        override fun onUpdate(totalTime: Long, lapTime: Long, useLongerMSFormat: Boolean) {
            this@StopwatchFragment.totalTime = totalTime
            currentLapTime = lapTime
        }

        override fun onStateChanged(state: Stopwatch.State) = publishState(state)
    }
}
