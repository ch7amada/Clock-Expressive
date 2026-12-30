package org.fossify.clock.models

sealed interface AlarmEvent {
    data object Refresh : AlarmEvent
}
