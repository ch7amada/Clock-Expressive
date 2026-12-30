package org.fossify.clock.helpers

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TimerWakeUpTest {
    @Test
    fun `an alarm clock is used only where Doze would delay the timer`() {
        val soon = 3 * 60_000L
        assertTrue(needsAlarmClock(sdk = 26, inUse = false, delay = soon))
        assertTrue(needsAlarmClock(sdk = 30, inUse = false, delay = soon))
        assertFalse("device in use", needsAlarmClock(sdk = 30, inUse = true, delay = soon))
        assertFalse("beyond the limit", needsAlarmClock(sdk = 30, inUse = false, delay = 9 * 60_000L))
        assertFalse("quota per hour", needsAlarmClock(sdk = 31, inUse = false, delay = soon))
    }
}
