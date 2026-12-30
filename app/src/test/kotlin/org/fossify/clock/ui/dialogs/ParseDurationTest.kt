package org.fossify.clock.ui.dialogs

import org.fossify.clock.helpers.MAX_REMINDER_SECS
import org.fossify.clock.helpers.MAX_SNOOZE_MINUTES
import org.fossify.commons.helpers.HOUR_SECONDS
import org.fossify.commons.helpers.MINUTE_SECONDS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParseDurationTest {
    @Test
    fun `accepts everything up to the limit`() {
        assertEquals(1, parseDuration("1", 1, MAX_REMINDER_SECS))
        assertEquals(3 * HOUR_SECONDS, parseDuration("3", HOUR_SECONDS, MAX_REMINDER_SECS))
        assertEquals(12 * HOUR_SECONDS, parseDuration("720", MINUTE_SECONDS, MAX_SNOOZE_MINUTES * MINUTE_SECONDS))
    }

    @Test
    fun `rejects what is empty, zero or longer`() {
        assertNull(parseDuration("", MINUTE_SECONDS, MAX_REMINDER_SECS))
        assertNull(parseDuration("0", MINUTE_SECONDS, MAX_REMINDER_SECS))
        assertNull(parseDuration("4", HOUR_SECONDS, MAX_REMINDER_SECS))
        assertNull(parseDuration("99999999999", 1, MAX_REMINDER_SECS))
    }
}
