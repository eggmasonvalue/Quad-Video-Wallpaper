package org.maocide.undeadwallpaper.event

import org.maocide.undeadwallpaper.model.WallpaperSlot

/**
 * In-memory event hierarchy representing internal configuration and state signals.
 * Used by [WallpaperEventBus] to securely communicate between UI and Service without
 * passing through Android OS Broadcast IPC.
 *
 * Slot-scoped events carry the [WallpaperSlot] they apply to; each wallpaper
 * engine ignores events for slots other than the one it is currently showing
 * (home, lock and preview engines can coexist).
 */
sealed interface WallpaperEvent {
    /** The active video of [slot] changed (including being cleared). */
    data class SlotVideoChanged(val slot: WallpaperSlot) : WallpaperEvent

    /** The playback mode of [slot] changed. */
    data class SlotPlaybackModeChanged(val slot: WallpaperSlot) : WallpaperEvent

    /** A slot's playlist was reordered/added to/removed from. Defaults to HOME_LIGHT for legacy bridge emitters. */
    data class PlaylistReordered(val slot: WallpaperSlot = WallpaperSlot.HOME_LIGHT) : WallpaperEvent

    /** Per-video transforms/settings for [fileName] within [slot] changed. */
    data class VideoSettingsChanged(val fileName: String, val slot: WallpaperSlot = WallpaperSlot.HOME_LIGHT) : WallpaperEvent

    /**
     * Material You palette inputs for [slot] changed (custom accent and/or
     * color grading of the slot's color-source video). Upstream carried only
     * `isAnchorVideo`; in this 4-slot fork the event is slot-scoped so each
     * engine reacts only to its own slot. [isAnchorVideo] preserves the
     * upstream gate: engines only republish system colors when the changed
     * video is the slot's anchor/color source.
     */
    data class ThemeColorsChanged(
        val slot: WallpaperSlot = WallpaperSlot.HOME_LIGHT,
        val isAnchorVideo: Boolean = false
    ) : WallpaperEvent

    data object ParallaxChanged : WallpaperEvent
    data object KineticSettingsChanged : WallpaperEvent
    data object StatusBarColorChanged : WallpaperEvent
}
