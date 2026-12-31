package org.fossify.clock.models

import androidx.annotation.Keep
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "timers")
@Keep
@kotlinx.serialization.Serializable
data class Timer(
    @PrimaryKey(autoGenerate = true) override var id: Int?,
    var seconds: Int,
    val state: TimerState,
    override var vibrate: Boolean,
    override var soundUri: String,
    var soundTitle: String,
    override var label: String,
    var createdAt: Long,
    /** Only set by versions up to 1.6, see [org.fossify.clock.helpers.TimerNotificationHelper]. */
    var channelId: String? = null,
    var oneShot: Boolean = false,
) : Reminder

@Keep
data class ObfuscatedTimer(
    var a: Int?,
    var b: Int,
    // We ignore timer state and will just use idle
    val c: Map<Any, Any>,
    var d: Boolean,
    var e: String,
    var f: String,
    var g: String,
    var h: Long,
    var i: String? = null,
    var j: Boolean = false,
) {
    fun toTimer() = Timer(a, b, TimerState.Idle, d, e, f, g, h, i, j)
}
