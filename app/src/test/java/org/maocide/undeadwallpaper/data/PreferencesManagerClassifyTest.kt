package org.maocide.undeadwallpaper.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maocide.undeadwallpaper.model.BackdropMode
import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.model.WallpaperSlot

class PreferencesManagerClassifyTest {

    private val base = VideoSettings(fileName = "clip.mp4", slot = WallpaperSlot.HOME_DARK)

    @Test
    fun `grading emits video changed plus theme only for anchor`() {
        val graded = base.copy(brightness = 1.3f)
        val anchor = PreferencesManager.classifyVideoSettingsChange(base, graded, isAnchorVideo = true)
        assertTrue(anchor.emitVideoSettingsChanged)
        assertTrue(anchor.emitThemeColorsChanged)

        val nonAnchor = PreferencesManager.classifyVideoSettingsChange(base, graded, isAnchorVideo = false)
        assertTrue(nonAnchor.emitVideoSettingsChanged)
        assertFalse(nonAnchor.emitThemeColorsChanged)
    }

    @Test
    fun `accent only emits theme only`() {
        val accented = base.copy(customAccentColor = 0xFFFF0000.toInt())
        val events = PreferencesManager.classifyVideoSettingsChange(base, accented, isAnchorVideo = false)
        assertFalse(events.emitVideoSettingsChanged)
        assertTrue(events.emitThemeColorsChanged)
    }

    @Test
    fun `backdrop emits video changed only`() {
        val backdrop = base.copy(
            backdropMode = BackdropMode.SOLID_COLOR,
            backdropColor = 0xFF0000FF.toInt()
        )
        val events = PreferencesManager.classifyVideoSettingsChange(base, backdrop, isAnchorVideo = true)
        assertTrue(events.emitVideoSettingsChanged)
        assertFalse(events.emitThemeColorsChanged)
    }

    @Test
    fun `metadata only and no-op emit nothing`() {
        val metadata = base.copy(primaryColor = 0xFF123456.toInt(), displayName = "Clip")
        val events = PreferencesManager.classifyVideoSettingsChange(base, metadata, isAnchorVideo = true)
        assertFalse(events.emitVideoSettingsChanged)
        assertFalse(events.emitThemeColorsChanged)

        val noop = PreferencesManager.classifyVideoSettingsChange(base, base, isAnchorVideo = true)
        assertFalse(noop.emitVideoSettingsChanged)
        assertFalse(noop.emitThemeColorsChanged)
    }
}
