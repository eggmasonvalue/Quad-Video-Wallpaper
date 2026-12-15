package org.maocide.undeadwallpaper.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.os.PowerManager
import androidx.core.net.toUri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.maocide.undeadwallpaper.R
import org.maocide.undeadwallpaper.UndeadWallpaperApplication
import org.maocide.undeadwallpaper.data.PlaylistManager
import org.maocide.undeadwallpaper.data.PreferencesManager
import org.maocide.undeadwallpaper.data.SlotResolver
import org.maocide.undeadwallpaper.data.VideoFileManager
import org.maocide.undeadwallpaper.event.WallpaperEvent
import org.maocide.undeadwallpaper.event.WallpaperEventBus
import org.maocide.undeadwallpaper.model.KineticEffectType
import org.maocide.undeadwallpaper.model.PlaybackMode
import org.maocide.undeadwallpaper.model.RecentFile
import org.maocide.undeadwallpaper.model.SlotTarget
import org.maocide.undeadwallpaper.model.StartTime
import org.maocide.undeadwallpaper.model.StatusBarColor
import org.maocide.undeadwallpaper.model.UiModeKind
import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.model.WallpaperSlot
import org.maocide.undeadwallpaper.ui.theme.isSystemDarkMode
import org.maocide.undeadwallpaper.utils.FileLogger
import java.io.File

/** Per-slot UI snapshot: what the slot holds and how it resolves. */
data class SlotUiInfo(
    val slot: WallpaperSlot,
    val activeFileName: String? = null,
    val playlist: List<VideoSettings> = emptyList(),
    val playbackMode: PlaybackMode = PlaybackMode.LOOP,
    val populated: Boolean = false,
    val resolution: SlotResolver.Resolution = SlotResolver.Resolution(
        requestedSlot = slot,
        resolvedSlot = null,
        fallback = SlotResolver.FallbackKind.NONE
    )
) {
    /** The video the wallpaper/preview would actually show for this slot. */
    val previewFileName: String? get() = activeFileName ?: playlist.firstOrNull()?.fileName
    val isDirect: Boolean get() = slot == resolution.resolvedSlot
}

data class UiState(
    val selectedSlot: WallpaperSlot = WallpaperSlot.HOME_LIGHT,
    val slotStates: Map<WallpaperSlot, SlotUiInfo> = WallpaperSlot.entries.associateWith { SlotUiInfo(it) },
    val allLibraryVideos: List<RecentFile> = emptyList(),
    val startTime: StartTime = StartTime.RESUME,
    val statusBarColor: StatusBarColor = StatusBarColor.AUTO,
    val parallaxEnabled: Boolean = false,
    val parallaxStrength: Float = 0.4f,
    val kineticEffect: KineticEffectType = KineticEffectType.NONE,
    val kineticIntensity: Float = 1.0f,
    val hapticsEnabled: Boolean = false,
    val floatingPreviewEnabled: Boolean = false,
    val loggingEnabled: Boolean = false,
    val isBatteryOptimizationIgnored: Boolean = true,
    val editingVideo: VideoSettings? = null,
    /** Incremented on transform reset so sheet sliders re-seed from the reset values. */
    val editingResetNonce: Int = 0,
    val isImporting: Boolean = false,
    val snackbarMessage: String? = null
) {
    val selectedInfo: SlotUiInfo get() = slotStates[selectedSlot] ?: SlotUiInfo(selectedSlot)

    /** Resolved slot for the currently selected target/mode (preview semantics). */
    val resolvedSlot: WallpaperSlot? get() = selectedInfo.resolution.resolvedSlot

    fun infoFor(slot: WallpaperSlot): SlotUiInfo = slotStates[slot] ?: SlotUiInfo(slot)

    fun libraryFile(fileName: String?): RecentFile? =
        allLibraryVideos.firstOrNull { it.file.name == fileName }

    /** RecentFile for a slot's resolved preview video, if any. */
    fun previewFileFor(slot: WallpaperSlot): RecentFile? {
        val info = infoFor(slot)
        val resolved = info.resolution.resolvedSlot ?: return null
        val resolvedInfo = infoFor(resolved)
        return libraryFile(resolvedInfo.previewFileName)
    }

}

/**
 * Single-activity ViewModel backing the Compose settings / about screens.
 *
 * Owns all writes to [PreferencesManager] / [PlaylistManager] /
 * [VideoFileManager] and emits [WallpaperEvent]s so wallpaper engines react.
 */
class SettingsViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = PreferencesManager(application)
    private val playlistManager = PlaylistManager(application, prefs)
    private val videoFileManager = VideoFileManager(application)

    /** Serializes per-video sheet writes: a new persist cancels the prior one. */
    private var persistJob: Job? = null

    private val _state = MutableStateFlow(
        UiState(
            selectedSlot = if (application.isSystemDarkMode()) {
                WallpaperSlot.HOME_DARK
            } else {
                WallpaperSlot.HOME_LIGHT
            }
        )
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    init {
        refresh()
    }

    // ----------------------------------------------------------------------------------
    // Loading / refresh
    // ----------------------------------------------------------------------------------

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            // First-launch seeding/maintenance must finish before any slot/library
            // read, otherwise a refresh that wins fileOpsMutex first would publish
            // a permanently stale empty snapshot (no bus collection in the VM).
            UndeadWallpaperApplication.startupMaintenanceJob?.join()
            val library = try {
                videoFileManager.loadRecentFiles(performMaintenance = false)
                    .distinctBy { it.file.name }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                FileLogger.e(TAG, "Failed to load library", e)
                emptyList()
            }
            val videosDir = videoDir()
            val slotStates = WallpaperSlot.entries.associateWith { slot ->
                val slotState = prefs.getSlotState(slot)
                SlotUiInfo(
                    slot = slot,
                    activeFileName = slotState.activeVideoFileName,
                    playlist = prefs.getPlaylistSettings(slot),
                    playbackMode = slotState.playbackMode,
                    populated = prefs.isSlotPopulated(slot),
                    resolution = prefs.resolveSlot(slot.target, slot.mode)
                )
            }
            // Keep playlist-only files visible in the library even if the
            // non-destructive loader filtered them out.
            val mergedLibrary = (library + slotStates.values.flatMap { it.playlist }
                .mapNotNull { setting ->
                    if (library.any { it.file.name == setting.fileName }) null
                    else videosDir?.let { dir ->
                        val f = File(dir, setting.fileName)
                        if (f.exists()) RecentFile(f, null, sizeBytes = f.length()) else null
                    }
                }).distinctBy { it.file.name }

            _state.update { current ->
                current.copy(
                    slotStates = slotStates,
                    allLibraryVideos = mergedLibrary,
                    startTime = prefs.getStartTime(),
                    statusBarColor = prefs.getStatusBarColor(),
                    parallaxEnabled = prefs.isParallaxEnabled(),
                    parallaxStrength = prefs.getParallaxStrength(),
                    kineticEffect = prefs.getKineticEffectType(),
                    kineticIntensity = prefs.getKineticIntensity(),
                    hapticsEnabled = prefs.isKineticHapticsEnabled(),
                    floatingPreviewEnabled = prefs.isFloatingPreviewEnabled(),
                    loggingEnabled = prefs.isLoggingEnabled(),
                    isBatteryOptimizationIgnored = isBatteryOptimizationIgnored(),
                    editingVideo = current.editingVideo?.let { editing ->
                        prefs.getPlaylistSettings(editing.slot)
                            .firstOrNull { it.fileName == editing.fileName } ?: editing
                    }
                )
            }
        }
    }

    fun refreshBatteryOptimizationState() {
        _state.update { it.copy(isBatteryOptimizationIgnored = isBatteryOptimizationIgnored()) }
    }

    private fun isBatteryOptimizationIgnored(): Boolean {
        val pm = getApplication<Application>()
            .getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return true
        return pm.isIgnoringBatteryOptimizations(getApplication<Application>().packageName)
    }

    private fun videoDir(): File? =
        getApplication<Application>().getExternalFilesDir(android.os.Environment.DIRECTORY_MOVIES)
            ?.let { File(it, "videos") }

    fun fileFor(fileName: String): File? =
        _state.value.libraryFile(fileName)?.file ?: videoDir()?.let { File(it, fileName) }

    fun uriFor(fileName: String?): Uri? {
        if (fileName.isNullOrBlank()) return null
        val file = libraryFile(fileName) ?: return null
        return Uri.fromFile(file)
    }

    private fun libraryFile(fileName: String): File? =
        _state.value.allLibraryVideos.firstOrNull { it.file.name == fileName }?.file
            ?: videoDir()?.let { File(it, fileName) }?.takeIf { it.exists() }

    /** URI the preview card should show for [slot] (resolved fallback aware). */
    fun previewUriFor(slot: WallpaperSlot): Uri? {
        val s = _state.value
        val resolved = s.infoFor(slot).resolution.resolvedSlot ?: return null
        val fileName = s.infoFor(resolved).previewFileName ?: return null
        libraryFile(fileName)?.let { return Uri.fromFile(it) }
        return prefs.getActiveVideoUri(resolved)?.toUri()
    }

    // ----------------------------------------------------------------------------------
    // Slot selection
    // ----------------------------------------------------------------------------------

    fun selectSlot(slot: WallpaperSlot) {
        _state.update { it.copy(selectedSlot = slot) }
        viewModelScope.launch(Dispatchers.IO) {
            prefs.savePreviewSlot(slot)
        }
    }

    fun selectTarget(target: SlotTarget) {
        val current = _state.value.selectedSlot
        selectSlot(WallpaperSlot.of(target, current.mode))
    }

    fun selectMode(mode: UiModeKind) {
        val current = _state.value.selectedSlot
        selectSlot(WallpaperSlot.of(current.target, mode))
    }

    // ----------------------------------------------------------------------------------
    // Import / assignment
    // ----------------------------------------------------------------------------------

    fun importVideo(uri: Uri) {
        val slot = _state.value.selectedSlot
        viewModelScope.launch {
            _state.update { it.copy(isImporting = true) }
            try {
                val result = withContext(Dispatchers.IO) {
                    videoFileManager.createFileFromContentUri(uri)
                }
                when (result) {
                    is VideoFileManager.CopyResult.Success -> {
                        val copied = result.file
                        withContext(Dispatchers.IO) {
                            playlistManager.addToPlaylist(slot, copied.name)
                            prefs.updateVideoSettings(slot, copied.name) { current ->
                                current.copy(
                                    displayName = result.originalName,
                                    expectedFileSize = copied.length()
                                )
                            }
                            val fileUri = Uri.fromFile(copied).toString()
                            prefs.saveActiveVideoUri(slot, fileUri)
                            prefs.saveAnchorVideoUri(slot, fileUri)
                        }
                        WallpaperEventBus.emit(WallpaperEvent.PlaylistReordered(slot))
                        WallpaperEventBus.emit(WallpaperEvent.SlotVideoChanged(slot))
                        _state.update {
                            it.copy(snackbarMessage = getApplication<Application>()
                                .getString(R.string.video_added_message))
                        }
                    }
                    is VideoFileManager.CopyResult.SizeLimitExceeded -> showMessage(
                        R.string.error_file_too_large
                    )
                    is VideoFileManager.CopyResult.UnsupportedHardwareFormat -> showMessage(
                        R.string.error_unsupported_hardware_format
                    )
                    else -> showMessage(R.string.error_cannot_play_video)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                FileLogger.e(TAG, "Import failed", e)
                showMessage(R.string.error_cannot_play_video)
            } finally {
                _state.update { it.copy(isImporting = false) }
                refresh()
            }
        }
    }

    /** Assigns an already-imported library video to [slot] without re-importing. */
    fun assignLibraryVideoToSlot(slot: WallpaperSlot, fileName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            playlistManager.addToPlaylist(slot, fileName)
            val file = libraryFile(fileName)
            if (file != null) {
                val uriString = Uri.fromFile(file).toString()
                prefs.saveActiveVideoUri(slot, uriString)
                prefs.saveAnchorVideoUri(slot, uriString)
            }
            WallpaperEventBus.emit(WallpaperEvent.PlaylistReordered(slot))
            WallpaperEventBus.emit(WallpaperEvent.SlotVideoChanged(slot))
            refresh()
        }
    }

    fun setActiveVideo(slot: WallpaperSlot, fileName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val file = libraryFile(fileName)
            if (file != null) {
                prefs.saveActiveVideoUri(slot, Uri.fromFile(file).toString())
            }
            WallpaperEventBus.emit(WallpaperEvent.SlotVideoChanged(slot))
            refresh()
        }
    }

    /** Clears the slot's active/anchor video. Playlist entries (and files) are kept. */
    fun clearSlot(slot: WallpaperSlot) {
        viewModelScope.launch(Dispatchers.IO) {
            prefs.clearSlot(slot)
            WallpaperEventBus.emit(WallpaperEvent.SlotVideoChanged(slot))
            showMessage(R.string.slot_cleared_message)
            refresh()
        }
    }

    fun setSlotPlaybackMode(slot: WallpaperSlot, mode: PlaybackMode) {
        viewModelScope.launch(Dispatchers.IO) {
            prefs.setSlotPlaybackMode(slot, mode)
            WallpaperEventBus.emit(WallpaperEvent.SlotPlaybackModeChanged(slot))
            refresh()
        }
    }

    // ----------------------------------------------------------------------------------
    // Playlist editing
    // ----------------------------------------------------------------------------------

    fun moveInPlaylist(slot: WallpaperSlot, fromIndex: Int, toIndex: Int) {
        val names = _state.value.infoFor(slot).playlist.map { it.fileName }.toMutableList()
        if (fromIndex !in names.indices || toIndex !in names.indices) return
        names.add(toIndex, names.removeAt(fromIndex))
        viewModelScope.launch(Dispatchers.IO) {
            playlistManager.reorderPlaylist(slot, names)
            WallpaperEventBus.emit(WallpaperEvent.PlaylistReordered(slot))
            refresh()
        }
    }

    fun removeFromSlot(slot: WallpaperSlot, fileName: String) {
        viewModelScope.launch(Dispatchers.IO) {
            val nowUnreferenced = playlistManager.removeFromPlaylist(slot, fileName)
            if (nowUnreferenced) {
                libraryFile(fileName)?.let { videoFileManager.deleteVideoAndThumbnailIfUnreferenced(it) }
            }
            WallpaperEventBus.emit(WallpaperEvent.PlaylistReordered(slot))
            WallpaperEventBus.emit(WallpaperEvent.SlotVideoChanged(slot))
            _state.update {
                it.copy(snackbarMessage = getApplication<Application>().getString(R.string.removed_message))
            }
            refresh()
        }
    }

    // ----------------------------------------------------------------------------------
    // Per-video settings sheet
    // ----------------------------------------------------------------------------------

    fun openVideoSettings(settings: VideoSettings) {
        _state.update { it.copy(editingVideo = settings) }
    }

    fun openVideoSettings(slot: WallpaperSlot, fileName: String) {
        openVideoSettings(prefs.getVideoSettings(slot, fileName))
    }

    fun closeVideoSettings() {
        _state.update { it.copy(editingVideo = null) }
    }

    /** Live (in-memory) edit while a sheet slider drags; not yet persisted. */
    fun updateEditingVideoLocally(updated: VideoSettings) {
        _state.update { current ->
            if (current.editingVideo?.fileName == updated.fileName) {
                current.copy(editingVideo = updated)
            } else current
        }
    }

    /** Persists the current editing video and notifies the wallpaper engine. */
    fun persistEditingVideo() {
        val editing = _state.value.editingVideo ?: return
        updateAndPersistVideoSettings(editing)
    }

    /**
     * Single write path for sheet edits. Updates in-memory state synchronously
     * from the passed value and cancels any in-flight persist so a reset can
     * never be overwritten by a stale captured write.
     */
    fun updateAndPersistVideoSettings(updated: VideoSettings) {
        _state.update { current ->
            if (current.editingVideo?.let { it.slot == updated.slot && it.fileName == updated.fileName } == true) {
                current.copy(editingVideo = updated)
            } else current
        }
        persistJob?.cancel()
        persistJob = viewModelScope.launch(Dispatchers.IO) {
            // Split emission lives in PreferencesManager.updateAndPersistVideoSettings:
            // grading -> VideoSettingsChanged + anchor ThemeColorsChanged(slot);
            // accent-only -> ThemeColorsChanged(slot) only; backdrop -> VideoSettingsChanged.
            prefs.updateAndPersistVideoSettings(updated)
            refresh()
        }
    }

    fun resetEditingVideoTransforms() {
        val editing = _state.value.editingVideo ?: return
        // Copy-based reset preserves slot/page/metadata (incl. backdrop/accent defaults reset).
        val reset = editing.resetUserCustomizations()
        // Bump the nonce + swap editing state synchronously so sheet sliders
        // re-seed (remember key) from the reset values, then persist once.
        _state.update { it.copy(editingVideo = reset, editingResetNonce = it.editingResetNonce + 1) }
        updateAndPersistVideoSettings(reset)
    }

    // ----------------------------------------------------------------------------------
    // Global settings
    // ----------------------------------------------------------------------------------

    fun setStartTime(value: StartTime) {
        _state.update { it.copy(startTime = value) }
        viewModelScope.launch(Dispatchers.IO) {
            prefs.saveStartTime(value)
            WallpaperEventBus.emit(
                WallpaperEvent.SlotPlaybackModeChanged(_state.value.selectedSlot)
            )
        }
    }

    fun setStatusBarColor(value: StatusBarColor) {
        _state.update { it.copy(statusBarColor = value) }
        viewModelScope.launch(Dispatchers.IO) {
            prefs.saveStatusBarColor(value)
            WallpaperEventBus.emit(WallpaperEvent.StatusBarColorChanged)
        }
    }

    fun setParallaxEnabled(enabled: Boolean) {
        _state.update { it.copy(parallaxEnabled = enabled) }
        viewModelScope.launch(Dispatchers.IO) {
            prefs.setParallaxEnabled(enabled)
            WallpaperEventBus.emit(WallpaperEvent.ParallaxChanged)
        }
    }

    fun setParallaxStrength(strength: Float) {
        val clamped = strength.coerceIn(0.1f, 1.5f)
        _state.update { it.copy(parallaxStrength = clamped) }
        viewModelScope.launch(Dispatchers.IO) {
            prefs.setParallaxStrength(clamped)
        }
    }

    fun setKineticEffect(effect: KineticEffectType) {
        _state.update { it.copy(kineticEffect = effect) }
        viewModelScope.launch(Dispatchers.IO) {
            prefs.setKineticEffectType(effect)
            WallpaperEventBus.emit(WallpaperEvent.KineticSettingsChanged)
        }
    }

    fun setKineticIntensity(intensity: Float) {
        val clamped = intensity.coerceIn(0.5f, 2.0f)
        _state.update { it.copy(kineticIntensity = clamped) }
        viewModelScope.launch(Dispatchers.IO) {
            prefs.setKineticIntensity(clamped)
            WallpaperEventBus.emit(WallpaperEvent.KineticSettingsChanged)
        }
    }

    fun setHapticsEnabled(enabled: Boolean) {
        _state.update { it.copy(hapticsEnabled = enabled) }
        viewModelScope.launch(Dispatchers.IO) {
            prefs.setKineticHapticsEnabled(enabled)
            WallpaperEventBus.emit(WallpaperEvent.KineticSettingsChanged)
        }
    }

    fun setFloatingPreviewEnabled(enabled: Boolean) {
        _state.update { it.copy(floatingPreviewEnabled = enabled) }
        viewModelScope.launch(Dispatchers.IO) {
            prefs.setFloatingPreviewEnabled(enabled)
        }
    }

    fun setLoggingEnabled(enabled: Boolean) {
        _state.update { it.copy(loggingEnabled = enabled) }
        viewModelScope.launch(Dispatchers.IO) {
            prefs.saveLoggingEnabled(enabled)
            FileLogger.setLoggingEnabled(enabled)
            if (enabled) {
                FileLogger.init(getApplication<Application>().applicationContext)
            }
            _state.update {
                it.copy(
                    snackbarMessage = getApplication<Application>().getString(
                        if (enabled) R.string.log_enabled_toast else R.string.log_disabled_toast
                    )
                )
            }
        }
    }

    fun clearLogs() {
        FileLogger.clearLog()
        showMessage(R.string.log_cleared_toast)
    }

    // ----------------------------------------------------------------------------------
    // Set wallpaper plumbing (Activity launches the system picker)
    // ----------------------------------------------------------------------------------

    /**
     * Persists [slot] as the preview slot and notifies engines.
     * @return true when some slot has a video to show.
     */
    fun prepareSetWallpaper(slot: WallpaperSlot): Boolean {
        prefs.savePreviewSlot(slot)
        WallpaperEventBus.emit(WallpaperEvent.SlotVideoChanged(slot))
        val resolution = prefs.resolveSlot(slot.target, slot.mode)
        return resolution.resolvedSlot != null
    }

    fun consumeSnackbarMessage() {
        _state.update { it.copy(snackbarMessage = null) }
    }

    private fun showMessage(@androidx.annotation.StringRes resId: Int) {
        _state.update {
            it.copy(snackbarMessage = getApplication<Application>().getString(resId))
        }
    }

    companion object {
        private const val TAG = "SettingsViewModel"
    }
}
