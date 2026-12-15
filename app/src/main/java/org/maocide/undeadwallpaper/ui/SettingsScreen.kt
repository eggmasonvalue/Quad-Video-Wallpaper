package org.maocide.undeadwallpaper.ui

import android.graphics.Bitmap
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.filled.Wallpaper
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalToggleButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.material3.rememberSliderState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.maocide.undeadwallpaper.R
import org.maocide.undeadwallpaper.data.PreferencesManager
import org.maocide.undeadwallpaper.data.VideoFileManager
import org.maocide.undeadwallpaper.model.KineticEffectType
import org.maocide.undeadwallpaper.model.PlaybackMode
import org.maocide.undeadwallpaper.model.RecentFile
import org.maocide.undeadwallpaper.model.SlotTarget
import org.maocide.undeadwallpaper.model.StartTime
import org.maocide.undeadwallpaper.model.StatusBarColor
import org.maocide.undeadwallpaper.model.UiModeKind
import org.maocide.undeadwallpaper.model.VideoSettings
import org.maocide.undeadwallpaper.model.WallpaperSlot
import org.maocide.undeadwallpaper.ui.preview.PreviewFsm
import org.maocide.undeadwallpaper.ui.preview.VideoPreviewController
import java.io.File
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onPickVideo: () -> Unit,
    onSetWallpaper: (WallpaperSlot) -> Unit,
    onOpenAbout: () -> Unit,
    onOpenBatterySettings: () -> Unit,
    onOpenFaq: () -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    val scrollBehavior = TopAppBarDefaults.enterAlwaysScrollBehavior(androidx.compose.material3.rememberTopAppBarState())

    LaunchedEffect(state.snackbarMessage) {
        state.snackbarMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.consumeSnackbarMessage()
        }
    }

    var overflowExpanded by remember { mutableStateOf(false) }
    var showLibraryPicker by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<VideoSettings?>(null) }

    Scaffold(
        modifier = modifier,
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.app_name)) },
                actions = {
                    Box {
                        IconButton(onClick = { overflowExpanded = true }) {
                            Icon(
                                imageVector = Icons.Filled.MoreVert,
                                contentDescription = stringResource(R.string.more_options)
                            )
                        }
                        DropdownMenu(
                            expanded = overflowExpanded,
                            onDismissRequest = { overflowExpanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_battery_optimization)) },
                                onClick = {
                                    overflowExpanded = false
                                    onOpenBatterySettings()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_faq)) },
                                onClick = {
                                    overflowExpanded = false
                                    onOpenFaq()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.action_settings)) },
                                onClick = {
                                    overflowExpanded = false
                                    onOpenAbout()
                                }
                            )
                        }
                    }
                },
                scrollBehavior = scrollBehavior
            )
        },
        bottomBar = {
            SetWallpaperBar(
                selectedSlot = state.selectedSlot,
                onSetWallpaper = onSetWallpaper
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection)
                .padding(padding),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            item {
                SlotSelectorCard(
                    state = state,
                    onSelectTarget = viewModel::selectTarget,
                    onSelectMode = viewModel::selectMode,
                    onSelectSlot = viewModel::selectSlot
                )
            }
            item {
                PreviewCard(
                    state = state,
                    viewModel = viewModel,
                    onPickVideo = onPickVideo,
                    onUseFromLibrary = { showLibraryPicker = true }
                )
            }
            item {
                PlaylistCard(
                    state = state,
                    viewModel = viewModel,
                    onPickVideo = onPickVideo,
                    onUseFromLibrary = { showLibraryPicker = true },
                    onRequestRemove = { pendingRemove = it }
                )
            }
            item {
                PlaybackSettingsCard(state = state, viewModel = viewModel)
            }
            item {
                MotionTouchCard(state = state, viewModel = viewModel)
            }
            item {
                DisplayCard(state = state, viewModel = viewModel)
            }
            if (!state.isBatteryOptimizationIgnored) {
                item {
                    BatteryOptimizationCard(onOpenBatterySettings = onOpenBatterySettings)
                }
            }
        }
    }

    if (showLibraryPicker) {
        LibraryPickerSheet(
            state = state,
            onDismiss = { showLibraryPicker = false },
            onPick = { fileName ->
                viewModel.assignLibraryVideoToSlot(state.selectedSlot, fileName)
                showLibraryPicker = false
            }
        )
    }

    pendingRemove?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingRemove = null },
            title = { Text(stringResource(R.string.remove_file_title)) },
            text = {
                Text(
                    stringResource(
                        R.string.remove_file_message,
                        target.getEffectiveDisplayName()
                    )
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    viewModel.removeFromSlot(state.selectedSlot, target.fileName)
                    pendingRemove = null
                }) { Text(stringResource(R.string.remove_action)) }
            },
            dismissButton = {
                TextButton(onClick = { pendingRemove = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        )
    }

    state.editingVideo?.let { editing ->
        VideoSettingsSheet(
            settings = editing,
            onSettingsChangedLocally = viewModel::updateEditingVideoLocally,
            onFinished = viewModel::persistEditingVideo,
            onResetTransforms = viewModel::resetEditingVideoTransforms,
            onDismiss = viewModel::closeVideoSettings
        )
    }
}

// --------------------------------------------------------------------------------------
// Slot selector
// --------------------------------------------------------------------------------------

@Composable
private fun SlotSelectorCard(
    state: UiState,
    onSelectTarget: (SlotTarget) -> Unit,
    onSelectMode: (UiModeKind) -> Unit,
    onSelectSlot: (WallpaperSlot) -> Unit
) {
    ExpressiveCard {
        Text(
            text = stringResource(R.string.slot_section_title),
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = state.selectedInfo.resolution.describe(),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))

        Text(stringResource(R.string.slot_target_label), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalToggleButton(
                checked = state.selectedSlot.target == SlotTarget.HOME,
                onCheckedChange = { if (it) onSelectTarget(SlotTarget.HOME) },
                icon = {
                    Icon(imageVector = Icons.Filled.Home, contentDescription = null)
                },
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(R.string.slot_home)) }

            FilledTonalToggleButton(
                checked = state.selectedSlot.target == SlotTarget.LOCK,
                onCheckedChange = { if (it) onSelectTarget(SlotTarget.LOCK) },
                icon = {
                    Icon(imageVector = Icons.Filled.Lock, contentDescription = null)
                },
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(R.string.slot_lock)) }
        }

        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.slot_appearance_label), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalToggleButton(
                checked = state.selectedSlot.mode == UiModeKind.LIGHT,
                onCheckedChange = { if (it) onSelectMode(UiModeKind.LIGHT) },
                icon = {
                    Icon(imageVector = Icons.Filled.LightMode, contentDescription = null)
                },
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(R.string.slot_light)) }

            FilledTonalToggleButton(
                checked = state.selectedSlot.mode == UiModeKind.DARK,
                onCheckedChange = { if (it) onSelectMode(UiModeKind.DARK) },
                icon = {
                    Icon(imageVector = Icons.Filled.DarkMode, contentDescription = null)
                },
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(R.string.slot_dark)) }
        }

        Spacer(Modifier.height(16.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            WallpaperSlot.entries.forEach { slot ->
                val info = state.infoFor(slot)
                val selected = slot == state.selectedSlot
                Surface(
                    shape = CircleShape,
                    color = if (selected) {
                        MaterialTheme.colorScheme.primaryContainer
                    } else {
                        MaterialTheme.colorScheme.surfaceVariant
                    },
                    modifier = Modifier
                        .weight(1f)
                        .clickable { onSelectSlot(slot) }
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Box(
                            Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (info.populated) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                        )
                        Spacer(Modifier.size(6.dp))
                        Text(
                            text = slotShortLabel(slot),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

// --------------------------------------------------------------------------------------
// Preview card
// --------------------------------------------------------------------------------------

@Composable
private fun PreviewCard(
    state: UiState,
    viewModel: SettingsViewModel,
    onPickVideo: () -> Unit,
    onUseFromLibrary: () -> Unit
) {
    val context = LocalContext.current
    val selectedSlot = state.selectedSlot
    val previewUri = remember(state.selectedSlot, state.slotStates, state.allLibraryVideos) {
        viewModel.previewUriFor(state.selectedSlot)
    }
    val resolvedSlot = state.selectedInfo.resolution.resolvedSlot
    val resolvedSettings = resolvedSlot?.let { slot ->
        val fileName = state.infoFor(slot).previewFileName
        state.infoFor(slot).playlist.firstOrNull { it.fileName == fileName }
            ?: fileName?.let { VideoSettings(fileName = it, slot = slot) }
    }
    val previewFileName = resolvedSlot?.let { state.infoFor(it).previewFileName }

    val scope = rememberCoroutineScope()
    val fsm = remember { PreviewFsm() }
    val stateRef by rememberUpdatedState(state)
    val previewUriRef by rememberUpdatedState(previewUri)
    val controller = remember {
        VideoPreviewController(
            context = context.applicationContext,
            preferencesManager = PreferencesManager(context.applicationContext),
            coroutineScope = scope,
            previewFsm = fsm,
            getSelectedVideoUri = { viewModel.previewUriFor(stateRef.selectedSlot) },
            getSelectedSlot = { stateRef.selectedSlot },
            onVideoMigrated = { viewModel.refresh() }
        )
    }
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, controller) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> controller.onResume(previewUriRef)
                Lifecycle.Event.ON_PAUSE -> controller.onPause()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            controller.onPause()
            controller.unbind()
        }
    }
    LaunchedEffect(previewUri, resolvedSettings) {
        if (previewUri != null) {
            controller.loadVideo(previewUri)
            resolvedSettings?.let { controller.refreshTransforms(it, forceRedraw = true) }
        } else {
            controller.onPause()
        }
    }
    LaunchedEffect(state.editingVideo != null) {
        fsm.processEvent(
            PreviewFsm.PreviewEvent.SheetVisibilityChanged(state.editingVideo != null)
        )
    }

    ExpressiveCard {
        if (state.isImporting) {
            LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
            Spacer(Modifier.height(8.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = slotLabel(selectedSlot),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f)
            )
            if (previewFileName != null) {
                Text(
                    text = state.libraryFile(previewFileName)?.file?.name ?: previewFileName,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
        Spacer(Modifier.height(12.dp))

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
                .clip(MaterialTheme.shapes.large)
                .background(Color.Black)
        ) {
            if (previewUri != null) {
                AndroidView(
                    factory = { ctx -> TextureView(ctx).also { controller.bind(it) } },
                    update = { controller.bind(it) },
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable { onPickVideo() }
                )
                if (!state.selectedInfo.resolution.isDirect) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .padding(12.dp)
                    ) {
                        Text(
                            text = state.selectedInfo.resolution.describe(),
                            style = MaterialTheme.typography.labelMedium,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        )
                    }
                }
                if (state.isImporting) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.45f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularWavyProgressIndicator()
                            Spacer(Modifier.height(12.dp))
                            Text(
                                text = stringResource(R.string.importing_video),
                                color = MaterialTheme.colorScheme.surface
                            )
                        }
                    }
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Icon(
                        imageVector = Icons.Filled.VideoLibrary,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(56.dp)
                    )
                    Spacer(Modifier.height(16.dp))
                    Text(
                        text = stringResource(R.string.preview_empty_title),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.preview_empty_body, slotLabel(selectedSlot)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(20.dp))
                    Button(onClick = onPickVideo) {
                        Icon(imageVector = Icons.Filled.Add, contentDescription = null)
                        Text(
                            text = stringResource(R.string.pick_video),
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    if (state.allLibraryVideos.isNotEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        TextButton(onClick = onUseFromLibrary) {
                            Text(stringResource(R.string.use_from_library))
                        }
                    }
                    if (state.isImporting) {
                        Spacer(Modifier.height(16.dp))
                        CircularWavyProgressIndicator()
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilledTonalButton(
                onClick = onPickVideo,
                modifier = Modifier.weight(1f)
            ) {
                Icon(imageVector = Icons.Filled.Add, contentDescription = null)
                Text(
                    text = stringResource(R.string.pick_video),
                    modifier = Modifier.padding(start = 6.dp),
                    maxLines = 1
                )
            }
            if (resolvedSettings != null) {
                FilledTonalButton(
                    onClick = { resolvedSlot?.let { viewModel.openVideoSettings(it, resolvedSettings.fileName) } },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(imageVector = Icons.Filled.Tune, contentDescription = null)
                    Text(
                        text = stringResource(R.string.tune_video),
                        modifier = Modifier.padding(start = 6.dp),
                        maxLines = 1
                    )
                }
            }
            if (state.selectedInfo.activeFileName != null) {
                FilledTonalButton(
                    onClick = { viewModel.clearSlot(selectedSlot) },
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(imageVector = Icons.Filled.Close, contentDescription = null)
                    Text(
                        text = stringResource(R.string.clear_slot),
                        modifier = Modifier.padding(start = 6.dp),
                        maxLines = 1
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Text(
            text = state.selectedInfo.resolution.describe(),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

// --------------------------------------------------------------------------------------
// Playlist card
// --------------------------------------------------------------------------------------

@Composable
private fun PlaylistCard(
    state: UiState,
    viewModel: SettingsViewModel,
    onPickVideo: () -> Unit,
    onUseFromLibrary: () -> Unit,
    onRequestRemove: (VideoSettings) -> Unit
) {
    val info = state.selectedInfo
    ExpressiveCard {
        Text(
            text = stringResource(R.string.recent_files),
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(Modifier.height(4.dp))
        Text(
            text = slotLabel(state.selectedSlot),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.height(16.dp))

        Text(
            text = stringResource(R.string.playback_mode_setting),
            style = MaterialTheme.typography.labelLarge
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            PlaybackMode.entries.forEach { mode ->
                FilledTonalToggleButton(
                    checked = info.playbackMode == mode,
                    onCheckedChange = { if (it) viewModel.setSlotPlaybackMode(state.selectedSlot, mode) },
                    modifier = Modifier.weight(1f)
                ) {
                    Text(
                        text = playbackModeLabel(mode),
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        if (info.playlist.isEmpty()) {
            Text(
                text = stringResource(R.string.playlist_instructions_empty),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        } else {
            Text(
                text = stringResource(R.string.playlist_instructions),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            info.playlist.forEachIndexed { index, entry ->
                PlaylistRow(
                    entry = entry,
                    recentFile = state.libraryFile(entry.fileName),
                    isActive = entry.fileName == info.activeFileName,
                    canMoveUp = index > 0,
                    canMoveDown = index < info.playlist.lastIndex,
                    onActivate = { viewModel.setActiveVideo(state.selectedSlot, entry.fileName) },
                    onMoveUp = { viewModel.moveInPlaylist(state.selectedSlot, index, index - 1) },
                    onMoveDown = { viewModel.moveInPlaylist(state.selectedSlot, index, index + 1) },
                    onTune = { viewModel.openVideoSettings(entry) },
                    onRemove = { onRequestRemove(entry) }
                )
                if (index < info.playlist.lastIndex) {
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                }
            }
        }

        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onPickVideo, modifier = Modifier.weight(1f)) {
                Icon(imageVector = Icons.Filled.Add, contentDescription = null)
                Text(
                    text = stringResource(R.string.add_video),
                    modifier = Modifier.padding(start = 6.dp),
                    maxLines = 1
                )
            }
            OutlinedButton(
                onClick = onUseFromLibrary,
                enabled = state.allLibraryVideos.isNotEmpty(),
                modifier = Modifier.weight(1f)
            ) {
                Icon(imageVector = Icons.Filled.VideoLibrary, contentDescription = null)
                Text(
                    text = stringResource(R.string.use_from_library),
                    modifier = Modifier.padding(start = 6.dp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun PlaylistRow(
    entry: VideoSettings,
    recentFile: RecentFile?,
    isActive: Boolean,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    onActivate: () -> Unit,
    onMoveUp: () -> Unit,
    onMoveDown: () -> Unit,
    onTune: () -> Unit,
    onRemove: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onActivate() }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(56.dp)
                .clip(MaterialTheme.shapes.small)
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            val file = recentFile?.file
            if (file != null) {
                VideoThumbnail(file = file, modifier = Modifier.fillMaxSize())
            } else {
                Icon(
                    imageVector = Icons.Filled.VideoLibrary,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Spacer(Modifier.size(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = entry.getEffectiveDisplayName(),
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            val metadata = recentFile?.getFormattedMetadata()
                ?: entry.getBreadcrumbText(LocalContext.current)
            if (!metadata.isNullOrBlank()) {
                Text(
                    text = metadata,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (isActive) {
                Spacer(Modifier.height(4.dp))
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Check,
                            contentDescription = null,
                            modifier = Modifier.size(14.dp)
                        )
                        Text(
                            text = stringResource(R.string.active_badge),
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(start = 4.dp)
                        )
                    }
                }
            }
        }
        IconButton(onClick = onMoveUp, enabled = canMoveUp) {
            Icon(
                imageVector = Icons.Filled.KeyboardArrowUp,
                contentDescription = stringResource(R.string.move_up)
            )
        }
        IconButton(onClick = onMoveDown, enabled = canMoveDown) {
            Icon(
                imageVector = Icons.Filled.KeyboardArrowDown,
                contentDescription = stringResource(R.string.move_down)
            )
        }
        IconButton(onClick = onTune) {
            Icon(
                imageVector = Icons.Filled.Tune,
                contentDescription = stringResource(R.string.tune_video)
            )
        }
        IconButton(onClick = onRemove) {
            Icon(
                imageVector = Icons.Filled.Delete,
                contentDescription = stringResource(R.string.remove_action)
            )
        }
    }
}

@Composable
private fun VideoThumbnail(file: File, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val manager = remember(context) { VideoFileManager(context.applicationContext) }
    var bitmap by remember(file) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file) {
        bitmap = withContext(Dispatchers.IO) {
            manager.getOrLoadThumbnailCached(file) ?: manager.getOrGenerateThumbnail(file)
        }
    }
    val current = bitmap
    if (current != null) {
        Image(
            bitmap = current.asImageBitmap(),
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = modifier
        )
    } else {
        Box(modifier.background(MaterialTheme.colorScheme.surfaceVariant))
    }
}

// --------------------------------------------------------------------------------------
// Settings groups
// --------------------------------------------------------------------------------------

@Composable
private fun PlaybackSettingsCard(state: UiState, viewModel: SettingsViewModel) {
    ExpressiveCard {
        Text(
            text = stringResource(R.string.settings_playback_header),
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(Modifier.height(16.dp))
        Text(stringResource(R.string.start_time_label), style = MaterialTheme.typography.labelLarge)
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SegToggle(
                label = stringResource(R.string.start_time_resume),
                checked = state.startTime == StartTime.RESUME,
                modifier = Modifier.weight(1f),
                onSelect = { viewModel.setStartTime(StartTime.RESUME) }
            )
            SegToggle(
                label = stringResource(R.string.start_time_restart),
                checked = state.startTime == StartTime.RESTART,
                modifier = Modifier.weight(1f),
                onSelect = { viewModel.setStartTime(StartTime.RESTART) }
            )
            SegToggle(
                label = stringResource(R.string.start_time_random),
                checked = state.startTime == StartTime.RANDOM,
                modifier = Modifier.weight(1f),
                onSelect = { viewModel.setStartTime(StartTime.RANDOM) }
            )
        }
        Spacer(Modifier.height(16.dp))
        Text(
            text = stringResource(R.string.status_bar_icons_label),
            style = MaterialTheme.typography.labelLarge
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SegToggle(
                label = stringResource(R.string.status_bar_auto),
                checked = state.statusBarColor == StatusBarColor.AUTO,
                modifier = Modifier.weight(1f),
                onSelect = { viewModel.setStatusBarColor(StatusBarColor.AUTO) }
            )
            SegToggle(
                label = stringResource(R.string.status_bar_light),
                checked = state.statusBarColor == StatusBarColor.LIGHT,
                modifier = Modifier.weight(1f),
                onSelect = { viewModel.setStatusBarColor(StatusBarColor.LIGHT) }
            )
            SegToggle(
                label = stringResource(R.string.status_bar_dark),
                checked = state.statusBarColor == StatusBarColor.DARK,
                modifier = Modifier.weight(1f),
                onSelect = { viewModel.setStatusBarColor(StatusBarColor.DARK) }
            )
        }
    }
}

@Composable
private fun MotionTouchCard(state: UiState, viewModel: SettingsViewModel) {
    ExpressiveCard {
        Text(
            text = stringResource(R.string.settings_motion_header),
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(Modifier.height(16.dp))

        SwitchRow(
            title = stringResource(R.string.parallax_card_title),
            subtitle = stringResource(R.string.parallax_description),
            checked = state.parallaxEnabled,
            onCheckedChange = viewModel::setParallaxEnabled
        )
        if (state.parallaxEnabled) {
            Spacer(Modifier.height(8.dp))
            StrengthSlider(
                label = stringResource(R.string.parallax_strength_label),
                value = state.parallaxStrength,
                valueRange = 0.1f..1.5f,
                onFinished = viewModel::setParallaxStrength,
                onValueChange = {}
            )
        }

        HorizontalDivider(Modifier.padding(vertical = 16.dp))
        Text(
            text = stringResource(R.string.touch_effects_label),
            style = MaterialTheme.typography.labelLarge
        )
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            SegToggle(
                label = stringResource(R.string.touch_effect_none),
                checked = state.kineticEffect == KineticEffectType.NONE,
                modifier = Modifier.weight(1f),
                onSelect = { viewModel.setKineticEffect(KineticEffectType.NONE) }
            )
            SegToggle(
                label = stringResource(R.string.touch_effect_bounce),
                checked = state.kineticEffect == KineticEffectType.ELASTIC_BOUNCE,
                modifier = Modifier.weight(1f),
                onSelect = { viewModel.setKineticEffect(KineticEffectType.ELASTIC_BOUNCE) }
            )
            SegToggle(
                label = stringResource(R.string.touch_effect_shake),
                checked = state.kineticEffect == KineticEffectType.SEISMIC_JOLT,
                modifier = Modifier.weight(1f),
                onSelect = { viewModel.setKineticEffect(KineticEffectType.SEISMIC_JOLT) }
            )
            SegToggle(
                label = stringResource(R.string.touch_effect_hop),
                checked = state.kineticEffect == KineticEffectType.VERTICAL_HOP,
                modifier = Modifier.weight(1f),
                onSelect = { viewModel.setKineticEffect(KineticEffectType.VERTICAL_HOP) }
            )
        }
        if (state.kineticEffect != KineticEffectType.NONE) {
            Spacer(Modifier.height(8.dp))
            StrengthSlider(
                label = stringResource(R.string.touch_intensity_label),
                value = state.kineticIntensity,
                valueRange = 0.5f..2.0f,
                onFinished = viewModel::setKineticIntensity,
                onValueChange = {}
            )
            Spacer(Modifier.height(8.dp))
            SwitchRow(
                title = stringResource(R.string.haptics_label),
                subtitle = stringResource(R.string.haptics_description),
                checked = state.hapticsEnabled,
                onCheckedChange = viewModel::setHapticsEnabled
            )
        }
    }
}

@Composable
private fun DisplayCard(state: UiState, viewModel: SettingsViewModel) {
    ExpressiveCard {
        Text(
            text = stringResource(R.string.settings_display_header),
            style = MaterialTheme.typography.titleLarge
        )
        Spacer(Modifier.height(8.dp))
        SwitchRow(
            title = stringResource(R.string.floating_preview_label),
            subtitle = stringResource(R.string.floating_preview_description),
            checked = state.floatingPreviewEnabled,
            onCheckedChange = viewModel::setFloatingPreviewEnabled
        )
    }
}

@Composable
private fun BatteryOptimizationCard(onOpenBatterySettings: () -> Unit) {
    Card(
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(imageVector = Icons.Filled.BatteryChargingFull, contentDescription = null)
                Text(
                    text = stringResource(R.string.battery_warning_title),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(start = 12.dp)
                )
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = stringResource(R.string.battery_warning_desc),
                style = MaterialTheme.typography.bodyMedium
            )
            Spacer(Modifier.height(16.dp))
            Button(onClick = onOpenBatterySettings) {
                Text(stringResource(R.string.battery_warning_btn))
            }
        }
    }
}

// --------------------------------------------------------------------------------------
// Set wallpaper CTA
// --------------------------------------------------------------------------------------

@Composable
private fun SetWallpaperBar(
    selectedSlot: WallpaperSlot,
    onSetWallpaper: (WallpaperSlot) -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        SplitButtonLayout(
            leadingButton = {
                SplitButtonDefaults.LeadingButton(onClick = { onSetWallpaper(selectedSlot) }) {
                    Icon(imageVector = Icons.Filled.Wallpaper, contentDescription = null)
                    Text(
                        text = stringResource(R.string.set_wallpaper),
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            },
            trailingButton = {
                SplitButtonDefaults.TrailingButton(onClick = { menuExpanded = true }) {
                    Icon(
                        imageVector = Icons.Filled.ArrowDropDown,
                        contentDescription = stringResource(R.string.set_wallpaper_options)
                    )
                }
            }
        )
        DropdownMenu(
            expanded = menuExpanded,
            onDismissRequest = { menuExpanded = false }
        ) {
            WallpaperSlot.entries.forEach { slot ->
                DropdownMenuItem(
                    text = {
                        Text(stringResource(R.string.set_wallpaper_for_slot, slotLabel(slot)))
                    },
                    leadingIcon = {
                        if (slot == selectedSlot) {
                            Icon(imageVector = Icons.Filled.Check, contentDescription = null)
                        }
                    },
                    onClick = {
                        menuExpanded = false
                        onSetWallpaper(slot)
                    }
                )
            }
        }
    }
}

// --------------------------------------------------------------------------------------
// Library picker
// --------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryPickerSheet(
    state: UiState,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    val sheetState = rememberBottomSheetState(initialValue = androidx.compose.material3.SheetValue.PartiallyExpanded)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp)
                .padding(bottom = 24.dp)
        ) {
            Text(
                text = stringResource(R.string.library_title),
                style = MaterialTheme.typography.titleLarge
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = stringResource(R.string.use_from_library_hint, slotLabel(state.selectedSlot)),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            if (state.allLibraryVideos.isEmpty()) {
                Text(
                    text = stringResource(R.string.library_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                val inSlot = state.selectedInfo.playlist.map { it.fileName }.toSet()
                LazyColumn {
                    items(state.allLibraryVideos, key = { it.file.name }) { recent ->
                        val alreadyInSlot = recent.file.name in inSlot
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !alreadyInSlot) { onPick(recent.file.name) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .size(48.dp)
                                    .clip(MaterialTheme.shapes.small)
                                    .background(MaterialTheme.colorScheme.surfaceVariant),
                                contentAlignment = Alignment.Center
                            ) {
                                VideoThumbnail(file = recent.file, modifier = Modifier.fillMaxSize())
                            }
                            Spacer(Modifier.size(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    text = recent.file.name,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = recent.getFormattedMetadata(),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (alreadyInSlot) {
                                AssistChip(
                                    onClick = {},
                                    label = { Text(stringResource(R.string.active_badge)) },
                                    colors = AssistChipDefaults.assistChipColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceVariant
                                    )
                                )
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End)) {
                Text(stringResource(R.string.cancel))
            }
        }
    }
}

// --------------------------------------------------------------------------------------
// Shared bits
// --------------------------------------------------------------------------------------

@Composable
private fun ExpressiveCard(content: @Composable () -> Unit) {
    Card(
        shape = MaterialTheme.shapes.large,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(20.dp)) { content() }
    }
}

@Composable
private fun SegToggle(
    label: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    onSelect: () -> Unit
) {
    FilledTonalToggleButton(
        checked = checked,
        onCheckedChange = { if (it) onSelect() },
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyLarge)
            if (!subtitle.isNullOrBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun StrengthSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    onFinished: (Float) -> Unit
) {
    val sliderState = rememberSliderState(
        value = value,
        steps = 0,
        trackRange = valueRange
    )
    LaunchedEffect(value) {
        if (!sliderState.isDragging && kotlin.math.abs(sliderState.value - value) > 0.0001f) {
            sliderState.value = value.coerceIn(valueRange)
        }
    }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = String.format(Locale.US, "%.1f", value),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Slider(
            state = sliderState,
            onValueChange = onValueChange,
            onValueChangeFinished = { onFinished(sliderState.value) },
            modifier = Modifier.fillMaxWidth()
        )
    }
}

@Composable
private fun slotLabel(slot: WallpaperSlot): String = stringResource(
    when (slot) {
        WallpaperSlot.HOME_LIGHT -> R.string.slot_home_light
        WallpaperSlot.HOME_DARK -> R.string.slot_home_dark
        WallpaperSlot.LOCK_LIGHT -> R.string.slot_lock_light
        WallpaperSlot.LOCK_DARK -> R.string.slot_lock_dark
    }
)

@Composable
private fun slotShortLabel(slot: WallpaperSlot): String = stringResource(
    when (slot) {
        WallpaperSlot.HOME_LIGHT -> R.string.slot_pill_home_light
        WallpaperSlot.HOME_DARK -> R.string.slot_pill_home_dark
        WallpaperSlot.LOCK_LIGHT -> R.string.slot_pill_lock_light
        WallpaperSlot.LOCK_DARK -> R.string.slot_pill_lock_dark
    }
)

@Composable
private fun playbackModeLabel(mode: PlaybackMode): String = stringResource(
    when (mode) {
        PlaybackMode.LOOP -> R.string.playback_mode_loop
        PlaybackMode.ONE_SHOT -> R.string.playback_mode_oneshot
        PlaybackMode.LOOP_ALL -> R.string.playback_mode_loop_all
        PlaybackMode.SHUFFLE -> R.string.playback_mode_shuffle
    }
)

