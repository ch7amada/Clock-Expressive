package org.fossify.clock.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerNotificationHelperTest {
    private val sound = "content://media/internal/audio/media/42?title=Beep_Once"

    @Test
    fun `timers share a channel only if sound and vibration are the same`() {
        assertEquals(finishedTimerChannelId(sound, true), finishedTimerChannelId(sound, true))
        assertNotEquals(finishedTimerChannelId(sound, true), finishedTimerChannelId(sound, false))
        assertNotEquals(finishedTimerChannelId(sound, true), finishedTimerChannelId("$sound&x", true))
    }

    @Test
    fun `only channels of finished timers are cleaned up`() {
        assertTrue(isFinishedTimerChannel(finishedTimerChannelId("silent", false)))
        assertTrue(isFinishedTimerChannel("simple_timer_channel_${sound}_1700000000000"))
        listOf("simple_alarm_timer", "simple_alarm_stopwatch", ALARM_NOTIFICATION_CHANNEL_ID).forEach {
            assertFalse(isFinishedTimerChannel(it))
        }
    }

    @Test
    fun `an old channel belongs to a timer with its sound`() {
        assertTrue(isOldTimerChannel("simple_timer_channel_${sound}_1700000000000", sound))
        assertTrue(isOldTimerChannel("simple_timer_channel__1700000000000", "silent"))
        assertFalse(isOldTimerChannel("simple_timer_channel_${sound}_1700000000000", "silent"))
        assertFalse(isOldTimerChannel(finishedTimerChannelId(sound, true), sound))
    }
}
