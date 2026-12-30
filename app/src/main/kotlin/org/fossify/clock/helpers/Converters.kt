package org.fossify.clock.helpers

import androidx.room.TypeConverter
import org.fossify.clock.extensions.gson.gson
import org.fossify.clock.models.StateWrapper
import org.fossify.clock.models.TimerState

class Converters {

    @TypeConverter
    fun jsonToTimerState(value: String?): TimerState {
        if (value.isNullOrEmpty()) return TimerState.Idle
        return try {
            when (val state = gson.fromJson(value, StateWrapper::class.java)?.state) {
                // Gson creates new instances even of objects, which would not equal the real ones.
                is TimerState.Idle, null -> TimerState.Idle
                is TimerState.Finished -> TimerState.Finished
                is TimerState.Running, is TimerState.Paused -> state
            }
        } catch (e: Exception) {
            TimerState.Idle
        }
    }

    @TypeConverter
    fun timerStateToJson(state: TimerState) = gson.toJson(StateWrapper(state))
}
