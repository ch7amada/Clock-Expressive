package org.fossify.clock.helpers

import android.app.NotificationManager
import org.fossify.clock.models.Timer
import org.fossify.clock.models.TimerState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerNotificationHelperTest {
    private val sound = "content://media/internal/audio/media/42?title=Beep_Once"
    private val timer = Timer(1, 60, TimerState.Idle, true, sound, "Beep", "Tea", 0)

    @Test
    fun `only old channels of finished timers are deleted`() {
        assertTrue(isOldTimerChannel("simple_timer_channel_${sound}_1700000000000"))
        assertTrue(isOldTimerChannel("finished_timer_true_$sound"))
        listOf(
            "finished_timers",
            "timer_fallback_true_true",
            "simple_alarm_timer",
            "simple_alarm_stopwatch",
            ALARM_NOTIFICATION_CHANNEL_ID,
        ).forEach { assertFalse(isOldTimerChannel(it)) }
    }

    @Test
    fun `an old channel belongs to a timer with its sound`() {
        assertTrue(isChannelForSound("simple_timer_channel_${sound}_1700000000000", sound))
        assertTrue(isChannelForSound("simple_timer_channel__1700000000000", "silent"))
        assertFalse(isChannelForSound("simple_timer_channel_${sound}_1700000000000", "silent"))
        assertFalse(isChannelForSound("finished_timer_true_$sound", sound))
    }

    @Test
    fun `an untouched channel changes nothing`() {
        val silent = timer.copy(soundUri = "silent", vibrate = false)

        assertEquals(timer, timer.withChannelSettings(NotificationManager.IMPORTANCE_HIGH, sound, true))
        assertEquals(silent, silent.withChannelSettings(NotificationManager.IMPORTANCE_HIGH, "", false))
        assertEquals(silent, silent.withChannelSettings(NotificationManager.IMPORTANCE_HIGH, null, false))
    }

    @Test
    fun `a timer takes over what the user changed in its channel`() {
        val other = timer.withChannelSettings(NotificationManager.IMPORTANCE_DEFAULT, "content://other", false)
        assertEquals(timer.copy(soundUri = "content://other", vibrate = false), other)

        listOf(NotificationManager.IMPORTANCE_NONE, NotificationManager.IMPORTANCE_LOW).forEach {
            val muted = timer.withChannelSettings(it, sound, true)
            assertEquals(timer.copy(soundUri = "silent", vibrate = false), muted)
        }
    }
}
