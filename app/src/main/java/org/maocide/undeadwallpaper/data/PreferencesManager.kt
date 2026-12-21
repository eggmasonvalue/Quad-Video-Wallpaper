package org.maocide.undeadwallpaper.data

import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.os.Environment
import android.os.UserManager
import androidx.core.content.edit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import org.maocide.undeadwallpaper.model.KineticEffectType
import org.maocide.undeadwallpaper.model.PlaybackMode
import org.maocide.undeadwallpaper.model.ScalingMode
import org.maocide.undeadwallpaper.model.SlotTarget
import org.maocide.undeadwallpaper.model.SlotState
import org.maocide.undeadwallpaper.model.StartTime
import org.maocide.undeadwallpaper.model.UiModeKind
import org.maocide.undeadwallpaper.model.StatusBarColor
import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.model.WallpaperSlot
import org.maocide.undeadwallpaper.event.WallpaperEvent
import org.maocide.undeadwallpaper.event.WallpaperEventBus
import org.maocide.undeadwallpaper.utils.FileLogger
import java.io.File
import kotlinx.serialization.Serializable

/**
 * Serialized form of the per-slot store: the 4 slots' [SlotState] plus the
 * slot the system wallpaper preview should show. Sealed (HMAC) together
 * with the playlist JSON — see [PreferencesManager].
 * Entries are stored as a list sorted by slot ordinal for a canonical encoding.
 */
@Serializable
data class SlotSettingsBlob(
    val previewSlot: WallpaperSlot = WallpaperSlot.HOME_LIGHT,
    val slots: List<SlotEntry> = emptyList()
) {
    @Serializable
    data class SlotEntry(val slot: WallpaperSlot, val state: SlotState)

    fun stateFor(slot: WallpaperSlot): SlotState =
        slots.firstOrNull { it.slot == slot }?.state ?: SlotState()

    fun withState(slot: WallpaperSlot, state: SlotState): SlotSettingsBlob {
        val updated = slots.filter { it.slot != slot } + SlotEntry(slot, state)
        return copy(slots = updated.sortedBy { it.slot.ordinal })
    }
}

/**
 * Manages SharedPreferences for the application.
 *
 * Integrity model: the playlist JSON and the per-slot settings blob are
 * HMAC-sealed (ConfigChecksumHelper V2) and are ALWAYS written together in
 * a single atomic `SharedPreferences.Editor.commit()` under the
 * process-wide [prefsLock]. The engine (playback thread), UI and IO
 * maintenance threads each construct their own PreferencesManager, so the
 * lock is shared via the companion object — a torn payload/CRC pair can
 * never be observed, which previously wiped the whole configuration.
 *
 * Per-slot state (active video, anchor video, playback mode) lives in the
 * sealed blob; per-video transforms live in the playlist JSON keyed by
 * (slot, fileName). Legacy global accessors are thin bridges onto
 * [WallpaperSlot.HOME_LIGHT] for the not-yet-replaced UI.
 */
class PreferencesManager(private val context: Context, prefsName: String = PREFS_NAME) {

    private val sharedPrefs: SharedPreferences =
        context.getSharedPreferences(prefsName, Context.MODE_PRIVATE)

    private val jsonParser = Json { ignoreUnknownKeys = true }

    // Guarded by prefsLock.
    private var cachedPlaylistSettingsString: String? = null
    private var cachedPlaylistSettings: List<VideoSettings>? = null

    private val checksumHelper = ConfigChecksumHelper()

    companion object {
        /** Process-wide lock: every sealed read/write is synchronized on this single monitor. */
        private val prefsLock = Any()

        private const val TAG = "PreferencesManager"
        private const val PREFS_NAME = "DEFAULT"
        private const val VIDEOS_DIR_NAME = "videos"

        // Legacy global keys, read once during migration into the slot store.
        private const val KEY_VIDEO_URI = "video_uri"
        private const val KEY_ANCHOR_VIDEO_URI = "anchor_video_uri"
        private const val KEY_PLAYBACK_MODE = "playback_mode"
        private const val KEY_RECENT_FILES_LIST = "recent_files_list"
        private const val KEY_SCALING_MODE = "scaling_mode"
        private const val KEY_POSITION_X = "video_position_x"
        private const val KEY_POSITION_Y = "video_position_y"
        private const val KEY_ZOOM = "video_zoom"
        private const val KEY_BRIGHTNESS = "video_brightness"
        private const val KEY_ROTATION = "video_rotation"

        private const val KEY_PLAYLIST_SETTINGS = "playlist_settings"
        private const val KEY_SLOT_SETTINGS = "slot_settings_v2"
        private const val KEY_ACTIVE_PAGE = "active_page"

        private const val KEY_LOGGING_ENABLED = "logging_enabled"
        private const val KEY_STATUSBAR_COLOR = "statusbar_color"
        private const val KEY_START_TIME = "start_time"
        private const val KEY_PARALLAX_ENABLED = "parallax_enabled"
        private const val KEY_PARALLAX_STRENGTH = "parallax_strength"
        private const val KEY_FLOATING_PREVIEW_ENABLED = "floating_preview_enabled"
        private const val KEY_KINETIC_EFFECT_TYPE = "kinetic_effect_type"
        private const val KEY_KINETIC_INTENSITY = "kinetic_intensity"
        private const val KEY_KINETIC_HAPTICS_ENABLED = "kinetic_haptics_enabled"

        const val KEY_RAW_SCREEN_LONG_SIDE = "raw_screen_long_side"
        const val KEY_RAW_SCREEN_SHORT_SIDE = "raw_screen_short_side"

        /** One-time gate for bundled default-video seeding (Phase 2). Dedicated key, never inferred from active/playlist state. */
        const val KEY_DEFAULT_VIDEOS_SEEDED = "default_videos_seeded_v1"

        /** Event classification for a persisted per-video settings change. */
        data class VideoSettingsChangeEvents(
            val emitVideoSettingsChanged: Boolean,
            val emitThemeColorsChanged: Boolean
        )

        /**
         * Splits a settings diff into the two bus events (upstream 4530381 adaptation):
         * - grading (brightness/contrast/saturation) -> [VideoSettingsChangeEvents.emitVideoSettingsChanged]
         *   plus a theme event when the changed video is the slot's anchor;
         * - accent-only (`customAccentColor`) -> theme event only (accent never affects GL geometry);
         * - backdrop (mode/color) -> [VideoSettingsChangeEvents.emitVideoSettingsChanged] only;
         * - other visual transforms (scale/pan/zoom/rotation/flip) -> video-settings event only;
         * - metadata-only -> no events.
         */
        /**
         * Slot-scoped adaptation of upstream v1.5.1 `resolveVerifiedAnchorFileName`:
         * returns [storedFileName] only when it is a plain file name (no separators,
         * no dot segments) present in [slotPlaylistFileNames]; otherwise null.
         * The slot blob stores file names rather than raw URIs, so no URI parsing
         * is needed — but membership verification still guards against a stale or
         * tampered anchor pointing the color source at an unlisted file.
         */
        internal fun resolveVerifiedSlotFileName(
            storedFileName: String?,
            slotPlaylistFileNames: Collection<String>
        ): String? {
            if (storedFileName.isNullOrBlank() || storedFileName == "null") return null
            if (storedFileName == "." || storedFileName == "..") return null
            if (storedFileName.contains('/') || storedFileName.contains('\\')) return null
            return storedFileName.takeIf { it in slotPlaylistFileNames }
        }

        internal fun classifyVideoSettingsChange(
            previous: VideoSettings,
            updated: VideoSettings,
            isAnchorVideo: Boolean
        ): VideoSettingsChangeEvents {
            val gradingChanged = previous.brightness != updated.brightness ||
                previous.contrast != updated.contrast ||
                previous.saturation != updated.saturation
            val accentChanged = previous.customAccentColor != updated.customAccentColor
            val backdropChanged = previous.backdropMode != updated.backdropMode ||
                previous.backdropColor != updated.backdropColor
            val visualChanged = gradingChanged || backdropChanged ||
                previous.scalingMode != updated.scalingMode ||
                previous.positionX != updated.positionX ||
                previous.positionY != updated.positionY ||
                previous.zoom != updated.zoom ||
                previous.rotation != updated.rotation ||
                previous.flipHorizontal != updated.flipHorizontal ||
                previous.flipVertical != updated.flipVertical
            return VideoSettingsChangeEvents(
                emitVideoSettingsChanged = visualChanged,
                emitThemeColorsChanged = accentChanged || (gradingChanged && isAnchorVideo)
            )
        }
    }

    init {
        if (isUserUnlocked()) {
            synchronized(prefsLock) {
                // A key must exist before any sealed write (migrations included).
                checksumHelper.generateHardwareKey()
                migrateSlotSeal()
                migrateToPerVideoSettings()
                migrateParallaxSettings()
                cleanupLegacyGlobalKeys()
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Direct Boot guard
    // ---------------------------------------------------------------------------------------------

    /**
     * True once credential-encrypted storage is available. Before unlock,
     * sealed reads return empty/defaults and writes are dropped instead of
     * tripping the corruption path against inaccessible storage.
     */
    private fun isUserUnlocked(): Boolean = try {
        (context.getSystemService(Context.USER_SERVICE) as? UserManager)?.isUserUnlocked ?: true
    } catch (_: Exception) {
        true
    }

    // ---------------------------------------------------------------------------------------------
    // Sealed store internals (all require prefsLock held)
    // ---------------------------------------------------------------------------------------------

    private data class SealedSnapshot(
        val playlist: List<VideoSettings>,
        val blob: SlotSettingsBlob
    )

    private fun rawPlaylistJsonLocked(): String? = sharedPrefs.getString(KEY_PLAYLIST_SETTINGS, null)

    private fun rawSlotJsonLocked(): String? = sharedPrefs.getString(KEY_SLOT_SETTINGS, null)

    private fun parseSlotBlobLocked(json: String?): SlotSettingsBlob {
        if (json.isNullOrBlank()) return SlotSettingsBlob()
        return try {
            jsonParser.decodeFromString<SlotSettingsBlob>(json)
        } catch (_: Exception) {
            SlotSettingsBlob()
        }
    }

    private fun readSlotBlobRawLocked(): SlotSettingsBlob = parseSlotBlobLocked(rawSlotJsonLocked())

    /**
     * Single atomic sealed write: playlist + slot blob + fresh HMAC, one commit.
     * Pass the exact playlist JSON string that should be stored (null removes the key).
     */
    private fun writeSealedLocked(playlistJson: String?, blob: SlotSettingsBlob) {
        val canonicalBlob = blob.copy(slots = blob.slots.sortedBy { it.slot.ordinal })
        val slotJson = jsonParser.encodeToString(canonicalBlob)
        val seal = checksumHelper.computeChecksumV2(playlistJson, slotJson)
        sharedPrefs.edit(commit = true) {
            if (playlistJson == null) {
                remove(KEY_PLAYLIST_SETTINGS)
            } else {
                putString(KEY_PLAYLIST_SETTINGS, playlistJson)
            }
            putString(KEY_SLOT_SETTINGS, slotJson)
            putString(ConfigChecksumHelper.KEY_CONFIG_CRC, seal)
        }
    }

    private fun savePlaylistLocked(playlist: List<VideoSettings>) {
        val jsonString = jsonParser.encodeToString(playlist)
        cachedPlaylistSettingsString = jsonString
        cachedPlaylistSettings = playlist
        writeSealedLocked(jsonString, readSlotBlobRawLocked())
    }

    private fun verifySealLocked(): Boolean {
        val storedChecksum = sharedPrefs.getString(ConfigChecksumHelper.KEY_CONFIG_CRC, null)
        return checksumHelper.verifyChecksumV2(rawPlaylistJsonLocked(), rawSlotJsonLocked(), storedChecksum)
    }

    /** Verified snapshot of both sealed payloads. Caller must hold [prefsLock]. */
    private fun readSealedSnapshotLocked(): SealedSnapshot {
        if (!verifySealLocked()) {
            FileLogger.e(TAG, "Config checksum mismatch, restoring defaults.")
            resetCorruptedPrefsLocked()
            return SealedSnapshot(emptyList(), SlotSettingsBlob())
        }
        val playlistJson = rawPlaylistJsonLocked()
        val playlist: List<VideoSettings> = when {
            playlistJson.isNullOrBlank() -> {
                cachedPlaylistSettingsString = null
                cachedPlaylistSettings = null
                emptyList()
            }
            playlistJson == cachedPlaylistSettingsString && cachedPlaylistSettings != null ->
                cachedPlaylistSettings!!
            else -> try {
                val decoded = jsonParser.decodeFromString<List<VideoSettings>>(playlistJson)
                cachedPlaylistSettingsString = playlistJson
                cachedPlaylistSettings = decoded
                decoded
            } catch (_: Exception) {
                emptyList()
            }
        }
        return SealedSnapshot(playlist, parseSlotBlobLocked(rawSlotJsonLocked()))
    }

    private fun resetCorruptedPrefsLocked() {
        checksumHelper.generateHardwareKey()
        val seal = checksumHelper.computeChecksumV2(null, null)
        sharedPrefs.edit(commit = true) {
            remove(KEY_PLAYLIST_SETTINGS)
            remove(KEY_SLOT_SETTINGS)
            remove(KEY_VIDEO_URI)
            remove(KEY_ANCHOR_VIDEO_URI)
            remove(KEY_PLAYBACK_MODE)
            remove(KEY_ACTIVE_PAGE)
            putString(ConfigChecksumHelper.KEY_CONFIG_CRC, seal)
        }
        cachedPlaylistSettingsString = null
        cachedPlaylistSettings = null
    }

    private fun updateSlotLocked(slot: WallpaperSlot, transform: (SlotState) -> SlotState) {
        val blob = readSlotBlobRawLocked()
        val updated = transform(blob.stateFor(slot))
        writeSealedLocked(rawPlaylistJsonLocked(), blob.withState(slot, updated))
    }

    // ---------------------------------------------------------------------------------------------
    // Migrations (lock held)
    // ---------------------------------------------------------------------------------------------

    /**
     * Brings the sealed store to V2: seeds the slot blob from legacy global
     * keys on upgrade, upgrades a V1 seal, or resets on genuine corruption.
     */
    private fun migrateSlotSeal() {
        val rawSlotJson = rawSlotJsonLocked()
        val storedChecksum = sharedPrefs.getString(ConfigChecksumHelper.KEY_CONFIG_CRC, null)
        when {
            rawSlotJson == null && storedChecksum == null -> {
                // Fresh install or pre-seal upgrade: seed slots from legacy globals (if any) and seal V2.
                writeSealedLocked(rawPlaylistJsonLocked(), seedBlobFromLegacyLocked())
            }
            rawSlotJson == null -> {
                // Pre-slot install with a V1 seal over (playlist, legacy active URI).
                val legacyActive = sharedPrefs.getString(KEY_VIDEO_URI, null)
                if (checksumHelper.verifyChecksum(rawPlaylistJsonLocked(), legacyActive, storedChecksum)) {
                    writeSealedLocked(rawPlaylistJsonLocked(), seedBlobFromLegacyLocked())
                } else {
                    FileLogger.e(TAG, "Legacy config checksum mismatch on upgrade, restoring defaults.")
                    resetCorruptedPrefsLocked()
                }
            }
            storedChecksum == null -> {
                FileLogger.e(TAG, "Config checksum missing, restoring defaults.")
                resetCorruptedPrefsLocked()
            }
            else -> {
                if (!checksumHelper.verifyChecksumV2(rawPlaylistJsonLocked(), rawSlotJson, storedChecksum)) {
                    FileLogger.e(TAG, "Config checksum mismatch on boot, restoring defaults.")
                    resetCorruptedPrefsLocked()
                }
            }
        }
    }

    private fun seedBlobFromLegacyLocked(): SlotSettingsBlob {
        val activeFileName = fileNameFromUriString(sharedPrefs.getString(KEY_VIDEO_URI, null))
        val anchorFileName = fileNameFromUriString(sharedPrefs.getString(KEY_ANCHOR_VIDEO_URI, null))
            ?: activeFileName
        val playbackMode = PlaybackMode.entries.getOrElse(
            sharedPrefs.getInt(KEY_PLAYBACK_MODE, PlaybackMode.LOOP.ordinal)
        ) { PlaybackMode.LOOP }
        if (activeFileName == null && anchorFileName == null && playbackMode == PlaybackMode.LOOP) {
            return SlotSettingsBlob()
        }
        val state = SlotState(
            activeVideoFileName = activeFileName,
            anchorVideoFileName = anchorFileName,
            playbackMode = playbackMode
        )
        return SlotSettingsBlob().withState(WallpaperSlot.HOME_LIGHT, state)
    }

    private fun cleanupLegacyGlobalKeys() {
        sharedPrefs.edit(commit = true) {
            remove(KEY_VIDEO_URI)
            remove(KEY_ANCHOR_VIDEO_URI)
            remove(KEY_PLAYBACK_MODE)
        }
    }

    private fun migrateParallaxSettings() {
        if (sharedPrefs.contains(KEY_PARALLAX_STRENGTH)) {
            val current = sharedPrefs.getFloat(KEY_PARALLAX_STRENGTH, 0.4f)
            if (current > 1.5f) {
                sharedPrefs.edit { putFloat(KEY_PARALLAX_STRENGTH, 0.4f) }
            }
        }
    }

    private fun migrateToPerVideoSettings() {
        // If the playlist settings already exist, migration is complete.
        if (sharedPrefs.contains(KEY_PLAYLIST_SETTINGS)) {
            return
        }

        val legacyListString = sharedPrefs.getString(KEY_RECENT_FILES_LIST, null)
        val legacyUri = sharedPrefs.getString(KEY_VIDEO_URI, null)

        if (legacyListString == null && legacyUri == null) {
            return
        }

        val scalingModeOrdinal = sharedPrefs.getInt(KEY_SCALING_MODE, ScalingMode.FILL.ordinal)
        val scalingMode = ScalingMode.entries.getOrElse(scalingModeOrdinal) { ScalingMode.FILL }
        val positionX = sharedPrefs.getFloat(KEY_POSITION_X, 0.0f)
        val positionY = sharedPrefs.getFloat(KEY_POSITION_Y, 0.0f)
        val zoom = sharedPrefs.getFloat(KEY_ZOOM, 1.0f)
        val rotation = sharedPrefs.getFloat(KEY_ROTATION, 0.0f)
        val brightness = sharedPrefs.getFloat(KEY_BRIGHTNESS, 1.0f)

        val newPlaylistSettings = mutableListOf<VideoSettings>()
        val activeFileName = fileNameFromUriString(legacyUri)
        var activeFileAdded = false

        if (legacyListString != null) {
            try {
                val fileNames = jsonParser.decodeFromString<List<String>>(legacyListString)
                for (fileName in fileNames) {
                    if (fileName == activeFileName) {
                        newPlaylistSettings.add(
                            VideoSettings(
                                fileName = fileName,
                                scalingMode = scalingMode,
                                positionX = positionX,
                                positionY = positionY,
                                zoom = zoom,
                                rotation = rotation,
                                brightness = brightness
                            )
                        )
                        activeFileAdded = true
                    } else {
                        newPlaylistSettings.add(VideoSettings(fileName = fileName))
                    }
                }
            } catch (_: Exception) {
                // Ignore parsing errors and fall back to single URI if applicable
            }
        }

        if (!activeFileAdded && activeFileName != null) {
            newPlaylistSettings.add(
                VideoSettings(
                    fileName = activeFileName,
                    scalingMode = scalingMode,
                    positionX = positionX,
                    positionY = positionY,
                    zoom = zoom,
                    rotation = rotation,
                    brightness = brightness
                )
            )
        }

        savePlaylistSettings(newPlaylistSettings)

        sharedPrefs.edit {
            remove(KEY_RECENT_FILES_LIST)
            remove(KEY_SCALING_MODE)
            remove(KEY_POSITION_X)
            remove(KEY_POSITION_Y)
            remove(KEY_ZOOM)
            remove(KEY_ROTATION)
            remove(KEY_BRIGHTNESS)
            remove("video_speed")
            remove("video_audio_enabled")
        }
    }

    // ---------------------------------------------------------------------------------------------
    // File name <-> URI conversion (slot state stores physical file names)
    // ---------------------------------------------------------------------------------------------

    private fun uriStringForFileName(fileName: String): String {
        val videosDir = context.getExternalFilesDir(Environment.DIRECTORY_MOVIES)
            ?.let { File(it, VIDEOS_DIR_NAME) }
        val file = if (videosDir != null) File(videosDir, fileName) else File(fileName)
        return Uri.fromFile(file).toString()
    }

    private fun fileNameFromUriString(uriString: String?): String? {
        if (uriString.isNullOrBlank() || uriString == "null") return null
        val segment = try {
            Uri.parse(uriString).lastPathSegment
        } catch (_: Exception) {
            null
        }
        // Reject separators/dot segments: a decoded last segment may still carry
        // an encoded '/' (%2F) or '\\', and ".." must never escape the videos dir
        // when the name is later resolved via File(videosDir, fileName).
        return segment?.takeIf {
            it.isNotBlank() && it != "null" && it != "." && it != ".." &&
                !it.contains('/') && !it.contains('\\')
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Playlist settings (all slots; per-slot filtered views below)
    // ---------------------------------------------------------------------------------------------

    fun getPlaylistSettings(): List<VideoSettings> = synchronized(prefsLock) {
        if (!isUserUnlocked()) {
            emptyList()
        } else {
            readSealedSnapshotLocked().playlist
        }
    }

    /** Entries belonging to [slot], in stored order. */
    fun getPlaylistSettings(slot: WallpaperSlot): List<VideoSettings> =
        getPlaylistSettings().filter { it.slot == slot }

    fun savePlaylistSettings(playlist: List<VideoSettings>) {
        synchronized(prefsLock) {
            if (isUserUnlocked()) {
                savePlaylistLocked(playlist)
            }
        }
    }

    fun getVideoSettings(slot: WallpaperSlot, fileName: String): VideoSettings = synchronized(prefsLock) {
        if (!isUserUnlocked()) {
            VideoSettings(fileName = fileName, slot = slot)
        } else {
            readSealedSnapshotLocked().playlist
                .firstOrNull { it.slot == slot && it.fileName == fileName }
                ?: VideoSettings(fileName = fileName, slot = slot)
        }
    }

    /** Bridge: HOME_LIGHT entry if present, else the first entry for the file in any slot. */
    fun getVideoSettings(fileName: String): VideoSettings = synchronized(prefsLock) {
        if (!isUserUnlocked()) {
            VideoSettings(fileName)
        } else {
            val playlist = readSealedSnapshotLocked().playlist
            playlist.firstOrNull { it.slot == WallpaperSlot.HOME_LIGHT && it.fileName == fileName }
                ?: playlist.firstOrNull { it.fileName == fileName }
                ?: VideoSettings(fileName)
        }
    }

    fun updateVideoSettings(slot: WallpaperSlot, fileName: String, updater: (VideoSettings) -> VideoSettings) {
        synchronized(prefsLock) {
            if (!isUserUnlocked()) return@synchronized
            val currentList = readSealedSnapshotLocked().playlist.toMutableList()
            val index = currentList.indexOfFirst { it.slot == slot && it.fileName == fileName }
            if (index != -1) {
                currentList[index] = updater(currentList[index])
            } else {
                currentList.add(updater(VideoSettings(fileName = fileName, slot = slot)))
            }
            savePlaylistLocked(currentList)
        }
    }

    /** Bridge for existing callers: updates the HOME_LIGHT entry. */
    fun updateVideoSettings(fileName: String, updater: (VideoSettings) -> VideoSettings) {
        updateVideoSettings(WallpaperSlot.HOME_LIGHT, fileName, updater)
    }

    /**
     * Persists [updated] for its own slot and emits the split events classified by
     * [classifyVideoSettingsChange] (grading -> VideoSettingsChanged + anchor
     * ThemeColorsChanged(slot); accent-only -> ThemeColorsChanged(slot) only;
     * backdrop/other visuals -> VideoSettingsChanged). Events are emitted after
     * the sealed write and outside [prefsLock]. The plain [updateVideoSettings]
     * path above deliberately emits nothing (metadata sync callers rely on that).
     */
    fun updateAndPersistVideoSettings(updated: VideoSettings) {
        val events: VideoSettingsChangeEvents
        synchronized(prefsLock) {
            if (!isUserUnlocked()) return
            val snapshot = readSealedSnapshotLocked()
            val currentList = snapshot.playlist.toMutableList()
            val index = currentList.indexOfFirst {
                it.slot == updated.slot && it.fileName == updated.fileName
            }
            val previous = if (index != -1) {
                currentList[index]
            } else {
                VideoSettings(fileName = updated.fileName, slot = updated.slot)
            }
            if (index != -1) {
                currentList[index] = updated
            } else {
                currentList.add(updated)
            }
            savePlaylistLocked(currentList)
            val slotState = snapshot.blob.stateFor(updated.slot)
            val anchorFileName = slotState.anchorVideoFileName ?: slotState.activeVideoFileName
            events = classifyVideoSettingsChange(
                previous = previous,
                updated = updated,
                isAnchorVideo = anchorFileName == updated.fileName
            )
        }
        if (events.emitVideoSettingsChanged) {
            WallpaperEventBus.emit(
                WallpaperEvent.VideoSettingsChanged(updated.fileName, updated.slot)
            )
        }
        if (events.emitThemeColorsChanged) {
            WallpaperEventBus.emit(
                WallpaperEvent.ThemeColorsChanged(
                    slot = updated.slot,
                    isAnchorVideo = isAnchorVideo(updated.slot, updated.fileName)
                )
            )
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Per-slot state
    // ---------------------------------------------------------------------------------------------

    fun getSlotState(slot: WallpaperSlot): SlotState = synchronized(prefsLock) {
        if (!isUserUnlocked()) SlotState() else readSealedSnapshotLocked().blob.stateFor(slot)
    }

    /** Every slot's state; slots with nothing stored map to a default [SlotState]. */
    fun getAllSlotStates(): Map<WallpaperSlot, SlotState> = synchronized(prefsLock) {
        if (!isUserUnlocked()) {
            WallpaperSlot.entries.associateWith { SlotState() }
        } else {
            val blob = readSealedSnapshotLocked().blob
            WallpaperSlot.entries.associateWith { blob.stateFor(it) }
        }
    }

    fun saveSlotState(slot: WallpaperSlot, state: SlotState) {
        synchronized(prefsLock) {
            if (isUserUnlocked()) updateSlotLocked(slot) { state }
        }
    }

    fun getSlotPlaybackMode(slot: WallpaperSlot): PlaybackMode = getSlotState(slot).playbackMode

    fun setSlotPlaybackMode(slot: WallpaperSlot, mode: PlaybackMode) {
        synchronized(prefsLock) {
            if (isUserUnlocked()) updateSlotLocked(slot) { it.copy(playbackMode = mode) }
        }
    }

    fun getActiveVideoFileName(slot: WallpaperSlot): String? =
        getSlotState(slot).activeVideoFileName

    /**
     * Sets (or clears) the active video of [slot]. A null/blank/"null" [uriString]
     * actually clears the slot's active video (and its anchor if it pointed at
     * the cleared file) — clearing a slot must really clear it.
     */
    fun saveActiveVideoUri(slot: WallpaperSlot, uriString: String?) {
        synchronized(prefsLock) {
            if (!isUserUnlocked()) return@synchronized
            val fileName = fileNameFromUriString(uriString)
            updateSlotLocked(slot) { current ->
                current.copy(
                    activeVideoFileName = fileName,
                    anchorVideoFileName = if (fileName == null && current.anchorVideoFileName == current.activeVideoFileName) {
                        null
                    } else {
                        current.anchorVideoFileName
                    }
                )
            }
        }
    }

    fun getActiveVideoUri(slot: WallpaperSlot): String? =
        getActiveVideoFileName(slot)?.let { uriStringForFileName(it) }

    fun getAnchorVideoFileName(slot: WallpaperSlot): String? = synchronized(prefsLock) {
        if (!isUserUnlocked()) {
            null
        } else {
            // Verified in one snapshot (upstream v1.5.1 semantics): the stored
            // anchor wins only when it names an entry of this slot's verified
            // playlist; otherwise fall back to the slot's active video (verified
            // when possible, raw as a last resort to preserve legacy behavior).
            val snapshot = readSealedSnapshotLocked()
            val slotFileNames = snapshot.playlist.filter { it.slot == slot }.map { it.fileName }
            val state = snapshot.blob.stateFor(slot)
            resolveVerifiedSlotFileName(state.anchorVideoFileName, slotFileNames)
                ?: resolveVerifiedSlotFileName(state.activeVideoFileName, slotFileNames)
                ?: state.activeVideoFileName
        }
    }

    /** Sets (or clears, on null/blank) the anchor video used for dynamic colors of [slot]. */
    fun saveAnchorVideoUri(slot: WallpaperSlot, uriString: String?) {
        synchronized(prefsLock) {
            if (!isUserUnlocked()) return@synchronized
            val fileName = fileNameFromUriString(uriString)
            updateSlotLocked(slot) { it.copy(anchorVideoFileName = fileName) }
        }
    }

    fun getAnchorVideoUri(slot: WallpaperSlot): String? =
        getAnchorVideoFileName(slot)?.let { uriStringForFileName(it) }

    /**
     * Returns true if [fileName] is the currently pinned color anchor of [slot]
     * (falling back to the slot's active video if no explicit anchor is stored).
     * Slot-scoped adaptation of upstream `isAnchorVideo(fileName)`.
     */
    fun isAnchorVideo(slot: WallpaperSlot, fileName: String): Boolean {
        if (fileName.isBlank()) return false
        return getAnchorVideoFileName(slot) == fileName
    }

    /** Bridge: HOME_LIGHT anchor check for upstream-shaped callers. */
    fun isAnchorVideo(fileName: String): Boolean =
        isAnchorVideo(WallpaperSlot.HOME_LIGHT, fileName)

    /**
     * Resolves the authoritative [VideoSettings] color source for [slot] in a
     * single pass (slot-scoped adaptation of upstream `resolveColorSourceSettings()`).
     *
     * Prefers the slot's anchor entry when it carries either a custom accent
     * override or extracted video colors (accent-only anchors must not lose to
     * the active video's extracted palette); otherwise falls back to the slot's
     * active video. Entries from other slots are never consulted.
     */
    fun resolveColorSourceSettings(slot: WallpaperSlot): VideoSettings? {
        if (!isUserUnlocked()) return null
        val snapshot = synchronized(prefsLock) { readSealedSnapshotLocked() }
        val slotPlaylist = snapshot.playlist.filter { it.slot == slot }
        if (slotPlaylist.isEmpty()) return null
        val state = snapshot.blob.stateFor(slot)
        val anchorFileName = state.anchorVideoFileName ?: state.activeVideoFileName
        val anchorSettings = anchorFileName?.let { name ->
            slotPlaylist.firstOrNull { it.fileName == name }
        }
        if (anchorSettings != null &&
            (anchorSettings.customAccentColor != null || anchorSettings.primaryColor != null)
        ) {
            return anchorSettings
        }
        val activeFileName = state.activeVideoFileName ?: return anchorSettings
        return slotPlaylist.firstOrNull { it.fileName == activeFileName } ?: anchorSettings
    }

    /** Bridge: HOME_LIGHT color source for upstream-shaped callers. */
    fun resolveColorSourceSettings(): VideoSettings? =
        resolveColorSourceSettings(WallpaperSlot.HOME_LIGHT)

    /** Clears active + anchor video of [slot]; the slot's playback mode is preserved. */
    fun clearSlot(slot: WallpaperSlot) {
        synchronized(prefsLock) {
            if (isUserUnlocked()) {
                updateSlotLocked(slot) { it.copy(activeVideoFileName = null, anchorVideoFileName = null) }
            }
        }
    }

    /** True when [slot] has an active video or any playlist entries — i.e. resolution may land on it. */
    fun isSlotPopulated(slot: WallpaperSlot): Boolean = synchronized(prefsLock) {
        if (!isUserUnlocked()) {
            false
        } else {
            val snapshot = readSealedSnapshotLocked()
            snapshot.blob.stateFor(slot).activeVideoFileName != null ||
                snapshot.playlist.any { it.slot == slot }
        }
    }

    /**
     * Resolve ([target], [mode]) against the current store in one verified
     * snapshot, using the exact [SlotResolver] fallback chain.
     */
    fun resolveSlot(target: SlotTarget, mode: UiModeKind): SlotResolver.Resolution =
        synchronized(prefsLock) {
            val requested = WallpaperSlot.of(target, mode)
            if (!isUserUnlocked()) {
                SlotResolver.Resolution(requested, null, SlotResolver.FallbackKind.NONE)
            } else {
                val snapshot = readSealedSnapshotLocked()
                val populated = WallpaperSlot.entries.filter { slot ->
                    snapshot.blob.stateFor(slot).activeVideoFileName != null ||
                        snapshot.playlist.any { it.slot == slot }
                }.toSet()
                SlotResolver.resolveWithFallback(requested) { it in populated }
            }
        }

    /** Rewrites active/anchor file names across all slots (legacy file rename migration). */
    fun renameSlotVideoFile(oldFileName: String, newFileName: String) {
        synchronized(prefsLock) {
            if (!isUserUnlocked()) return@synchronized
            val blob = readSlotBlobRawLocked()
            var updatedBlob = blob
            for (slot in WallpaperSlot.entries) {
                val state = blob.stateFor(slot)
                val renamed = state.copy(
                    activeVideoFileName = if (state.activeVideoFileName == oldFileName) newFileName else state.activeVideoFileName,
                    anchorVideoFileName = if (state.anchorVideoFileName == oldFileName) newFileName else state.anchorVideoFileName
                )
                if (renamed != state) {
                    updatedBlob = updatedBlob.withState(slot, renamed)
                }
            }
            if (updatedBlob != blob) {
                writeSealedLocked(rawPlaylistJsonLocked(), updatedBlob)
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Preview slot (used by the wallpaper preview engine)
    // ---------------------------------------------------------------------------------------------

    fun getPreviewSlot(): WallpaperSlot = synchronized(prefsLock) {
        if (!isUserUnlocked()) WallpaperSlot.HOME_LIGHT else readSealedSnapshotLocked().blob.previewSlot
    }

    fun savePreviewSlot(slot: WallpaperSlot) {
        synchronized(prefsLock) {
            if (!isUserUnlocked()) return@synchronized
            val blob = readSlotBlobRawLocked()
            if (blob.previewSlot != slot) {
                writeSealedLocked(rawPlaylistJsonLocked(), blob.copy(previewSlot = slot))
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Legacy global bridges (HOME_LIGHT) for existing UI callers.
    // Track C removes these together with the old UI. Note: blank now CLEARS.
    // ---------------------------------------------------------------------------------------------

    fun saveActiveVideoUri(uri: String) {
        saveActiveVideoUri(WallpaperSlot.HOME_LIGHT, uri)
    }

    fun getActiveVideoUri(): String? = getActiveVideoUri(WallpaperSlot.HOME_LIGHT)

    fun saveAnchorVideoUri(uri: String) {
        saveAnchorVideoUri(WallpaperSlot.HOME_LIGHT, uri)
    }

    fun getAnchorVideoUri(): String? = getAnchorVideoUri(WallpaperSlot.HOME_LIGHT)

    fun getPlaybackMode(): PlaybackMode = getSlotPlaybackMode(WallpaperSlot.HOME_LIGHT)

    fun setPlaybackMode(mode: PlaybackMode) {
        setSlotPlaybackMode(WallpaperSlot.HOME_LIGHT, mode)
    }

    fun getActivePage(): Int {
        return sharedPrefs.getInt(KEY_ACTIVE_PAGE, 0)
    }

    fun saveActivePage(page: Int) {
        sharedPrefs.edit { putInt(KEY_ACTIVE_PAGE, page) }
    }

    // ---------------------------------------------------------------------------------------------
    // Global preferences (unchanged)
    // ---------------------------------------------------------------------------------------------

    /** True once bundled default videos have been seeded (see VideoFileManager). */
    fun isDefaultVideosSeeded(): Boolean =
        sharedPrefs.getBoolean(KEY_DEFAULT_VIDEOS_SEEDED, false)

    fun setDefaultVideosSeeded(seeded: Boolean) {
        sharedPrefs.edit { putBoolean(KEY_DEFAULT_VIDEOS_SEEDED, seeded) }
    }

    fun saveStartTime(startTime: StartTime) {
        sharedPrefs.edit { putInt(KEY_START_TIME, startTime.ordinal) }
    }

    fun getStartTime(): StartTime {
        // Legacy ordinal 2 (removed RANDOM) and any out-of-range value map to RESUME.
        val storedOrdinal = sharedPrefs.getInt(KEY_START_TIME, StartTime.RESUME.ordinal)
        return StartTime.entries.getOrElse(storedOrdinal) { StartTime.RESUME }
    }

    fun saveStatusBarColor(color: StatusBarColor) {
        sharedPrefs.edit { putInt(KEY_STATUSBAR_COLOR, color.ordinal) }
    }

    fun getStatusBarColor(): StatusBarColor {
        val storedOrdinal = sharedPrefs.getInt(KEY_STATUSBAR_COLOR, StatusBarColor.AUTO.ordinal)
        return StatusBarColor.entries.getOrElse(storedOrdinal) { StatusBarColor.AUTO }
    }

    fun saveLoggingEnabled(enabled: Boolean) {
        sharedPrefs.edit { putBoolean(KEY_LOGGING_ENABLED, enabled) }
    }

    fun isLoggingEnabled(): Boolean {
        return sharedPrefs.getBoolean(KEY_LOGGING_ENABLED, false)
    }

    fun setParallaxEnabled(enabled: Boolean) {
        sharedPrefs.edit { putBoolean(KEY_PARALLAX_ENABLED, enabled) }
    }

    fun isParallaxEnabled(): Boolean {
        return sharedPrefs.getBoolean(KEY_PARALLAX_ENABLED, false)
    }

    fun setParallaxStrength(strength: Float) {
        sharedPrefs.edit { putFloat(KEY_PARALLAX_STRENGTH, strength) }
    }

    fun getParallaxStrength(): Float {
        return sharedPrefs.getFloat(KEY_PARALLAX_STRENGTH, 0.4f).coerceIn(0.1f, 1.5f)
    }

    fun setFloatingPreviewEnabled(enabled: Boolean) {
        sharedPrefs.edit { putBoolean(KEY_FLOATING_PREVIEW_ENABLED, enabled) }
    }

    fun isFloatingPreviewEnabled(): Boolean {
        return sharedPrefs.getBoolean(KEY_FLOATING_PREVIEW_ENABLED, true)
    }

    fun setKineticEffectType(type: KineticEffectType) {
        sharedPrefs.edit { putString(KEY_KINETIC_EFFECT_TYPE, type.id) }
    }

    fun getKineticEffectType(): KineticEffectType {
        val raw = sharedPrefs.getString(KEY_KINETIC_EFFECT_TYPE, KineticEffectType.NONE.id)
        return KineticEffectType.fromId(raw)
    }

    fun setKineticIntensity(intensity: Float) {
        sharedPrefs.edit { putFloat(KEY_KINETIC_INTENSITY, intensity.coerceIn(0.5f, 2.0f)) }
    }

    fun getKineticIntensity(): Float {
        return sharedPrefs.getFloat(KEY_KINETIC_INTENSITY, 1.0f).coerceIn(0.5f, 2.0f)
    }

    fun setKineticHapticsEnabled(enabled: Boolean) {
        sharedPrefs.edit { putBoolean(KEY_KINETIC_HAPTICS_ENABLED, enabled) }
    }

    fun isKineticHapticsEnabled(): Boolean {
        return sharedPrefs.getBoolean(KEY_KINETIC_HAPTICS_ENABLED, false)
    }

    fun saveRawScreenDimensions(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        val longSide = maxOf(width, height)
        val shortSide = minOf(width, height)
        if (getRawScreenLongSide() != longSide || getRawScreenShortSide() != shortSide) {
            sharedPrefs.edit {
                putInt(KEY_RAW_SCREEN_LONG_SIDE, longSide)
                putInt(KEY_RAW_SCREEN_SHORT_SIDE, shortSide)
            }
        }
    }

    fun getRawScreenLongSide(): Int = sharedPrefs.getInt(KEY_RAW_SCREEN_LONG_SIDE, 0)

    fun getRawScreenShortSide(): Int = sharedPrefs.getInt(KEY_RAW_SCREEN_SHORT_SIDE, 0)

    fun getAccordionSeenEpoch(key: String): Int = sharedPrefs.getInt(key, 0)

    fun setAccordionSeenEpoch(key: String, epoch: Int) {
        sharedPrefs.edit { putInt(key, epoch) }
    }
}
