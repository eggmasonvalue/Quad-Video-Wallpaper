package org.maocide.undeadwallpaper.service

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StaticErrorOverlayTest {

    private val expectedAspect =
        StaticErrorOverlay.BITMAP_WIDTH.toFloat() / StaticErrorOverlay.BITMAP_HEIGHT.toFloat()

    @Test
    fun `calculateCardQuad preserves aspect ratio and centers on tall portrait viewport`() {
        val quad = StaticErrorOverlay.calculateCardQuad(viewportWidth = 1080, viewportHeight = 2400)
        val width = quad.right - quad.left
        val height = quad.bottom - quad.top

        assertEquals(expectedAspect, width / height, 0.001f)
        assertEquals(540f, (quad.left + quad.right) / 2f, 0.01f)
        assertEquals(1200f, (quad.top + quad.bottom) / 2f, 0.01f)
        assertTrue(quad.left > 0f && quad.right < 1080f)
        assertTrue(quad.top > 0f && quad.bottom < 2400f)
    }

    @Test
    fun `calculateCardQuad preserves aspect ratio and centers on landscape viewport`() {
        val quad = StaticErrorOverlay.calculateCardQuad(viewportWidth = 2400, viewportHeight = 1080)
        val width = quad.right - quad.left
        val height = quad.bottom - quad.top

        assertEquals(expectedAspect, width / height, 0.001f)
        assertEquals(1200f, (quad.left + quad.right) / 2f, 0.01f)
        assertEquals(540f, (quad.top + quad.bottom) / 2f, 0.01f)
        assertTrue(width <= 1080f)
    }

    @Test
    fun `calculateCardQuad returns zero quad on invalid viewport`() {
        val quad = StaticErrorOverlay.calculateCardQuad(viewportWidth = 0, viewportHeight = 2400)
        assertEquals(StaticErrorOverlay.CardQuad(0f, 0f, 0f, 0f), quad)
    }
}
