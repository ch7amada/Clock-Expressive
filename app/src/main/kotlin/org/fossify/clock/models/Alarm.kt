package org.fossify.clock.models

import androidx.annotation.Keep
import kotlinx.serialization.Transient
import org.fossify.clock.helpers.TODAY_BIT
import org.fossify.clock.helpers.TOMORROW_BIT
import org.fossify.clock.helpers.getCurrentDayMinutes

@Keep
@kotlinx.serialization.Serializable
data class Alarm(
    override var id: Int,
    var timeInMinutes: Int,
    var days: Int,
    var isEnabled: Boolean,
    override var vibrate: Boolean,
    var soundTitle: String,
    override var soundUri: String,
    override var label: String,
    var oneShot: Boolean = false,
    @Transient // device state, not part of backups
    var snoozedUntil: Long = 0,
    @Transient // epoch day whose ring is skipped
    var skippedDay: Long = 0,
    @Transient // when it rang last
    var rangAt: Long = 0,
) : Reminder {
    fun isRecurring() = days > 0

    fun isToday() = days == TODAY_BIT

    fun isTomorrow() = days == TOMORROW_BIT

    /** Whether a pending snooze outlives saving this alarm as [edited]. A new time or day replaces it. */
    fun keepsSnooze(edited: Alarm, nowMillis: Long): Boolean {
        val hasSameDays = days == edited.days || (!isRecurring() && !edited.isRecurring())
        val hasSameSchedule = hasSameDays && timeInMinutes == edited.timeInMinutes
        return hasSameSchedule && isEnabled && edited.isEnabled && snoozedUntil > nowMillis
    }
}

/** Stands in for an alarm whose row cannot be read. Without a sound of its own the service plays the default one. */
internal fun createUnreadableAlarm(id: Int) = Alarm(
    id = id,
    timeInMinutes = getCurrentDayMinutes(),
    days = TODAY_BIT,
    isEnabled = true,
    vibrate = true,
    soundTitle = "",
    soundUri = "",
    label = "",
)

@Keep
data class ObfuscatedAlarm(
    var a: Int,
    var b: Int,
    var c: Int,
    var d: Boolean,
    var e: Boolean,
    var f: String,
    var g: String,
    var h: String,
    var i: Boolean = false,
) {
    fun toAlarm() = Alarm(a, b, c, d, e, f, g, h, i)
}
