package org.maocide.undeadwallpaper.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Pins the slot-scoped anchor verification ported from upstream v1.5.1
 * (`resolveVerifiedAnchorFileName`): a stored anchor only wins when it is a
 * plain file name present in the slot's verified playlist.
 */
class PreferencesManagerAnchorTest {

    private val playlist = listOf("video_a.mp4", "video_b.mp4")

    @Test
    fun `listed anchor file name is accepted`() {
        assertEquals(
            "video_a.mp4",
            PreferencesManager.resolveVerifiedSlotFileName("video_a.mp4", playlist)
        )
    }

    @Test
    fun `unlisted anchor file name is rejected`() {
        assertNull(PreferencesManager.resolveVerifiedSlotFileName("video_z.mp4", playlist))
    }

    @Test
    fun `null blank and legacy null string are rejected`() {
        assertNull(PreferencesManager.resolveVerifiedSlotFileName(null, playlist))
        assertNull(PreferencesManager.resolveVerifiedSlotFileName("", playlist))
        assertNull(PreferencesManager.resolveVerifiedSlotFileName("null", playlist))
    }

    @Test
    fun `path separators and dot segments are rejected even when listed`() {
        val hostile = listOf("../video_a.mp4", "..\\video_a.mp4", ".", "..", "sub/video_a.mp4")
        for (name in hostile) {
            assertNull(
                "expected rejection for: $name",
                PreferencesManager.resolveVerifiedSlotFileName(name, playlist + name)
            )
        }
    }

    @Test
    fun `empty playlist rejects every anchor`() {
        assertNull(PreferencesManager.resolveVerifiedSlotFileName("video_a.mp4", emptyList()))
    }
}
