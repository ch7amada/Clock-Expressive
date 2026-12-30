package org.fossify.clock.services

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GradualVolumeTest {
    @Test
    fun `starts quiet but audible and reaches the full volume after three seconds per step`() {
        val start = gain(volume = 7, seconds = 0)

        assertTrue("$start", start in 0.03f..0.1f)
        assertTrue(gain(volume = 7, seconds = 17) < 1f)
        assertEquals(1f, gain(volume = 7, seconds = 18))
        assertEquals(1f, gain(volume = 7, seconds = 3_600))
    }

    @Test
    fun `never gets quieter`() {
        val gains = (0..20).map { gain(volume = 7, seconds = it) }

        assertEquals(gains.sorted(), gains)
    }

    @Test
    fun `starts at full gain if the volume is as low as it gets`() {
        assertEquals(1f, gain(volume = 1, seconds = 0))
        assertEquals(1f, gain(volume = 0, seconds = 0))
    }

    private fun gain(volume: Int, seconds: Int) =
        gradualGain(volume = volume, maxVolume = 7, elapsedMillis = seconds * 1_000L)
}
