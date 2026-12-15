package org.maocide.undeadwallpaper

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.maocide.undeadwallpaper.model.BackdropMode
import org.maocide.undeadwallpaper.model.ScalingMode
import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.model.WallpaperSlot
import org.maocide.undeadwallpaper.utils.ColorMathHelper

@RunWith(AndroidJUnit4::class)
class VideoSettingsTest {

    @Test
    fun testHasSameVisualTransformsAs() {
        val baseSettings = VideoSettings(
            fileName = "video1.mp4",
            scalingMode = ScalingMode.FILL,
            positionX = 0.5f,
            positionY = 0.5f,
            zoom = 1.0f,
            rotation = 0.0f,
            brightness = 1.0f,
            displayName = "Video 1"
        )

        val identicalVisuals = baseSettings.copy(
            fileName = "video2.mp4",
            displayName = "Video 2" // Different metadata, but visual transforms are identical
        )
        assertTrue("Settings with only non-visual differences should match", baseSettings.hasSameVisualTransformsAs(identicalVisuals, isBackdropVisible = true))

        val differentScaling = baseSettings.copy(scalingMode = ScalingMode.FIT)
        assertFalse("Different scaling mode should not match", baseSettings.hasSameVisualTransformsAs(differentScaling, isBackdropVisible = true))

        val differentZoom = baseSettings.copy(zoom = 1.5f)
        assertFalse("Different zoom should not match", baseSettings.hasSameVisualTransformsAs(differentZoom, isBackdropVisible = true))

        val differentPan = baseSettings.copy(positionX = 0.0f)
        assertFalse("Different panning should not match", baseSettings.hasSameVisualTransformsAs(differentPan, isBackdropVisible = true))

        val differentBrightness = baseSettings.copy(brightness = 0.5f)
        assertFalse("Different brightness should not match", baseSettings.hasSameVisualTransformsAs(differentBrightness, isBackdropVisible = true))

        val differentContrast = baseSettings.copy(contrast = 1.2f)
        assertFalse("Different contrast should not match", baseSettings.hasSameVisualTransformsAs(differentContrast, isBackdropVisible = true))

        val differentSaturation = baseSettings.copy(saturation = 0.0f)
        assertFalse("Different saturation should not match", baseSettings.hasSameVisualTransformsAs(differentSaturation, isBackdropVisible = true))
    }

    @Test
    fun testBackdropDefaultsAndResetPreservesSlot() {
        val defaults = VideoSettings(fileName = "clip.mp4")
        assertEquals(BackdropMode.AMBIENT_BLUR, defaults.backdropMode)
        assertEquals(ColorMathHelper.DEFAULT_BACKDROP_COLOR, defaults.backdropColor)
        assertNull(defaults.customAccentColor)
        assertEquals(WallpaperSlot.HOME_LIGHT, defaults.slot)

        val customized = defaults.copy(
            slot = WallpaperSlot.LOCK_DARK,
            zoom = 1.8f,
            backdropMode = BackdropMode.SOLID_COLOR,
            backdropColor = 0xFF112233.toInt(),
            customAccentColor = 0xFF445566.toInt(),
            primaryColor = 0xFF778899.toInt()
        )
        assertTrue(customized.hasUserCustomizations())
        val reset = customized.resetUserCustomizations()
        assertEquals(WallpaperSlot.LOCK_DARK, reset.slot)
        assertEquals(BackdropMode.AMBIENT_BLUR, reset.backdropMode)
        assertNull(reset.customAccentColor)
        assertEquals(0xFF778899.toInt(), reset.primaryColor)
        assertFalse(reset.hasUserCustomizations())
    }

    @Test
    fun testHasSameVisualTransformsAsBackdropVisibility() {
        val ambient = VideoSettings(fileName = "a.mp4", backdropMode = BackdropMode.AMBIENT_BLUR)
        val solid = ambient.copy(
            fileName = "b.mp4",
            backdropMode = BackdropMode.SOLID_COLOR,
            backdropColor = ColorMathHelper.DEFAULT_BACKDROP_COLOR
        )
        assertFalse(ambient.hasSameVisualTransformsAs(solid, isBackdropVisible = true))
        assertTrue(ambient.hasSameVisualTransformsAs(solid, isBackdropVisible = false))
        assertTrue(solid.hasSameVisualTransformsAs(solid.copy(fileName = "c.mp4"), isBackdropVisible = true))
        assertFalse(
            solid.hasSameVisualTransformsAs(
                solid.copy(fileName = "d.mp4", backdropColor = 0xFF6750A4.toInt()),
                isBackdropVisible = true
            )
        )
    }

    @Test
    fun testGetEffectiveDisplayName() {
        val settingsWithDisplay = VideoSettings(
            fileName = "video_uuid_123.mp4",
            displayName = "My Cool Video.mp4"
        )
        assertEquals("My Cool Video.mp4", settingsWithDisplay.getEffectiveDisplayName())

        val settingsWithoutDisplay = VideoSettings(
            fileName = "video_uuid_123.mp4",
            displayName = null
        )
        assertEquals("video_uuid_123.mp4", settingsWithoutDisplay.getEffectiveDisplayName())
    }
}
