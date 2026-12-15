package org.maocide.undeadwallpaper.data

import org.maocide.undeadwallpaper.model.RecentFile
import org.maocide.undeadwallpaper.event.WallpaperEvent
import org.maocide.undeadwallpaper.event.WallpaperEventBus

import android.content.Context
import android.graphics.Bitmap
import org.maocide.undeadwallpaper.R
import org.maocide.undeadwallpaper.model.WallpaperSlot
import org.maocide.undeadwallpaper.utils.BlurHelper
import org.maocide.undeadwallpaper.utils.MediaAnalyzer
import android.media.ThumbnailUtils
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import kotlinx.coroutines.CancellationException
import org.maocide.undeadwallpaper.utils.FileLogger

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream

/**
 * Manages video files for the application.
 * This class encapsulates the logic for storing, retrieving, and managing video files.
 *
 * @param context The application context.
 */
class VideoFileManager(
    private val context: Context,
    private val prefsName: String = "DEFAULT",
    private val videosDirectoryName: String = "videos"
) {

    sealed class CopyResult {
        data class Success(val file: File, val originalName: String) : CopyResult()
        object SizeLimitExceeded : CopyResult()
        object DimensionsExceeded : CopyResult()
        object UnsupportedHardwareFormat : CopyResult()
        object CorruptFile : CopyResult()
        object StaticImageRejected : CopyResult()
        object Error : CopyResult()
    }

    class SizeLimitExceededException : Exception("File exceeds maximum supported size")

    private val tag: String = javaClass.simpleName

    /**
     * Creates a file in the app's specific storage from a content URI.
     * It uses a random UUID for the physical filename, and returns the original display name.
     *
     * @param fileUri The URI of the file to be copied.
     * @return A CopyResult indicating Success, Error, SizeLimitExceeded, DimensionsExceeded,
     *         UnsupportedHardwareFormat, CorruptFile, or StaticImageRejected.
     */
    suspend fun createFileFromContentUri(fileUri: Uri): CopyResult {
        val validationFailure = preFlightValidate(fileUri)
        if (validationFailure != null) {
            return validationFailure
        }

        val originalFileName = queryOriginalFileName(fileUri)
        val outputDir = getAppSpecificAlbumStorageDir(context, videosDirectoryName)
        val outputFile = File(outputDir, "video_${java.util.UUID.randomUUID()}.mp4")

        try {
            context.contentResolver.openInputStream(fileUri)?.use { iStream ->
                copyStreamToFile(iStream, outputFile)
            }
        } catch (_: SizeLimitExceededException) {
            FileLogger.w(tag, "File copy aborted: exceeds maximum size limit.")
            if (outputFile.exists()) {
                outputFile.delete()
            }
            return CopyResult.SizeLimitExceeded
        } catch (e: kotlinx.coroutines.CancellationException) {
            FileLogger.i(tag, "File copy cancelled. Deleting partial file.")
            if (outputFile.exists()) {
                outputFile.delete()
            }
            throw e
        } catch (e: Exception) {
            FileLogger.e(tag, "Error copying file from URI", e)
            if (outputFile.exists()) {
                outputFile.delete()
            }
            return CopyResult.Error
        }

        // Post-Flight Validation Gate
        val thumbnail = getOrGenerateThumbnail(outputFile)
        if (thumbnail == null) {
            FileLogger.w(tag, "Corrupt or truncated media file rejected.")
            if (outputFile.exists()) {
                outputFile.delete()
            }
            return CopyResult.CorruptFile
        }

        return CopyResult.Success(outputFile, originalFileName)
    }

    /**
     * Executes upfront pre-flight validation on the inbound content URI before storage allocation.
     * Rejects explicit static media types, static image magic bytes, oversized payloads,
     * and missing/unplayable video tracks.
     *
     * @return A [CopyResult] failure if rejected, or null if validation passes.
     */
    private suspend fun preFlightValidate(fileUri: Uri): CopyResult? {
        // Checkpoint 1: Permissive MIME check. Only reject if explicitly declared non-video (image/* or audio/*).
        val mimeType = try {
            context.contentResolver.getType(fileUri)
        } catch (e: Exception) {
            FileLogger.w(tag, "Failed to query MIME type for $fileUri", e)
            null
        }
        if (mimeType != null && (mimeType.startsWith("image/") || mimeType.startsWith("audio/"))) {
            FileLogger.w(tag, "Early MIME check rejected non-video type: $mimeType")
            return CopyResult.StaticImageRejected
        }

        // Checkpoint 2: Magic bytes inspection. Catches static images disguised as .mp4.
        val isStaticImage = try {
            context.contentResolver.openInputStream(fileUri)?.use { stream ->
                val header = ByteArray(16)
                val bytesRead = stream.read(header)
                if (bytesRead >= 3) {
                    MediaAnalyzer.isStaticImageHeader(header.copyOf(bytesRead))
                } else {
                    false
                }
            } ?: false
        } catch (e: Exception) {
            FileLogger.w(tag, "Could not read stream header for magic bytes", e)
            false
        }
        if (isStaticImage) {
            FileLogger.w(tag, "Early magic byte check rejected static image signature.")
            return CopyResult.StaticImageRejected
        }

        // Checkpoint 3: Upfront file size check to avoid streaming massive files to disk
        try {
            context.contentResolver.query(fileUri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (sizeIndex >= 0) {
                        val sizeBytes = cursor.getLong(sizeIndex)
                        // 524_288_000L = 500 MB
                        if (sizeBytes > 524_288_000L) {
                            FileLogger.w(
                                tag,
                                "Upfront file size check failed. File is ${sizeBytes / 1_048_576}MB (Max: 500MB)."
                            )
                            return CopyResult.SizeLimitExceeded
                        }
                    }
                }
            }
        } catch (e: Exception) {
            FileLogger.w(tag, "Could not query file size upfront", e)
        }

        // Checkpoint 4: Authoritative media framework track & dimension validation
        return when (MediaAnalyzer.validateVideoMedia(context, fileUri)) {
            is MediaAnalyzer.VideoValidationResult.DimensionsExceeded -> {
                FileLogger.w(tag, "Upfront dimension check failed.")
                CopyResult.DimensionsExceeded
            }

            is MediaAnalyzer.VideoValidationResult.UnsupportedHardwareFormat -> {
                FileLogger.w(tag, "Upfront hardware decoder capability check failed.")
                CopyResult.UnsupportedHardwareFormat
            }

            is MediaAnalyzer.VideoValidationResult.NotAVideo -> {
                FileLogger.w(tag, "Upfront media validation failed: not a playable video.")
                CopyResult.StaticImageRejected
            }

            is MediaAnalyzer.VideoValidationResult.Valid -> {
                null
            }
        }
    }

    /**
     * Queries the original display name from the content URI, with fallback to UUID.
     */
    private fun queryOriginalFileName(fileUri: Uri): String {
        var originalFileName = ""
        try {
            context.contentResolver.query(fileUri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
                ?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (nameIndex >= 0) {
                            originalFileName = cursor.getString(nameIndex) ?: ""
                        }
                    }
                }
            originalFileName = File(originalFileName).name
        } catch (e: Exception) {
            FileLogger.w(tag, "Could not query file name, generating fallback.", e)
        }

        if (originalFileName.isBlank()) {
            originalFileName = "imported_video_${java.util.UUID.randomUUID()}.mp4"
        }
        return originalFileName
    }


    /**
     * Loads the list of recent video files from the app's storage,
     * synchronizing it with the persisted order.
     *
     * @param performMaintenance If true, executes data migration, orphaned file garbage collection,
     * and thumbnail pruning. If false, performs a non-destructive read suitable for routine pagination.
     * @return A list of [RecentFile] objects in the correct order.
     */
    suspend fun loadRecentFiles(performMaintenance: Boolean = false): List<RecentFile> = fileOpsMutex.withLock {
        withContext(Dispatchers.IO) {
            val videosDir = getAppSpecificAlbumStorageDir(context, videosDirectoryName)
            var physicalFiles = videosDir.listFiles() ?: return@withContext emptyList()
            val preferencesManager = PreferencesManager(context, prefsName)

            // Get the persisted list of settings
            val rawSettings = preferencesManager.getPlaylistSettings()

            // Data Migration
            val (migratedSettings, wasMigrated) = if (performMaintenance) {
                val (settings, migrated) = performDataMigration(
                    videosDir,
                    physicalFiles,
                    rawSettings,
                    preferencesManager
                )
                if (migrated) {
                    physicalFiles = videosDir.listFiles() ?: emptyArray() // Refresh physical files
                }
                Pair(settings, migrated)
            } else {
                Pair(rawSettings.toMutableList(), false)
            }

            // Garbage Collection
            val (cleanFiles, cleanSettings) = if (performMaintenance) {
                performGarbageCollection(physicalFiles, migratedSettings)
            } else {
                // Non-destructive in-memory reconciliation (no physical file deletion)
                val persistedFileNames = migratedSettings.map { it.fileName }.toSet()
                val physicalFileNames = physicalFiles.map { it.name }.toSet()
                val safeFiles = physicalFiles.filter { it.name in persistedFileNames }.toTypedArray()
                migratedSettings.retainAll { it.fileName in physicalFileNames }
                Pair(safeFiles, migratedSettings)
            }

            // Pagination Clean-up
            val playlistManager = PlaylistManager(context, preferencesManager)
            val collapseOccurred = playlistManager.collapseEmptyPages(cleanSettings)

            // Save & Notify if needed
            if (wasMigrated || cleanSettings.size != rawSettings.size || collapseOccurred) {
                preferencesManager.savePlaylistSettings(cleanSettings)
                WallpaperEventBus.emit(WallpaperEvent.PlaylistReordered())
            }

            // Generate Thumbnails & Return
            return@withContext generateThumbnailsAsync(cleanFiles, cleanSettings, preferencesManager)
        }
    }

    /**
     * Performs cold-boot maintenance on storage and playlist state without generating thumbnails.
     * Executes legacy data migration, orphaned file garbage collection (sparing files in grace period),
     * and collapses empty playlist pages.
     */
    suspend fun performStartupMaintenance(): Unit = fileOpsMutex.withLock {
        withContext(Dispatchers.IO) {
            val videosDir = getAppSpecificAlbumStorageDir(context, videosDirectoryName)
            val preferencesManager = PreferencesManager(context, prefsName)

            // 0. Default Light/Dark video seeding (fresh-install only, before migration/GC
            // so seeded entries carry expectedFileSize and are never renamed or reaped).
            val seeded = seedDefaultVideosIfNeeded(preferencesManager)
            if (seeded) {
                // Notify any already-created wallpaper engines immediately; the
                // migration/GC notify below cannot see the seed (rawSettings is
                // snapshotted after seeding).
                WallpaperEventBus.emit(WallpaperEvent.SlotVideoChanged(WallpaperSlot.HOME_LIGHT))
                WallpaperEventBus.emit(WallpaperEvent.SlotVideoChanged(WallpaperSlot.HOME_DARK))
                WallpaperEventBus.emit(WallpaperEvent.PlaylistReordered(WallpaperSlot.HOME_LIGHT))
                WallpaperEventBus.emit(WallpaperEvent.PlaylistReordered(WallpaperSlot.HOME_DARK))
            }
            var physicalFiles = videosDir.listFiles() ?: emptyArray()
            val rawSettings = preferencesManager.getPlaylistSettings()

            // 1. Data Migration
            val (migratedSettings, wasMigrated) = performDataMigration(
                videosDir,
                physicalFiles,
                rawSettings,
                preferencesManager
            )
            if (wasMigrated) {
                physicalFiles = videosDir.listFiles() ?: emptyArray()
            }

            // 2. Garbage Collection (with 60s grace period)
            val (_, cleanSettings) = performGarbageCollection(physicalFiles, migratedSettings)

            // 3. Pagination Clean-up
            val playlistManager = PlaylistManager(context, preferencesManager)
            val collapseOccurred = playlistManager.collapseEmptyPages(cleanSettings)

            // 4. Save & Notify if changed
            if (wasMigrated || cleanSettings.size != rawSettings.size || collapseOccurred) {
                preferencesManager.savePlaylistSettings(cleanSettings)
                WallpaperEventBus.emit(WallpaperEvent.PlaylistReordered())
            }
        }
    }

    private data class BundledDefaultVideo(
        val resourceId: Int,
        val fileName: String,
        val displayName: String,
        val slot: WallpaperSlot
    )

    /**
     * Copies the bundled Light/Dark default videos into app storage on fresh installs only.
     *
     * Gate: [PreferencesManager.isDefaultVideosSeeded] must be false AND there must be no
     * existing playlist entries and no active/anchor slot state — so existing users are
     * never clobbered and a cleared slot is never resurrected after Clear. Existing-user
     * detections mark the seeded flag (upgrade users must never resurrect defaults after
     * emptying their library); only an unavailable external files dir leaves it unset to
     * retry next launch.
     *
     * Atomicity: both resources are copied to `<fileName>.tmp`, verified non-empty, and
     * renamed into place BEFORE any preferences are written. A failure/kill during the
     * copy phase therefore leaves no persisted half-seed and no truncated file at the
     * final path (leftover `.tmp` files are deleted in `catch` and on retry).
     *
     * Bundled defaults intentionally bypass [preFlightValidate] and therefore the
     * MediaAnalyzer hardware-codec import gate: they are first-party assets and must
     * never be rejected by a device-capability check on a low-end decoder.
     *
     * @return true if seeding ran (and the seeded flag was set).
     */
    private suspend fun seedDefaultVideosIfNeeded(preferencesManager: PreferencesManager): Boolean {
        if (preferencesManager.isDefaultVideosSeeded()) return false
        if (context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) == null) {
            FileLogger.w(tag, "Default video seeding skipped: external files dir unavailable; will retry next launch.")
            return false
        }
        if (preferencesManager.getPlaylistSettings().isNotEmpty()) {
            // Existing (pre-seeding) user: mark seeded so emptying the library
            // later can never resurrect the defaults on a subsequent cold start.
            preferencesManager.setDefaultVideosSeeded(true)
            return false
        }
        val hasActiveSlot = preferencesManager.getAllSlotStates().values.any {
            it.activeVideoFileName != null || it.anchorVideoFileName != null
        }
        if (hasActiveSlot) {
            preferencesManager.setDefaultVideosSeeded(true)
            return false
        }

        val videosDir = getAppSpecificAlbumStorageDir(context, videosDirectoryName)
        val defaults = listOf(
            BundledDefaultVideo(
                resourceId = R.raw.rowing_past_the_break_day_pixel10,
                fileName = "rowing_past_the_break_day_pixel10.mp4",
                displayName = "Rowing Past the Break (Day)",
                slot = WallpaperSlot.HOME_LIGHT
            ),
            BundledDefaultVideo(
                resourceId = R.raw.rowing_past_the_break_dawn_pixel10,
                fileName = "rowing_past_the_break_dawn_pixel10.mp4",
                displayName = "Rowing Past the Break (Dawn)",
                slot = WallpaperSlot.HOME_DARK
            )
        )

        // Phase A: copy BOTH defaults to temp files and atomically rename into place.
        // No preferences are written yet, so a failure here cannot half-seed.
        val copied = mutableListOf<Pair<BundledDefaultVideo, Long>>()
        try {
            for (spec in defaults) {
                val destFile = File(videosDir, spec.fileName)
                val tmpFile = File(videosDir, "${spec.fileName}.tmp")
                if (tmpFile.exists()) tmpFile.delete()
                try {
                    context.resources.openRawResource(spec.resourceId).use { inputStream ->
                        copyStreamToFile(inputStream, tmpFile)
                    }
                    check(tmpFile.exists() && tmpFile.length() > 0L) {
                        "Default video seeding failed: ${spec.fileName} missing/empty after copy."
                    }
                    if (destFile.exists()) destFile.delete()
                    check(tmpFile.renameTo(destFile)) {
                        "Default video seeding failed: could not atomically place ${spec.fileName}."
                    }
                    check(destFile.length() > 0L) {
                        "Default video seeding failed: ${spec.fileName} empty after rename."
                    }
                    copied += spec to destFile.length()
                } catch (e: Exception) {
                    tmpFile.delete()
                    throw e
                }
            }
            // Phase B: both files are complete on disk — only now persist preferences.
            for ((spec, copiedSize) in copied) {
                preferencesManager.updateVideoSettings(spec.slot, spec.fileName) { current ->
                    current.copy(
                        displayName = spec.displayName,
                        expectedFileSize = copiedSize
                    )
                }
                val uriString = Uri.fromFile(File(videosDir, spec.fileName)).toString()
                preferencesManager.saveActiveVideoUri(spec.slot, uriString)
                preferencesManager.saveAnchorVideoUri(spec.slot, uriString)
            }
        } catch (e: CancellationException) {
            for (spec in defaults) {
                File(videosDir, "${spec.fileName}.tmp").delete()
            }
            throw e
        } catch (e: Exception) {
            for (spec in defaults) {
                File(videosDir, "${spec.fileName}.tmp").delete()
            }
            FileLogger.e(tag, "Default video seeding failed; will retry next launch.", e)
            return false
        }
        preferencesManager.setDefaultVideosSeeded(true)
        FileLogger.i(tag, "Seeded bundled default Light/Dark videos.")
        return true
    }

    /**
     * Migrates legacy video files to the new UUID-based naming convention and cleans up corrupted files.
     *
     * @param videosDir The directory where video files are physically stored.
     * @param physicalFiles The array of currently existing physical video files.
     * @param persistedSettings The list of VideoSettings loaded from PreferencesManager.
     * @param preferencesManager The manager instance to sync the active video URI if a rename occurs.
     * @return A Pair containing the updated list of settings and a boolean indicating if changes (like renames/deletes) occurred.
     */
    private fun performDataMigration(
        videosDir: java.io.File,
        physicalFiles: Array<java.io.File>,
        persistedSettings: List<org.maocide.undeadwallpaper.model.VideoSettings>,
        preferencesManager: PreferencesManager
    ): Pair<MutableList<org.maocide.undeadwallpaper.model.VideoSettings>, Boolean> {
        var settingsChanged = false
        val updatedSettings = mutableListOf<org.maocide.undeadwallpaper.model.VideoSettings>()
        // The same physical file may be referenced by several slots; rename it once.
        val renames = mutableMapOf<String, String>()

        for (setting in persistedSettings) {
            val alreadyRenamedTo = renames[setting.fileName]
            if (alreadyRenamedTo != null) {
                val renamedFile = java.io.File(videosDir, alreadyRenamedTo)
                updatedSettings.add(
                    setting.copy(
                        fileName = alreadyRenamedTo,
                        expectedFileSize = renamedFile.length(),
                        displayName = setting.displayName ?: setting.fileName
                    )
                )
                continue
            }
            val file = physicalFiles.find { it.name == setting.fileName }
            if (file != null) {
                if (setting.expectedFileSize == null) {
                    settingsChanged = true

                    // Rename ALL legacy files to UUID
                    val originalName = setting.fileName
                    val newFileName = "video_${java.util.UUID.randomUUID()}.mp4"
                    val newFile = java.io.File(videosDir, newFileName)
                    if (file.renameTo(newFile)) {
                        renames[originalName] = newFileName
                        evictCachedThumbnail(originalName)
                        updatedSettings.add(
                            setting.copy(
                                fileName = newFileName,
                                expectedFileSize = newFile.length(),
                                displayName = originalName
                            )
                        )

                        // Keep every slot's active/anchor video in sync with the rename
                        preferencesManager.renameSlotVideoFile(originalName, newFileName)
                    } else {
                        updatedSettings.add(setting.copy(expectedFileSize = file.length(), displayName = originalName))
                    }
                } else if (setting.expectedFileSize != file.length()) {
                    // Inconsistency found
                    FileLogger.e(tag, "File is corrupted, deleting video ${file.name}")
                    file.delete()
                    evictCachedThumbnail(file.name)
                    settingsChanged = true
                    // Do not add to updatedSettings so it gets removed from the playlist
                } else {
                    updatedSettings.add(setting)
                }
            } else {
                updatedSettings.add(setting) // File missing physically, will be filtered out below
            }
        }
        return Pair(updatedSettings, settingsChanged)
    }

    /**
     * Reconciles physical files with persisted settings, securely deleting unindexed "orphaned"
     * physical files and purging settings that point to missing physical files.
     *
     * @param physicalFiles The array of currently existing physical video files.
     * @param persistedSettings The mutable list of VideoSettings after migration.
     * @return A Pair containing the cleaned array of physical files and the cleaned list of VideoSettings.
     */
    private fun performGarbageCollection(
        physicalFiles: Array<java.io.File>,
        persistedSettings: MutableList<org.maocide.undeadwallpaper.model.VideoSettings>
    ): Pair<Array<java.io.File>, MutableList<org.maocide.undeadwallpaper.model.VideoSettings>> {
        val persistedFileNames = persistedSettings.map { it.fileName }.toMutableList()

        // Identify physical files that are NOT in the persisted list (e.g., injected or orphaned files)
        val physicalFileNames = physicalFiles.map { it.name }.toSet()
        val orphanedFiles = physicalFiles.filter { it.name !in persistedFileNames }

        // Security / Garbage Collection: Delete unindexed physical files
        var cleanPhysicalFiles = physicalFiles
        if (orphanedFiles.isNotEmpty()) {
            val now = System.currentTimeMillis()
            for (file in orphanedFiles) {
                val lastModified = file.lastModified()
                val ageMs = now - lastModified
                if (lastModified > 0L && ageMs < ORPHAN_GRACE_PERIOD_MS) {
                    FileLogger.d(tag, "Skipping fresh unindexed file (in grace period, age=${ageMs}ms): ${file.name}")
                    continue
                }
                FileLogger.w(tag, "Deleting unindexed/injected physical file: ${file.name}")
                file.delete()
                evictCachedThumbnail(file.name)
            }
            cleanPhysicalFiles = physicalFiles.filter { it.name in persistedFileNames }.toTypedArray()
        }

        // Identify files in the persisted list that no longer exist physically
        persistedFileNames.retainAll(physicalFileNames)
        persistedSettings.retainAll { it.fileName in physicalFileNames }

        // Garbage Collection: Prune orphaned cached thumbnails and ambient backdrops
        try {
            val thumbnailsDir = getAppSpecificAlbumStorageDir(context, THUMBNAILS_DIR)
            val physicalThumbnailFiles = thumbnailsDir.listFiles() ?: emptyArray()
            val expectedThumbnailNames =
                cleanPhysicalFiles.map { "${it.nameWithoutExtension}$THUMBNAIL_EXTENSION" }.toSet()
            val deadline = System.currentTimeMillis() + THUMBNAIL_GC_TIME_BUDGET_MS
            var prunedCount = 0

            val now = System.currentTimeMillis()
            for (thumb in physicalThumbnailFiles) {
                if (prunedCount >= MAX_THUMBNAIL_PRUNES_PER_PASS || System.currentTimeMillis() >= deadline) {
                    FileLogger.d(tag, "Thumbnail GC budget reached (pruned: $prunedCount). Deferring remainder.")
                    break
                }
                val thumbAgeMs = now - thumb.lastModified()
                if (thumb.lastModified() > 0L && thumbAgeMs < ORPHAN_GRACE_PERIOD_MS) {
                    continue
                }
                if (thumb.isFile && !thumb.name.startsWith(".") && thumb.name !in expectedThumbnailNames) {
                    if (thumb.delete()) {
                        evictCachedThumbnail("${thumb.nameWithoutExtension}.mp4")
                        prunedCount++
                        FileLogger.w(tag, "Deleting orphaned thumbnail: ${thumb.name}")
                    }
                }
            }

            // Ambient backdrops are per-physical-file (shared across slots): expected iff
            // the physical video survives GC. Same grace period and prune budget as thumbnails.
            val ambientDir = getAppSpecificAlbumStorageDir(context, AMBIENT_DIR)
            val physicalAmbientFiles = ambientDir.listFiles() ?: emptyArray()
            val expectedAmbientNames = cleanPhysicalFiles.map { "${it.nameWithoutExtension}$AMBIENT_EXTENSION" }.toSet()
            for (ambient in physicalAmbientFiles) {
                if (prunedCount >= MAX_THUMBNAIL_PRUNES_PER_PASS || System.currentTimeMillis() >= deadline) {
                    break
                }
                val ambientAgeMs = now - ambient.lastModified()
                if (ambient.lastModified() > 0L && ambientAgeMs < ORPHAN_GRACE_PERIOD_MS) {
                    continue
                }
                if (ambient.isFile && !ambient.name.startsWith(".") && ambient.name !in expectedAmbientNames) {
                    if (ambient.delete()) {
                        prunedCount++
                        FileLogger.w(tag, "Deleting orphaned ambient backdrop: ${ambient.name}")
                    }
                }
            }
        } catch (e: Exception) {
            FileLogger.e(tag, "Failed to garbage collect thumbnails", e)
        }

        return Pair(cleanPhysicalFiles, persistedSettings)
    }

    companion object {
        private val fileOpsMutex = Mutex()
        private const val THUMBNAILS_DIR = "thumbnails"
        private const val AMBIENT_DIR = "ambient"
        private const val THUMBNAIL_EXTENSION = ".jpg"
        private const val AMBIENT_EXTENSION = ".ambient.jpg"
        private const val ORPHAN_GRACE_PERIOD_MS = 60_000L
        private const val MAX_THUMBNAIL_PRUNES_PER_PASS = 50
        private const val THUMBNAIL_GC_TIME_BUDGET_MS = 15L
        private const val THUMBNAIL_CACHE_MAX_SIZE_KB = 16 * 1024 // 16 MB (~32-40 512x512 RGB_565 bitmaps)

        private val thumbnailCache = object : android.util.LruCache<String, Bitmap>(THUMBNAIL_CACHE_MAX_SIZE_KB) {
            override fun sizeOf(key: String, value: Bitmap): Int {
                return (value.byteCount / 1024).coerceAtLeast(1)
            }
        }
    }

    /**
     * Performs an O(1) non-blocking lookup in the in-memory thumbnail LruCache.
     */
    fun getCachedThumbnail(fileName: String): Bitmap? {
        val cached = thumbnailCache.get(fileName)
        if (cached != null && !cached.isRecycled) {
            return cached
        }
        if (cached != null && cached.isRecycled) {
            thumbnailCache.remove(fileName)
        }
        return null
    }

    /**
     * Evicts a thumbnail from the in-memory LruCache.
     */
    fun evictCachedThumbnail(fileName: String) {
        thumbnailCache.remove(fileName)
    }

    /** Slots that reference [fileName] in [persistedSettings]; defaults to HOME_LIGHT when unlisted. */
    private fun slotsForFile(
        fileName: String,
        persistedSettings: List<org.maocide.undeadwallpaper.model.VideoSettings>
    ): List<org.maocide.undeadwallpaper.model.WallpaperSlot> {
        val slots = persistedSettings.filter { it.fileName == fileName }.map { it.slot }.distinct()
        return slots.ifEmpty { listOf(org.maocide.undeadwallpaper.model.WallpaperSlot.HOME_LIGHT) }
    }

    /**
     * Asynchronously generates thumbnails and extracts metadata/colors for the cleaned video files.
     * Limits concurrent processing to avoid OOM errors.
     *
     * @param physicalFiles The cleaned array of physical video files.
     * @param persistedSettings The cleaned list of VideoSettings.
     * @param preferencesManager The manager instance to persist newly extracted metadata/colors.
     * @return A fully populated list of RecentFile objects ready for the UI layer.
     */
    private suspend fun generateThumbnailsAsync(
        physicalFiles: Array<java.io.File>,
        persistedSettings: List<org.maocide.undeadwallpaper.model.VideoSettings>,
        preferencesManager: PreferencesManager
    ): List<RecentFile> = kotlinx.coroutines.coroutineScope {
        val physicalFileMap = physicalFiles.associateBy { it.name }
        val semaphore = kotlinx.coroutines.sync.Semaphore(4) // Limit to 4 concurrent thumbnail generations

        persistedSettings.mapNotNull { setting ->
            val fileName = setting.fileName
            val file = physicalFileMap[fileName]
            if (file != null) {
                async {
                    semaphore.withPermit {
                        try {
                            kotlinx.coroutines.currentCoroutineContext()
                                .ensureActive() // Allow cancellation before heavy processing

                            // Reuse the per-slot VideoSettings snapshot for this entry;
                            // avoids a (slot-blind) prefs bridge lookup per file.
                            val currentSettings = setting
                            val thumbnail = if (currentSettings.primaryColor == null) {
                                // Only decode/generate upfront if WallpaperColors haven't been extracted yet
                                val generated = getOrGenerateThumbnail(file)
                                if (generated != null) {
                                    thumbnailCache.put(file.name, generated)
                                    val colors = MediaAnalyzer.extractWallpaperColors(generated)
                                    if (colors != null) {
                                        // Shared file metadata: sync it into every slot entry for this file.
                                        for (slot in slotsForFile(fileName, persistedSettings)) {
                                            preferencesManager.updateVideoSettings(slot, fileName) { settings ->
                                                settings.copy(
                                                    primaryColor = colors.primaryColor,
                                                    secondaryColor = colors.secondaryColor,
                                                    tertiaryColor = colors.tertiaryColor,
                                                    colorHints = colors.colorHints
                                                )
                                            }
                                        }
                                    }
                                }
                                generated
                            } else {
                                // Already indexed: return cached bitmap if warm in memory, otherwise lazy-load on scroll
                                getCachedThumbnail(file.name)
                            }

                            var durationMs = currentSettings.durationMs
                            var width = currentSettings.width
                            var height = currentSettings.height
                            var fps = currentSettings.fps

                            // If metadata is missing, extract and save it
                            if (durationMs == null || width == null || height == null || fps == null) {
                                try {
                                    kotlinx.coroutines.currentCoroutineContext()
                                        .ensureActive() // Check before extracting metadata

                                    val metadata = MediaAnalyzer.extractVideoMetadata(file.path)

                                    durationMs = metadata.durationMs
                                    width = metadata.width
                                    height = metadata.height
                                    fps = metadata.fps

                                    for (slot in slotsForFile(fileName, persistedSettings)) {
                                        preferencesManager.updateVideoSettings(slot, fileName) { settings ->
                                            settings.copy(
                                                durationMs = durationMs,
                                                width = width,
                                                height = height,
                                                fps = fps
                                            )
                                        }
                                    }
                                } catch (e: Exception) {
                                    if (e is CancellationException) {
                                        ensureActive()
                                    }
                                    FileLogger.e(tag, "Error extracting metadata", e)
                                }
                            }

                            RecentFile(
                                file = file,
                                thumbnail = thumbnail,
                                durationMs = durationMs ?: 0L,
                                width = width ?: 0,
                                height = height ?: 0,
                                sizeBytes = file.length(),
                                fps = fps ?: 0
                            )
                        } catch (e: Exception) {
                            if (e is CancellationException) {
                                ensureActive()
                            }
                            FileLogger.e(tag, "Error loading thumbnail", e)
                            RecentFile(file, null, sizeBytes = file.length())
                        }
                    }
                }
            } else {
                null
            }
        }.awaitAll()
    }

    /**
     * Extracts a scaled thumbnail from a video file without loading massive 4K raw frames into memory.
     *
     * @param filePath The path of the video file.
     * @return The scaled thumbnail bitmap, or null if creation failed.
     */
    private fun createVideoThumbnail(filePath: String): Bitmap? {
        val retriever = android.media.MediaMetadataRetriever()
        return try {
            retriever.setDataSource(filePath)
            // minSdk is 28: getScaledFrameAtTime scales hardware-decoded frame directly to max 512x512
            retriever.getScaledFrameAtTime(
                -1L,
                android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                512,
                512
            ) ?: retriever.frameAtTime
        } catch (_: Exception) {
            FileLogger.w(tag, "Thumbnail failure. Media corrupted.")
            null
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
                // Ignore release exceptions
            }
        }
    }

    /**
     * Memory-cached wrapper strictly for UI list lazy-loading.
     * Decodes downsampled thumbnails (128x128 RGB_565) suitable for 64dp list items,
     * conserving memory and maximizing scroll performance.
     * Does not alter the uncached ingestion validation gate inside [getOrGenerateThumbnail].
     */
    fun getOrLoadThumbnailCached(videoFile: File, reqWidth: Int = 128, reqHeight: Int = 128): Bitmap? {
        getCachedThumbnail(videoFile.name)?.let { return it }

        val thumbnailFile = getThumbnailFile(videoFile)

        if (thumbnailFile.exists()) {
            val boundsOptions = android.graphics.BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            android.graphics.BitmapFactory.decodeFile(thumbnailFile.absolutePath, boundsOptions)
            val sampleSize = calculateInSampleSize(boundsOptions, reqWidth, reqHeight)
            val decodeOptions = android.graphics.BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val decoded = android.graphics.BitmapFactory.decodeFile(thumbnailFile.absolutePath, decodeOptions)
            if (decoded != null) {
                thumbnailCache.put(videoFile.name, decoded)
                return decoded
            }
        }

        val fullBitmap = getOrGenerateThumbnail(videoFile) ?: return null
        val scaled = if (fullBitmap.width > reqWidth || fullBitmap.height > reqHeight) {
            Bitmap.createScaledBitmap(fullBitmap, reqWidth, reqHeight, true)
        } else {
            fullBitmap
        }
        thumbnailCache.put(videoFile.name, scaled)
        return scaled
    }

    /**
     * Gets a cached thumbnail from disk, or generates and caches one if missing.
     * Downsamples legacy cached files if they exceed thumbnail bounds.
     */
    fun getOrGenerateThumbnail(videoFile: File): Bitmap? {
        val thumbnailFile = getThumbnailFile(videoFile)

        if (thumbnailFile.exists()) {
            val boundsOptions = android.graphics.BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            android.graphics.BitmapFactory.decodeFile(thumbnailFile.absolutePath, boundsOptions)
            val sampleSize = calculateInSampleSize(boundsOptions, 512, 512)
            val decodeOptions = android.graphics.BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565 // Conserves 50% memory for thumbnails
            }
            return android.graphics.BitmapFactory.decodeFile(thumbnailFile.absolutePath, decodeOptions)
        }

        val bitmap = createVideoThumbnail(videoFile.absolutePath)
        if (bitmap != null) {
            try {
                java.io.FileOutputStream(thumbnailFile).use { out ->
                    bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, out)
                }
            } catch (e: Exception) {
                FileLogger.e(tag, "Failed to cache thumbnail", e)
            }
        }
        return bitmap
    }

    /**
     * Resolves a video filename directly inside the app-managed videos directory.
     */
    fun getVideoFile(fileName: String): File {
        return File(getAppSpecificAlbumStorageDir(context, videosDirectoryName), fileName)
    }

    private fun getThumbnailFile(videoFile: File): File {
        val thumbnailsDir = getAppSpecificAlbumStorageDir(context, THUMBNAILS_DIR)
        return File(thumbnailsDir, "${videoFile.nameWithoutExtension}$THUMBNAIL_EXTENSION")
    }

    private fun getAmbientFile(videoFile: File): File {
        val ambientDir = getAppSpecificAlbumStorageDir(context, AMBIENT_DIR)
        return File(ambientDir, "${videoFile.nameWithoutExtension}$AMBIENT_EXTENSION")
    }

    /**
     * Resolves a persisted media [Uri] into a physical local [File] inside app-managed storage.
     * Supports both `file://` URIs and fallback filename lookups in the videos directory.
     */
    fun resolveLocalVideoFile(uri: Uri): File? {
        if (uri.scheme == "file" && !uri.path.isNullOrBlank()) {
            return File(uri.path!!)
        }
        val fileName = uri.lastPathSegment
        if (fileName.isNullOrBlank()) return null
        return getVideoFile(fileName)
    }

    /**
     * Gets or generates the cached ambient blurred backdrop for a local video [Uri].
     * Returns null safely for non-file resources or missing files.
     */
    fun getOrGenerateAmbientBackdrop(uri: Uri): Bitmap? {
        val videoFile = resolveLocalVideoFile(uri) ?: return null
        if (!videoFile.exists()) return null
        return getOrGenerateAmbientBackdrop(videoFile)
    }

    /** Gets or generates the cached ambient blurred backdrop for a local video URI string. */
    fun getOrGenerateAmbientBackdrop(uriString: String): Bitmap? {
        if (uriString.isBlank()) return null
        return getOrGenerateAmbientBackdrop(Uri.parse(uriString))
    }

    /**
     * Gets a cached ambient blurred backdrop (~96x96 RGB_565) from disk, or generates and
     * caches one Just-In-Time from the video's thumbnail if missing. The cache file is
     * per-physical-file (`<name>.ambient.jpg`), shared across slots referencing that file.
     */
    fun getOrGenerateAmbientBackdrop(videoFile: File): Bitmap? {
        val ambientFile = getAmbientFile(videoFile)

        if (ambientFile.exists() && ambientFile.length() > 0L) {
            val decodeOptions = android.graphics.BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            val cached = android.graphics.BitmapFactory.decodeFile(ambientFile.absolutePath, decodeOptions)
            if (cached != null) {
                return cached
            }
        }

        if (!videoFile.exists()) return null

        val baseThumb = getOrGenerateThumbnail(videoFile) ?: return null
        val ambientBitmap = BlurHelper.generateAmbientBitmap(baseThumb)
        if (baseThumb !== ambientBitmap && !baseThumb.isRecycled) {
            baseThumb.recycle()
        }

        if (ambientBitmap != null) {
            try {
                java.io.FileOutputStream(ambientFile).use { out ->
                    ambientBitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 92, out)
                }
            } catch (e: Exception) {
                FileLogger.e(tag, "Failed to cache ambient backdrop", e)
            }
        }
        return ambientBitmap
    }

    /**
     * Deletes a video file and its thumbnail only when no slot references it
     * any more (playlist entry, active video or anchor video in any slot).
     * The same physical file may serve several slots; it survives until the
     * last reference is removed.
     *
     * @return True if the physical video file was deleted, false if kept.
     */
    fun deleteVideoAndThumbnailIfUnreferenced(videoFile: File): Boolean {
        val preferencesManager = PreferencesManager(context, prefsName)
        val referenced =
            preferencesManager.getPlaylistSettings().any { it.fileName == videoFile.name } ||
                preferencesManager.getAllSlotStates().values.any {
                    it.activeVideoFileName == videoFile.name || it.anchorVideoFileName == videoFile.name
                }
        if (referenced) {
            FileLogger.d(tag, "Keeping ${videoFile.name}: still referenced by at least one slot.")
            return false
        }
        return deleteVideoAndThumbnail(videoFile)
    }

    /**
     * Deletes a video file along with its cached thumbnail and ambient backdrop from disk
     * (forced; prefer [deleteVideoAndThumbnailIfUnreferenced] for per-slot removal —
     * the ambient file is per-physical-file and shared across slots, so it may only be
     * deleted once the physical video itself goes).
     *
     * @param videoFile The video file to be deleted.
     * @return True if the physical video file was deleted, false otherwise.
     */
    fun deleteVideoAndThumbnail(videoFile: File): Boolean {
        evictCachedThumbnail(videoFile.name)
        val thumbnailFile = getThumbnailFile(videoFile)
        if (thumbnailFile.exists()) {
            thumbnailFile.delete()
        }
        val ambientFile = getAmbientFile(videoFile)
        if (ambientFile.exists()) {
            ambientFile.delete()
        }
        return if (videoFile.exists()) videoFile.delete() else false
    }

    private fun calculateInSampleSize(
        options: android.graphics.BitmapFactory.Options,
        reqWidth: Int,
        reqHeight: Int
    ): Int {
        val (height: Int, width: Int) = options.outHeight to options.outWidth
        var inSampleSize = 1
        if (height > reqHeight || width > reqWidth) {
            val halfHeight: Int = height / 2
            val halfWidth: Int = width / 2
            while (halfHeight / inSampleSize >= reqHeight && halfWidth / inSampleSize >= reqWidth) {
                inSampleSize *= 2
            }
        }
        return inSampleSize
    }

    /**
     * Gets the app-specific album storage directory.
     *
     * @param context The application context.
     * @param albumName The name of the album.
     * @return The directory file.
     */
    private fun getAppSpecificAlbumStorageDir(context: Context, albumName: String): File {
        val file = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES), albumName)
        if (!file.exists() && !file.mkdirs()) {
            FileLogger.e(tag, "Failed to create directory: $albumName")
        }
        return file
    }

    /**
     * Copies an input stream to a file.
     *
     * @param inputStream The input stream to copy from.
     * @param outputFile The file to copy to.
     */
    private suspend fun copyStreamToFile(inputStream: InputStream, outputFile: File, maxBytes: Long = 524_288_000L) {
        inputStream.use { input ->
            FileOutputStream(outputFile).use { output ->
                val buffer = ByteArray(64 * 1024)
                var byteCount: Int
                var totalBytesCopied = 0L
                while (input.read(buffer).also { byteCount = it } != -1) {
                    kotlinx.coroutines.currentCoroutineContext()
                        .ensureActive() // Checks for coroutine cancellation without yielding thread

                    totalBytesCopied += byteCount
                    if (totalBytesCopied > maxBytes) {
                        throw SizeLimitExceededException()
                    }

                    output.write(buffer, 0, byteCount)
                }
            }
        }
    }
}
