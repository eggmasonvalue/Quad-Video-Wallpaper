package org.maocide.undeadwallpaper.model

import kotlinx.serialization.Serializable

/**
 * Which wallpaper surface a slot targets: the home screen or the lock screen.
 */
enum class SlotTarget {
    HOME, LOCK;

    val opposite: SlotTarget get() = if (this == HOME) LOCK else HOME
}

/**
 * Light/dark UI appearance axis of a slot.
 */
enum class UiModeKind {
    LIGHT, DARK;

    val opposite: UiModeKind get() = if (this == LIGHT) DARK else LIGHT
}

/**
 * One of the four independent wallpaper configurations:
 * Home/Lock crossed with Light/Dark system appearance.
 *
 * Each slot owns its active video, anchor video (for dynamic colors),
 * playback mode, and per-slot [VideoSettings] entries keyed by (slot, fileName),
 * so the same physical video file can be tuned differently per slot.
 */
enum class WallpaperSlot(val target: SlotTarget, val mode: UiModeKind) {
    HOME_LIGHT(SlotTarget.HOME, UiModeKind.LIGHT),
    HOME_DARK(SlotTarget.HOME, UiModeKind.DARK),
    LOCK_LIGHT(SlotTarget.LOCK, UiModeKind.LIGHT),
    LOCK_DARK(SlotTarget.LOCK, UiModeKind.DARK);

    companion object {
        fun of(target: SlotTarget, mode: UiModeKind): WallpaperSlot = entries.first { it.target == target && it.mode == mode }

        fun fromNameOrDefault(name: String?): WallpaperSlot =
            entries.firstOrNull { it.name == name } ?: HOME_LIGHT
    }
}

/**
 * Persisted per-slot playback state. Stored in a single sealed JSON blob
 * (see PreferencesManager); file names are physical file names inside the
 * app's videos directory, not content URIs.
 */
@Serializable
data class SlotState(
    val activeVideoFileName: String? = null,
    val anchorVideoFileName: String? = null,
    val playbackMode: PlaybackMode = PlaybackMode.LOOP
)
