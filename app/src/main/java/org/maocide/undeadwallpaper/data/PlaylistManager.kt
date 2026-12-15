package org.maocide.undeadwallpaper.data

import android.content.Context
import android.net.Uri
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maocide.undeadwallpaper.model.PlaybackMode
import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.model.WallpaperSlot
import org.maocide.undeadwallpaper.render.RenderGeometryCalculator
import org.maocide.undeadwallpaper.utils.FileLogger
import java.io.File

/**
 * Manages playback sequence logic for LOOP_ALL and SHUFFLE modes, scoped
 * per [WallpaperSlot]: each slot has its own ordered playlist, gapless
 * chunks and non-repeating shuffle sequence. The same physical video file
 * may appear in several slots at once — removing it from one slot never
 * deletes the file or touches other slots' entries.
 *
 * The no-slot overloads are bridges onto [WallpaperSlot.HOME_LIGHT] for
 * existing callers (legacy UI / instrumented tests).
 */
class PlaylistManager(
    private val context: Context,
    private val prefs: PreferencesManager,
    private val videosDirectoryName: String = "videos"
) {
    private val TAG = javaClass.simpleName

    // In-memory state for maintaining a true non-repeating shuffle sequence, per slot.
    private val shuffledIndicesBySlot: MutableMap<WallpaperSlot, List<Int>?> = mutableMapOf()

    // ---------------------------------------------------------------------------------------------
    // Playlist queries
    // ---------------------------------------------------------------------------------------------

    /**
     * Returns URIs for every playlist entry of [slot] whose file exists on
     * disk (and matches the recorded expected size, when known).
     */
    suspend fun getPlaylistUris(slot: WallpaperSlot): List<String> = withContext(Dispatchers.IO) {
        val slotSettings = prefs.getPlaylistSettings(slot)
        if (slotSettings.isEmpty()) {
            // Fresh install / cleared slot: an empty library is expected, not an error.
            return@withContext emptyList()
        }

        val videosDir = context.getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES)
            ?.let { File(it, videosDirectoryName) }
        if (videosDir == null) return@withContext emptyList()

        val physicalFilesSet = videosDir.list()?.toSet() ?: emptySet()

        val validUris = mutableListOf<String>()
        for (setting in slotSettings) {
            if (physicalFilesSet.contains(setting.fileName)) {
                val file = File(videosDir, setting.fileName)
                if (setting.expectedFileSize != null && file.length() != setting.expectedFileSize) {
                    FileLogger.w(
                        TAG,
                        "File size mismatch for ${setting.fileName} (expected: ${setting.expectedFileSize}, actual: ${file.length()}). Skipping corrupted or modified file."
                    )
                    continue
                }
                validUris.add(Uri.fromFile(file).toString())
            } else {
                FileLogger.w(TAG, "File in playlist not found on disk: ${setting.fileName}")
            }
        }
        validUris
    }

    /** Bridge: HOME_LIGHT playlist. */
    suspend fun getPlaylistUris(): List<String> = getPlaylistUris(WallpaperSlot.HOME_LIGHT)

    /**
     * Returns the cached shuffled order for [slot]'s playlist.
     * If the cache is empty, it generates a new non-repeating random sequence.
     */
    private fun getShuffleOrder(slot: WallpaperSlot, playlistSize: Int): List<Int> {
        val cached = shuffledIndicesBySlot[slot]
        if (cached == null || cached.size != playlistSize) {
            regenerateShuffleOrder(slot, playlistSize)
        }
        return shuffledIndicesBySlot[slot] ?: emptyList()
    }

    /** Forces a new random sequence for [slot]. Used when a shuffle sequence completes a full loop. */
    fun regenerateShuffleOrder(slot: WallpaperSlot, playlistSize: Int) {
        shuffledIndicesBySlot[slot] = if (playlistSize > 0) {
            (0 until playlistSize).shuffled()
        } else {
            null
        }
    }

    /** Bridge: HOME_LIGHT shuffle cache. */
    fun regenerateShuffleOrder(playlistSize: Int) {
        regenerateShuffleOrder(WallpaperSlot.HOME_LIGHT, playlistSize)
    }

    // ---------------------------------------------------------------------------------------------
    // Playlist mutation (per slot; physical files are never deleted here)
    // ---------------------------------------------------------------------------------------------

    /**
     * Adds [fileName] to [slot]'s playlist at [index] (appended by default).
     * If the entry already exists in this slot it is moved, not duplicated.
     * Other slots referencing the same file are untouched. The physical
     * file is never created or deleted here.
     */
    fun addToPlaylist(slot: WallpaperSlot, fileName: String, index: Int = -1): Boolean {
        val all = prefs.getPlaylistSettings().toMutableList()
        val existingIndex = all.indexOfFirst { it.slot == slot && it.fileName == fileName }
        val entry = if (existingIndex >= 0) {
            all.removeAt(existingIndex)
        } else {
            VideoSettings(fileName = fileName, slot = slot)
        }
        val slotPositions = all.indices.filter { all[it].slot == slot }
        val insertAt = when {
            index < 0 || slotPositions.isEmpty() -> all.size
            index >= slotPositions.size -> slotPositions.last() + 1
            else -> slotPositions[index]
        }
        all.add(insertAt.coerceIn(0, all.size), entry)
        prefs.savePlaylistSettings(all)
        shuffledIndicesBySlot[slot] = null
        return true
    }

    /**
     * Removes [fileName] from [slot]'s playlist only. If it was the slot's
     * active/anchor video, the slot is re-pointed at its first remaining
     * entry (or cleared when none remain). The physical file is deleted
     * only once no slot references it — see VideoFileManager.
     *
     * @return true when the file is now unreferenced by every slot and by
     *         every slot's active/anchor state.
     */
    fun removeFromPlaylist(slot: WallpaperSlot, fileName: String): Boolean {
        val all = prefs.getPlaylistSettings().toMutableList()
        val removed = all.removeAll { it.slot == slot && it.fileName == fileName }
        if (removed) {
            prefs.savePlaylistSettings(all)
            shuffledIndicesBySlot[slot] = null
        }

        val state = prefs.getSlotState(slot)
        val nextActive = all.firstOrNull { it.slot == slot }?.fileName
        if (state.activeVideoFileName == fileName) {
            prefs.saveActiveVideoUri(slot, nextActive?.let { Uri.fromFile(File(it)).toString() })
        }
        if (prefs.getSlotState(slot).anchorVideoFileName == fileName) {
            val anchorState = prefs.getSlotState(slot)
            prefs.saveAnchorVideoUri(slot, anchorState.activeVideoFileName?.let { Uri.fromFile(File(it)).toString() })
        }

        return !isFileReferenced(fileName)
    }

    /**
     * Reorders [slot]'s playlist to match [orderedFileNames]. Entries not
     * mentioned keep their relative order at the end; other slots' entries
     * and relative positions are untouched.
     */
    fun reorderPlaylist(slot: WallpaperSlot, orderedFileNames: List<String>): Boolean {
        val all = prefs.getPlaylistSettings()
        val slotEntries = all.filter { it.slot == slot }
        if (slotEntries.isEmpty()) return false

        val byFileName = slotEntries.associateBy { it.fileName }
        val reordered = orderedFileNames.mapNotNull { byFileName[it] } +
            slotEntries.filter { it.fileName !in orderedFileNames }
        if (reordered.map { it.fileName } == slotEntries.map { it.fileName }) return false

        val result = all.toMutableList()
        val slotPositions = result.indices.filter { result[it].slot == slot }
        slotPositions.forEachIndexed { i, pos -> result[pos] = reordered[i] }
        prefs.savePlaylistSettings(result)
        shuffledIndicesBySlot[slot] = null
        return true
    }

    /** True while any slot's playlist or active/anchor state references [fileName]. */
    fun isFileReferenced(fileName: String): Boolean {
        if (prefs.getPlaylistSettings().any { it.fileName == fileName }) return true
        return prefs.getAllSlotStates().values.any {
            it.activeVideoFileName == fileName || it.anchorVideoFileName == fileName
        }
    }

    // ---------------------------------------------------------------------------------------------
    // Gapless chunking / next-item sequencing (per slot)
    // ---------------------------------------------------------------------------------------------

    /**
     * Returns a contiguous sequence (chunk) of media URIs starting with [currentUri]
     * within [slot]'s playlist. The sequence continues as long as subsequent
     * videos share exact same visual transforms for this slot; otherwise the
     * chunk ends so the renderer can safely apply new settings.
     */
    suspend fun getGaplessChunkUris(
        currentUri: String,
        playbackMode: PlaybackMode,
        playlistUris: List<String>? = null,
        slot: WallpaperSlot = WallpaperSlot.HOME_LIGHT
    ): List<String> {
        val actualPlaylistUris = playlistUris ?: getPlaylistUris(slot)
        if (actualPlaylistUris.isEmpty()) return emptyList()

        val chunkUris = mutableListOf<String>()
        chunkUris.add(currentUri)

        if (playbackMode != PlaybackMode.LOOP_ALL && playbackMode != PlaybackMode.SHUFFLE) {
            return chunkUris
        }

        val settingsMap = prefs.getPlaylistSettings(slot).associateBy { it.fileName }

        val baseFileName = currentUri.toUri().lastPathSegment ?: ""
        val baseSettings = settingsMap[baseFileName] ?: prefs.getVideoSettings(slot, baseFileName)
        val isBackdropVisible = RenderGeometryCalculator.isBackdropPotentiallyVisible(
            settings = baseSettings,
            viewportWidth = prefs.getRawScreenShortSide(),
            viewportHeight = prefs.getRawScreenLongSide(),
            isParallaxEnabled = prefs.isParallaxEnabled()
        )

        var currentIndex = actualPlaylistUris.indexOf(currentUri)
        if (currentIndex == -1) currentIndex = 0

        val sequenceOrder = if (playbackMode == PlaybackMode.SHUFFLE) {
            getShuffleOrder(slot, actualPlaylistUris.size)
        } else {
            (0 until actualPlaylistUris.size).toList()
        }

        val currentPositionInSequence = sequenceOrder.indexOf(currentIndex).takeIf { it != -1 } ?: 0

        for (i in 1 until actualPlaylistUris.size) {
            val nextPositionInSequence = currentPositionInSequence + i

            // For SHUFFLE do not cross the sequence boundary within a single chunk:
            // wrapping would reuse the old order. Stopping at the boundary forces
            // STATE_ENDED so getNextUri() regenerates the shuffle order.
            if (playbackMode == PlaybackMode.SHUFFLE && nextPositionInSequence >= actualPlaylistUris.size) {
                break
            }

            val wrappedPositionInSequence = nextPositionInSequence % actualPlaylistUris.size
            val nextLogicalIndex = sequenceOrder[wrappedPositionInSequence]

            val nextUriStr = actualPlaylistUris[nextLogicalIndex]
            val nextFileName = nextUriStr.toUri().lastPathSegment ?: ""
            val nextSettings = settingsMap[nextFileName] ?: prefs.getVideoSettings(slot, nextFileName)

            if (baseSettings.hasSameVisualTransformsAs(nextSettings, isBackdropVisible = isBackdropVisible)) {
                chunkUris.add(nextUriStr)
            } else {
                break
            }
        }

        return chunkUris
    }

    /**
     * Returns the next URI in [slot]'s playlist sequence.
     * Handles linear looping and non-repeating shuffle advancement.
     */
    suspend fun getNextUri(currentUri: String, playbackMode: PlaybackMode, slot: WallpaperSlot): String? {
        val playlistUris = getPlaylistUris(slot)
        if (playlistUris.isEmpty()) return null

        var currentIndex = playlistUris.indexOf(currentUri)
        if (currentIndex == -1) currentIndex = 0

        val sequenceOrder = if (playbackMode == PlaybackMode.SHUFFLE) {
            getShuffleOrder(slot, playlistUris.size)
        } else {
            (0 until playlistUris.size).toList()
        }

        val currentPositionInSequence = sequenceOrder.indexOf(currentIndex).takeIf { it != -1 } ?: 0
        val nextPositionInSequence = currentPositionInSequence + 1

        if (nextPositionInSequence >= playlistUris.size) {
            if (playbackMode == PlaybackMode.SHUFFLE) {
                regenerateShuffleOrder(slot, playlistUris.size)
                val newOrder = getShuffleOrder(slot, playlistUris.size)
                return playlistUris[newOrder[0]]
            } else {
                return playlistUris[0]
            }
        }

        return playlistUris[sequenceOrder[nextPositionInSequence]]
    }

    /** Bridge: HOME_LIGHT next-item sequencing. */
    suspend fun getNextUri(currentUri: String, playbackMode: PlaybackMode): String? =
        getNextUri(currentUri, playbackMode, WallpaperSlot.HOME_LIGHT)

    // ---------------------------------------------------------------------------------------------
    // Legacy page bridge (pre-slot UI pagination; Track C removes pages)
    // ---------------------------------------------------------------------------------------------

    /**
     * Collapses empty legacy pages in a settings list in-place.
     * Kept only so the legacy UI pagination bridge keeps compiling.
     * @return True if a collapse occurred.
     */
    fun collapseEmptyPages(settings: MutableList<VideoSettings>): Boolean {
        var collapseOccurred = false
        val maxPage = settings.maxOfOrNull { it.page } ?: -1
        if (maxPage > 0) {
            var p = 1
            while (p <= (settings.maxOfOrNull { it.page } ?: -1)) {
                if (settings.none { it.page == p }) {
                    for (i in settings.indices) {
                        if (settings[i].page > p) {
                            settings[i] = settings[i].copy(page = settings[i].page - 1)
                        }
                    }
                    collapseOccurred = true
                } else {
                    p++
                }
            }
            if (collapseOccurred) {
                val currentActivePage = prefs.getActivePage()
                val newMax = settings.maxOfOrNull { it.page } ?: 0
                if (currentActivePage > newMax) {
                    prefs.saveActivePage(newMax)
                }
            }
        }
        return collapseOccurred
    }
}
