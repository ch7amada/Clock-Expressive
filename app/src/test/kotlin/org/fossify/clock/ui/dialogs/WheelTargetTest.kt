package org.fossify.clock.ui.dialogs

import org.junit.Assert.assertEquals
import org.junit.Test

class WheelTargetTest {
    @Test
    fun `a slow drag rests on the nearest number`() {
        assertEquals(5, wheelTarget(position = 5.4f, distance = 0f, rowHeight = 100, maximum = 59))
        assertEquals(6, wheelTarget(position = 5.9f, distance = 0f, rowHeight = 100, maximum = 59))
        assertEquals(6, wheelTarget(position = 6.1f, distance = 0f, rowHeight = 100, maximum = 59))
    }

    @Test
    fun `a flick passes as many numbers as its way is long`() {
        assertEquals(16, wheelTarget(position = 6.2f, distance = 980f, rowHeight = 100, maximum = 59))
        assertEquals(0, wheelTarget(position = 3.8f, distance = -350f, rowHeight = 100, maximum = 59))
    }

    @Test
    fun `it stops at both ends`() {
        assertEquals(59, wheelTarget(position = 50f, distance = 9_000f, rowHeight = 100, maximum = 59))
        assertEquals(0, wheelTarget(position = 5f, distance = -9_000f, rowHeight = 100, maximum = 59))
    }

    @Test
    fun `without a height it stays`() {
        assertEquals(5, wheelTarget(position = 5f, distance = 500f, rowHeight = 0, maximum = 59))
    }
}
