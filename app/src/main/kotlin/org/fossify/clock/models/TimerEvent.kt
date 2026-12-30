package org.fossify.clock.models

sealed interface TimerEvent {
    data object Refresh : TimerEvent
}
