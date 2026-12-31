package org.fossify.clock.helpers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class UnsavedChangesTest {
    private val changes = UnsavedChanges<String> { older, newer -> "$older $newer" }

    @Test
    fun `changes add up until they are written`() {
        assertEquals("rang", changes.keep(1, "rang"))
        assertEquals("rang snoozed", changes.keep(1, "snoozed"))
        assertEquals("rang", changes.keep(2, "rang"))

        assertEquals(listOf(1), changes.forgetWritten { listOf(1) })
        assertNull(changes[1])
        assertEquals("rang", changes[2])
        assertEquals("cancelled", changes.keep(1, "cancelled"))
    }

    @Test
    fun `nothing is forgotten if writing fails`() {
        changes.keep(1, "cancelled")
        assertThrows(IllegalStateException::class.java) {
            changes.forgetWritten { throw IllegalStateException("full") }
        }
        assertEquals("cancelled", changes[1])
    }
}
