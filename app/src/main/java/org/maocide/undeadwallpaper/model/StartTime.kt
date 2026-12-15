package org.maocide.undeadwallpaper.model

/**
 * Playhead behaviour on wallpaper (re)activation.
 *
 * Ordinals are load-bearing persisted values: [RESUME]=0 and [RESTART]=1 must
 * never move. The legacy third value (ordinal 2, "Random") was removed upstream;
 * readers must map any out-of-range ordinal — including legacy 2 — to [RESUME]
 * (see `PreferencesManager.getStartTime()`, which uses
 * `StartTime.entries.getOrElse(ordinal) { StartTime.RESUME }`).
 */
enum class StartTime {
    RESUME,
    RESTART
}