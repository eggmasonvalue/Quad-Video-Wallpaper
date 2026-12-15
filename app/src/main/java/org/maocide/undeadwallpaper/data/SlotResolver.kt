package org.maocide.undeadwallpaper.data

import org.maocide.undeadwallpaper.model.SlotTarget
import org.maocide.undeadwallpaper.model.UiModeKind
import org.maocide.undeadwallpaper.model.WallpaperSlot

/**
 * Pure, unit-testable resolver implementing the exact 4-slot fallback chain:
 *
 * 1. Exact slot                  (target, mode)
 * 2. Same target, opposite mode  (target, mode.opposite)
 * 3. Opposite target, same mode  (target.opposite, mode)
 * 4. Opposite target, opposite mode (target.opposite, mode.opposite)
 * 5. Null — no slot has any content; callers render a neutral empty frame.
 *
 * A slot is never resolved to while it is empty as long as any populated
 * fallback exists. [hasContent] is supplied by the caller (typically
 * PreferencesManager: slot has an active video or playlist entries).
 */
object SlotResolver {

    /** How a resolved slot relates to the requested slot. */
    enum class FallbackKind {
        /** The exact requested slot is populated. */
        DIRECT,

        /** Same target, opposite light/dark mode. */
        SAME_TARGET_OPPOSITE_MODE,

        /** Opposite target, same light/dark mode. */
        OPPOSITE_TARGET_SAME_MODE,

        /** Opposite target and opposite mode (last resort). */
        OPPOSITE_TARGET_OPPOSITE_MODE,

        /** No slot has content. */
        NONE
    }

    /**
     * Result of a resolution, including enough context for UI display
     * ("directly set" vs "falling back to …").
     */
    data class Resolution(
        val requestedSlot: WallpaperSlot,
        val resolvedSlot: WallpaperSlot?,
        val fallback: FallbackKind
    ) {
        val isDirect: Boolean get() = fallback == FallbackKind.DIRECT

        /** Human-readable label for UI badges, e.g. "Lock Light" or "Falling back to Home Dark". */
        fun describe(): String = when (fallback) {
            FallbackKind.DIRECT -> "${label(requestedSlot)} (direct)"
            FallbackKind.NONE -> "No video set"
            else -> "Falling back to ${label(resolvedSlot!!)}"
        }

        companion object {
            fun label(slot: WallpaperSlot): String = when (slot) {
                WallpaperSlot.HOME_LIGHT -> "Home Light"
                WallpaperSlot.HOME_DARK -> "Home Dark"
                WallpaperSlot.LOCK_LIGHT -> "Lock Light"
                WallpaperSlot.LOCK_DARK -> "Lock Dark"
            }
        }
    }

    /** The ordered fallback chain for a (target, mode) request, first candidate first. */
    fun fallbackChain(target: SlotTarget, mode: UiModeKind): List<WallpaperSlot> = listOf(
        WallpaperSlot.of(target, mode),
        WallpaperSlot.of(target, mode.opposite),
        WallpaperSlot.of(target.opposite, mode),
        WallpaperSlot.of(target.opposite, mode.opposite)
    )

    fun fallbackChain(requested: WallpaperSlot): List<WallpaperSlot> =
        fallbackChain(requested.target, requested.mode)

    /**
     * Classify [resolved] relative to [requested]; null resolved means [FallbackKind.NONE].
     */
    fun fallbackKind(requested: WallpaperSlot, resolved: WallpaperSlot?): FallbackKind {
        if (resolved == null) return FallbackKind.NONE
        return when {
            resolved == requested -> FallbackKind.DIRECT
            resolved.target == requested.target && resolved.mode != requested.mode ->
                FallbackKind.SAME_TARGET_OPPOSITE_MODE
            resolved.target != requested.target && resolved.mode == requested.mode ->
                FallbackKind.OPPOSITE_TARGET_SAME_MODE
            else -> FallbackKind.OPPOSITE_TARGET_OPPOSITE_MODE
        }
    }

    /**
     * Resolve the slot that should actually be displayed for ([target], [mode]).
     * Returns null when no slot has content.
     */
    fun resolve(target: SlotTarget, mode: UiModeKind, hasContent: (WallpaperSlot) -> Boolean): WallpaperSlot? {
        return fallbackChain(target, mode).firstOrNull { hasContent(it) }
    }

    fun resolve(requested: WallpaperSlot, hasContent: (WallpaperSlot) -> Boolean): WallpaperSlot? =
        resolve(requested.target, requested.mode, hasContent)

    /**
     * Resolve and also explain the outcome (direct vs falling back to another slot)
     * for UI display.
     */
    fun resolveWithFallback(
        target: SlotTarget,
        mode: UiModeKind,
        hasContent: (WallpaperSlot) -> Boolean
    ): Resolution {
        val requested = WallpaperSlot.of(target, mode)
        val resolved = resolve(requested, hasContent)
        return Resolution(requested, resolved, fallbackKind(requested, resolved))
    }

    fun resolveWithFallback(
        requested: WallpaperSlot,
        hasContent: (WallpaperSlot) -> Boolean
    ): Resolution = resolveWithFallback(requested.target, requested.mode, hasContent)
}
