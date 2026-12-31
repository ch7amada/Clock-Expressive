package org.fossify.clock.models

/** What can ring: an alarm or a finished timer. */
sealed interface Reminder {
    val id: Int?
    val label: String
    val soundUri: String
    val vibrate: Boolean

    /** An alarm and a timer can have the same [id]. */
    val key: Any get() = javaClass to id
}
