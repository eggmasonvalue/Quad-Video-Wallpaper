package org.maocide.undeadwallpaper.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.maocide.undeadwallpaper.data.SlotResolver.FallbackKind
import org.maocide.undeadwallpaper.model.SlotTarget
import org.maocide.undeadwallpaper.model.UiModeKind
import org.maocide.undeadwallpaper.model.WallpaperSlot

class SlotResolverTest {

    // Independently specified expected chains (not derived from the implementation):
    // exact -> same target/opposite mode -> opposite target/same mode -> opposite/opposite.
    private val expectedChains: Map<WallpaperSlot, List<WallpaperSlot>> = mapOf(
        WallpaperSlot.HOME_LIGHT to listOf(
            WallpaperSlot.HOME_LIGHT,
            WallpaperSlot.HOME_DARK,
            WallpaperSlot.LOCK_LIGHT,
            WallpaperSlot.LOCK_DARK
        ),
        WallpaperSlot.HOME_DARK to listOf(
            WallpaperSlot.HOME_DARK,
            WallpaperSlot.HOME_LIGHT,
            WallpaperSlot.LOCK_DARK,
            WallpaperSlot.LOCK_LIGHT
        ),
        WallpaperSlot.LOCK_LIGHT to listOf(
            WallpaperSlot.LOCK_LIGHT,
            WallpaperSlot.LOCK_DARK,
            WallpaperSlot.HOME_LIGHT,
            WallpaperSlot.HOME_DARK
        ),
        WallpaperSlot.LOCK_DARK to listOf(
            WallpaperSlot.LOCK_DARK,
            WallpaperSlot.LOCK_LIGHT,
            WallpaperSlot.HOME_DARK,
            WallpaperSlot.HOME_LIGHT
        )
    )

    @Test
    fun `of maps every target-mode pair`() {
        assertEquals(WallpaperSlot.HOME_LIGHT, WallpaperSlot.of(SlotTarget.HOME, UiModeKind.LIGHT))
        assertEquals(WallpaperSlot.HOME_DARK, WallpaperSlot.of(SlotTarget.HOME, UiModeKind.DARK))
        assertEquals(WallpaperSlot.LOCK_LIGHT, WallpaperSlot.of(SlotTarget.LOCK, UiModeKind.LIGHT))
        assertEquals(WallpaperSlot.LOCK_DARK, WallpaperSlot.of(SlotTarget.LOCK, UiModeKind.DARK))
    }

    @Test
    fun `opposite flips both axes`() {
        assertEquals(SlotTarget.LOCK, SlotTarget.HOME.opposite)
        assertEquals(SlotTarget.HOME, SlotTarget.LOCK.opposite)
        assertEquals(UiModeKind.DARK, UiModeKind.LIGHT.opposite)
        assertEquals(UiModeKind.LIGHT, UiModeKind.DARK.opposite)
    }

    @Test
    fun `slot carries its target and mode`() {
        for (slot in WallpaperSlot.entries) {
            assertEquals(slot, WallpaperSlot.of(slot.target, slot.mode))
        }
        assertEquals(SlotTarget.HOME, WallpaperSlot.HOME_DARK.target)
        assertEquals(UiModeKind.DARK, WallpaperSlot.HOME_DARK.mode)
        assertEquals(SlotTarget.LOCK, WallpaperSlot.LOCK_LIGHT.target)
        assertEquals(UiModeKind.LIGHT, WallpaperSlot.LOCK_LIGHT.mode)
    }

    @Test
    fun `fallbackChain order is exact for every requested slot`() {
        for ((requested, expected) in expectedChains) {
            assertEquals(expected, SlotResolver.fallbackChain(requested))
            assertEquals(expected, SlotResolver.fallbackChain(requested.target, requested.mode))
        }
    }

    @Test
    fun `resolve matches expected chain for all 16 populated subsets x 4 requested slots`() {
        val allSlots = WallpaperSlot.entries
        for (mask in 0 until 16) {
            val populated = allSlots.filterIndexed { index, _ -> mask and (1 shl index) != 0 }.toSet()
            for (requested in allSlots) {
                val expected = expectedChains.getValue(requested).firstOrNull { it in populated }
                val actual = SlotResolver.resolve(requested.target, requested.mode) { it in populated }
                assertEquals(
                    "populated=$populated requested=$requested",
                    expected,
                    actual
                )
                val actualFromSlot = SlotResolver.resolve(requested) { it in populated }
                assertEquals(expected, actualFromSlot)
            }
        }
    }

    @Test
    fun `exact slot wins when populated`() {
        val allPopulated = { _: WallpaperSlot -> true }
        for (slot in WallpaperSlot.entries) {
            assertEquals(slot, SlotResolver.resolve(slot.target, slot.mode, allPopulated))
        }
    }

    @Test
    fun `empty exact falls back to same target opposite mode first`() {
        // HOME_LIGHT empty; everything else populated -> HOME_DARK (not a lock slot).
        assertEquals(
            WallpaperSlot.HOME_DARK,
            SlotResolver.resolve(SlotTarget.HOME, UiModeKind.LIGHT) { it != WallpaperSlot.HOME_LIGHT }
        )
        // LOCK_DARK empty -> LOCK_LIGHT.
        assertEquals(
            WallpaperSlot.LOCK_LIGHT,
            SlotResolver.resolve(SlotTarget.LOCK, UiModeKind.DARK) { it != WallpaperSlot.LOCK_DARK }
        )
    }

    @Test
    fun `same target exhausted falls back to opposite target same mode`() {
        val populated = setOf(WallpaperSlot.LOCK_LIGHT, WallpaperSlot.LOCK_DARK)
        assertEquals(
            WallpaperSlot.LOCK_LIGHT,
            SlotResolver.resolve(SlotTarget.HOME, UiModeKind.LIGHT) { it in populated }
        )
        val populatedDark = setOf(WallpaperSlot.LOCK_DARK)
        assertEquals(
            WallpaperSlot.LOCK_DARK,
            SlotResolver.resolve(SlotTarget.HOME, UiModeKind.DARK) { it in populatedDark }
        )
    }

    @Test
    fun `only opposite target opposite mode populated resolves last resort`() {
        assertEquals(
            WallpaperSlot.LOCK_DARK,
            SlotResolver.resolve(SlotTarget.HOME, UiModeKind.LIGHT) { it == WallpaperSlot.LOCK_DARK }
        )
        assertEquals(
            WallpaperSlot.HOME_LIGHT,
            SlotResolver.resolve(SlotTarget.LOCK, UiModeKind.DARK) { it == WallpaperSlot.HOME_LIGHT }
        )
    }

    @Test
    fun `no slot populated resolves null`() {
        assertNull(SlotResolver.resolve(SlotTarget.HOME, UiModeKind.LIGHT) { false })
        assertNull(SlotResolver.resolve(WallpaperSlot.LOCK_DARK) { false })
    }

    @Test
    fun `fallbackKind labels every relationship`() {
        val requested = WallpaperSlot.HOME_LIGHT
        assertEquals(FallbackKind.DIRECT, SlotResolver.fallbackKind(requested, WallpaperSlot.HOME_LIGHT))
        assertEquals(
            FallbackKind.SAME_TARGET_OPPOSITE_MODE,
            SlotResolver.fallbackKind(requested, WallpaperSlot.HOME_DARK)
        )
        assertEquals(
            FallbackKind.OPPOSITE_TARGET_SAME_MODE,
            SlotResolver.fallbackKind(requested, WallpaperSlot.LOCK_LIGHT)
        )
        assertEquals(
            FallbackKind.OPPOSITE_TARGET_OPPOSITE_MODE,
            SlotResolver.fallbackKind(requested, WallpaperSlot.LOCK_DARK)
        )
        assertEquals(FallbackKind.NONE, SlotResolver.fallbackKind(requested, null))
    }

    @Test
    fun `resolveWithFallback reports directness for UI display`() {
        val direct = SlotResolver.resolveWithFallback(WallpaperSlot.HOME_DARK) { true }
        assertTrue(direct.isDirect)
        assertEquals(WallpaperSlot.HOME_DARK, direct.resolvedSlot)
        assertEquals(FallbackKind.DIRECT, direct.fallback)
        assertEquals("Home Dark (direct)", direct.describe())

        val sameTarget = SlotResolver.resolveWithFallback(SlotTarget.HOME, UiModeKind.LIGHT) {
            it == WallpaperSlot.HOME_DARK
        }
        assertEquals(false, sameTarget.isDirect)
        assertEquals(WallpaperSlot.HOME_DARK, sameTarget.resolvedSlot)
        assertEquals(FallbackKind.SAME_TARGET_OPPOSITE_MODE, sameTarget.fallback)
        assertEquals("Falling back to Home Dark", sameTarget.describe())

        val oppositeTarget = SlotResolver.resolveWithFallback(SlotTarget.LOCK, UiModeKind.DARK) {
            it == WallpaperSlot.HOME_DARK
        }
        assertEquals(FallbackKind.OPPOSITE_TARGET_SAME_MODE, oppositeTarget.fallback)
        assertEquals("Falling back to Home Dark", oppositeTarget.describe())

        val lastResort = SlotResolver.resolveWithFallback(SlotTarget.LOCK, UiModeKind.LIGHT) {
            it == WallpaperSlot.HOME_DARK
        }
        assertEquals(FallbackKind.OPPOSITE_TARGET_OPPOSITE_MODE, lastResort.fallback)
        assertEquals("Falling back to Home Dark", lastResort.describe())

        val empty = SlotResolver.resolveWithFallback(WallpaperSlot.HOME_LIGHT) { false }
        assertEquals(null, empty.resolvedSlot)
        assertEquals(FallbackKind.NONE, empty.fallback)
        assertEquals("No video set", empty.describe())
    }

    @Test
    fun `resolution keeps the requested slot`() {
        val resolution = SlotResolver.resolveWithFallback(SlotTarget.LOCK, UiModeKind.LIGHT) { true }
        assertEquals(WallpaperSlot.LOCK_LIGHT, resolution.requestedSlot)
    }
}
