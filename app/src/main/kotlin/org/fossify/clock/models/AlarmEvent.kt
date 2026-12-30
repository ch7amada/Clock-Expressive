package org.fossify.clock.models

sealed interface AlarmEvent {
    data object Refresh : AlarmEvent
    data class Stopped(val alarmId: Int) : AlarmEvent
    data class ActiveChanged(val alarmId: Int) : AlarmEvent
    data object AllStopped : AlarmEvent
}
