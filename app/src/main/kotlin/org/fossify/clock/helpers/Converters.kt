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
            // Gson creates new instances of objects, which are not equal to the real ones.
            when (val state = gson.fromJson(value, StateWrapper::class.java)?.state) {
                null, is TimerState.Idle -> TimerState.Idle
                is TimerState.Finished -> TimerState.Finished
                else -> state
            }
        } catch (e: Exception) {
            TimerState.Idle
        }
    }

    @TypeConverter
    fun timerStateToJson(state: TimerState) = gson.toJson(StateWrapper(state))
}
