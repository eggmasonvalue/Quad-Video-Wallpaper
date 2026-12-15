package org.maocide.undeadwallpaper.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class StartTimeTest {

    @Test
    fun `ordinals preserved for RESUME and RESTART, RANDOM removed`() {
        assertEquals(0, StartTime.RESUME.ordinal)
        assertEquals(1, StartTime.RESTART.ordinal)
        assertEquals(2, StartTime.entries.size)
    }

    @Test
    fun `legacy ordinal 2 maps safely to RESUME`() {
        // Persisted legacy value 2 was RANDOM; direct indexing would now throw,
        // which is exactly why PreferencesManager.getStartTime() uses getOrElse.
        assertThrows(IndexOutOfBoundsException::class.java) {
            StartTime.entries[2]
        }
        assertEquals(
            StartTime.RESUME,
            StartTime.entries.getOrElse(2) { StartTime.RESUME }
        )
        // Any other out-of-range persisted value also falls back to RESUME.
        assertEquals(
            StartTime.RESUME,
            StartTime.entries.getOrElse(99) { StartTime.RESUME }
        )
        assertEquals(
            StartTime.RESUME,
            StartTime.entries.getOrElse(-1) { StartTime.RESUME }
        )
    }
}
