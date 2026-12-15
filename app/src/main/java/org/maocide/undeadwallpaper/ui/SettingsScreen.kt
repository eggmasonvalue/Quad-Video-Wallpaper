package org.maocide.undeadwallpaper.ui

import android.graphics.Bitmap
import android.view.TextureView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonGroup
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderState
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SplitButtonDefaults
import androidx.compose.material3.SplitButtonLayout
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonSize
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberBottomSheetState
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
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
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    LaunchedEffect(state.snackbarMessage) {
        state.snackbarMessage?.let { message ->
            snackbarHostState.showSnackbar(message)
            viewModel.consumeSnackbarMessage()
        }
    }

    var overflowExpanded by remember { mutableStateOf(false) }
    var showLibraryPicker by remember { mutableStateOf(false) }
    var pendingRemove by remember { mutableStateOf<VideoSettings?>(null) }

    // --- Preview controller hoisted to the screen root ---------------------
    // Survives LazyColumn item disposal; bound once from the AndroidView
    // factory. Video reload is keyed on the URI only — tuning edits refresh
    // transforms without restarting playback.
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fsm = remember { PreviewFsm() }
    val stateRef by rememberUpdatedState(state)
    val previewUri = remember(state.selectedSlot, state.slotStates, state.allLibraryVideos) {
        viewModel.previewUriFor(state.selectedSlot)
    }
    val previewUriRef by rememberUpdatedState(previewUri)
    val resolvedSlot = state.selectedInfo.resolution.resolvedSlot
    val resolvedEntry = resolvedSlot?.let { slot ->
        val fileName = state.infoFor(slot).previewFileName
        state.infoFor(slot).playlist.firstOrNull { it.fileName == fileName }
    }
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
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DisposableEffect(controller) {
        onDispose { controller.unbind() }
    }
    LaunchedEffect(previewUri) {
        if (previewUri != null) {
            controller.loadVideo(previewUri)
        } else {
            controller.onPause()
        }
    }
    LaunchedEffect(resolvedEntry) {
        resolvedEntry?.let { controller.refreshTransforms(it, forceRedraw = true) }
    }
    LaunchedEffect(state.editingVideo != null) {
        fsm.processEvent(
            PreviewFsm.PreviewEvent.SheetVisibilityChanged(state.editingVideo != null)
        )
    }

    Scaffold(
        modifier = modifier,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        topBar = {
            LargeTopAppBar(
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
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLow
                ),
                scrollBehavior = scrollBehavior
            )
        },
        bottomBar = {
            Surface(
                color = MaterialTheme.colorScheme.surface.copy(alpha = 0.94f),
                tonalElevation = 2.dp
            ) {
                SetWallpaperFab(
                    state = state,
                    enabled = previewUri != null,
                    onSetWallpaper = onSetWallpaper
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 16.dp,
                bottom = padding.calculateBottomPadding() + 16.dp
            ),
            verticalArrangement = Arrangement.spacedBy(20.dp)
        ) {
            item {
                HeroSection(
                    state = state,
                    previewUri = previewUri,
                    controller = controller,
                    resolvedEntryFileName = resolvedEntry?.fileName,
                    onSelectTarget = viewModel::selectTarget,
                    onSelectMode = viewModel::selectMode,
                    onPickVideo = onPickVideo,
                    onUseFromLibrary = { showLibraryPicker = true },
                    onTune = {
                        val slot = state.selectedInfo.resolution.resolvedSlot
                        val fileName = resolvedEntry?.fileName
                        if (slot != null && fileName != null) {
                            viewModel.openVideoSettings(slot, fileName)
                        }
                    },
                    onClear = { viewModel.clearSlot(state.selectedSlot) }
                )
            }
            item {
                PlaylistGroup(
                    state = state,
                    viewModel = viewModel,
                    onPickVideo = onPickVideo,
                    onUseFromLibrary = { showLibraryPicker = true },
                    onRequestRemove = { pendingRemove = it }
                )
            }
            item { PlaybackGroup(state = state, viewModel = viewModel) }
            item { MotionTouchGroup(state = state, viewModel = viewModel) }
            item { DisplayGroup(state = state, viewModel = viewModel) }
            if (!state.isBatteryOptimizationIgnored) {
                item { BatteryGroup(onOpenBatterySettings = onOpenBatterySettings) }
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
            resetNonce = state.editingResetNonce,
            onSettingsChangedLocally = viewModel::updateEditingVideoLocally,
            onPersist = viewModel::updateAndPersistVideoSettings,
            onResetTransforms = viewModel::resetEditingVideoTransforms,
            onDismiss = viewModel::closeVideoSettings
        )
    }
}

// --------------------------------------------------------------------------------------
// Hero: target toggle + phone preview + action strip (no card)
// --------------------------------------------------------------------------------------

@Composable
private fun HeroSection(
    state: UiState,
    previewUri: android.net.Uri?,
    controller: VideoPreviewController,
    resolvedEntryFileName: String?,
    onSelectTarget: (SlotTarget) -> Unit,
    onSelectMode: (UiModeKind) -> Unit,
    onPickVideo: () -> Unit,
    onUseFromLibrary: () -> Unit,
    onTune: () -> Unit,
    onClear: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (state.isImporting) {
            LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth())
        }

        // Connected expressive target toggle (Home / Lock).
        val homeLabel = stringResource(R.string.slot_home)
        val lockLabel = stringResource(R.string.slot_lock)
        ButtonGroup(
            overflowIndicator = { menuState ->
                ButtonGroupDefaults.OverflowIndicator(menuState)
            },
            modifier = Modifier.fillMaxWidth()
        ) {
            toggleableItem(
                checked = state.selectedSlot.target == SlotTarget.HOME,
                label = homeLabel,
                onCheckedChange = { if (it) onSelectTarget(SlotTarget.HOME) },
                icon = { Icon(imageVector = Icons.Filled.Home, contentDescription = null) },
                weight = 1f
            )
            toggleableItem(
                checked = state.selectedSlot.target == SlotTarget.LOCK,
                label = lockLabel,
                onCheckedChange = { if (it) onSelectTarget(SlotTarget.LOCK) },
                icon = { Icon(imageVector = Icons.Filled.Lock, contentDescription = null) },
                weight = 1f
            )
        }

        PhonePreviewFrame(
            state = state,
            previewUri = previewUri,
            controller = controller,
            onPickVideo = onPickVideo,
            onUseFromLibrary = onUseFromLibrary
        )

        // Light / Dark appearance toggle below the frame (never clipped,
        // never covering the playing video).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .widthIn(min = 220.dp, max = 340.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically
        ) {
            ToggleButton(
                checked = state.selectedSlot.mode == UiModeKind.LIGHT,
                onCheckedChange = { if (it) onSelectMode(UiModeKind.LIGHT) },
                buttonSize = ToggleButtonSize.Small,
                icon = {
                    Icon(
                        imageVector = Icons.Filled.LightMode,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(R.string.slot_light), maxLines = 1) }
            ToggleButton(
                checked = state.selectedSlot.mode == UiModeKind.DARK,
                onCheckedChange = { if (it) onSelectMode(UiModeKind.DARK) },
                buttonSize = ToggleButtonSize.Small,
                icon = {
                    Icon(
                        imageVector = Icons.Filled.DarkMode,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp)
                    )
                },
                modifier = Modifier.weight(1f)
            ) { Text(stringResource(R.string.slot_dark), maxLines = 1) }
        }

        if (previewUri != null) {
            val actionPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (resolvedEntryFileName != null) {
                    FilledTonalButton(
                        onClick = onTune,
                        contentPadding = actionPadding,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.tune_video),
                            modifier = Modifier.padding(start = 6.dp),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
                FilledTonalButton(
                    onClick = onPickVideo,
                    contentPadding = actionPadding,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Add,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = "Replace",
                        modifier = Modifier.padding(start = 6.dp),
                        maxLines = 1,
                        softWrap = false
                    )
                }
                if (state.selectedInfo.activeFileName != null) {
                    FilledTonalButton(
                        onClick = onClear,
                        contentPadding = actionPadding,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Clear",
                            modifier = Modifier.padding(start = 6.dp),
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PhonePreviewFrame(
    state: UiState,
    previewUri: android.net.Uri?,
    controller: VideoPreviewController,
    onPickVideo: () -> Unit,
    onUseFromLibrary: () -> Unit
) {
    val frameShape = RoundedCornerShape(28.dp)
    val isPlaying = previewUri != null
    Box(
        modifier = Modifier
            .width(180.dp)
            .aspectRatio(9f / 16f)
            .clip(frameShape)
            .background(
                if (isPlaying) Color.Black
                else MaterialTheme.colorScheme.surfaceContainerHighest
            )
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, frameShape)
    ) {
        if (isPlaying) {
            AndroidView(
                factory = { ctx -> TextureView(ctx).also { controller.bind(it) } },
                update = { },
                modifier = Modifier.fillMaxSize()
            )
            if (!state.selectedInfo.isDirect) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(10.dp)
                ) {
                    Text(
                        text = state.selectedInfo.resolution.describe(),
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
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
                    .padding(horizontal = 16.dp, vertical = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                ) {
                    Icon(
                        imageVector = Icons.Filled.VideoLibrary,
                        contentDescription = null,
                        modifier = Modifier
                            .padding(14.dp)
                            .size(28.dp)
                    )
                }
                Spacer(Modifier.height(14.dp))
                Text(
                    text = stringResource(R.string.preview_empty_title),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.preview_empty_body, slotLabel(state.selectedSlot)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(14.dp))
                Button(onClick = onPickVideo) {
                    Icon(imageVector = Icons.Filled.Add, contentDescription = null)
                    Text(
                        text = stringResource(R.string.pick_video),
                        modifier = Modifier.padding(start = 6.dp),
                        maxLines = 1
                    )
                }
                if (state.allLibraryVideos.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    TextButton(onClick = onUseFromLibrary) {
                        Text(stringResource(R.string.use_from_library), maxLines = 1)
                    }
                }
            }
        }

        // 2×2 slot status dots (populated / selected), one merged description.
        SlotDots(state = state, modifier = Modifier.align(Alignment.TopEnd))
    }
}

@Composable
private fun SlotDots(state: UiState, modifier: Modifier = Modifier) {
    val slotLabels = WallpaperSlot.entries.map { slotLabel(it) }
    val description = WallpaperSlot.entries.zip(slotLabels).joinToString(separator = "; ") { (slot, label) ->
        val info = state.infoFor(slot)
        val status = if (info.populated) "populated" else "empty"
        val selected = if (slot == state.selectedSlot) ", selected" else ""
        "$label: $status$selected"
    }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.92f),
        modifier = modifier.padding(10.dp)
    ) {
        Column(
            modifier = Modifier
                .padding(7.dp)
                .semantics(mergeDescendants = true) { contentDescription = description },
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            // Entries order: HOME_LIGHT, HOME_DARK / LOCK_LIGHT, LOCK_DARK.
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                SlotDot(state = state, slot = WallpaperSlot.HOME_LIGHT)
                SlotDot(state = state, slot = WallpaperSlot.HOME_DARK)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                SlotDot(state = state, slot = WallpaperSlot.LOCK_LIGHT)
                SlotDot(state = state, slot = WallpaperSlot.LOCK_DARK)
            }
        }
    }
}

@Composable
private fun SlotDot(state: UiState, slot: WallpaperSlot) {
    val info = state.infoFor(slot)
    val selected = slot == state.selectedSlot
    val filled = info.populated
    Box(
        Modifier
            .size(8.dp)
            .clip(CircleShape)
            .background(
                if (filled) MaterialTheme.colorScheme.primary else Color.Transparent
            )
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                shape = CircleShape
            )
    )
}

// --------------------------------------------------------------------------------------
// Grouped settings (Android 17 Pixel Settings style)
// --------------------------------------------------------------------------------------

/**
 * Outside group label + neutral `surfaceContainer` card. Rows inside are
 * stacked with 2dp gaps; the card's 20dp shape clips the first/last row.
 */
@Composable
private fun SettingsGroup(
    label: String,
    modifier: Modifier = Modifier,
    trailingActions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 4.dp, end = 4.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            trailingActions()
        }
        Card(
            shape = RoundedCornerShape(20.dp),
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                contentColor = MaterialTheme.colorScheme.onSurface
            ),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) { content() }
        }
    }
}

@Composable
private fun GroupRow(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp)
    ) { content() }
}

/** Connected expressive toggle segment row (2dp gaps) for single-choice settings. */
@Composable
private fun SegRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) { content() }
}

@Composable
private fun SegToggle(
    label: String,
    checked: Boolean,
    modifier: Modifier = Modifier,
    onSelect: () -> Unit
) {
    ToggleButton(
        checked = checked,
        onCheckedChange = { if (it) onSelect() },
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 8.dp),
        modifier = modifier
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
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

/**
 * Slider seeded once per (label + range) site; the value label reads the live
 * [SliderState] so the readout tracks the thumb during a drag, and the value
 * persists on drag finish. No external-value sync effect.
 */
@Composable
private fun StrengthSlider(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit = {},
    onFinished: (Float) -> Unit
) {
    val sliderState: SliderState = remember(label, valueRange) {
        SliderState(value = value.coerceIn(valueRange), trackRange = valueRange)
    }
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = String.format(Locale.US, "%.1f", sliderState.value),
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

// --------------------------------------------------------------------------------------
// Playlist group
// --------------------------------------------------------------------------------------

@Composable
private fun PlaylistGroup(
    state: UiState,
    viewModel: SettingsViewModel,
    onPickVideo: () -> Unit,
    onUseFromLibrary: () -> Unit,
    onRequestRemove: (VideoSettings) -> Unit
) {
    val info = state.selectedInfo
    SettingsGroup(
        label = stringResource(R.string.recent_files),
        trailingActions = {
            IconButton(onClick = onPickVideo) {
                Icon(
                    imageVector = Icons.Filled.Add,
                    contentDescription = stringResource(R.string.add_video)
                )
            }
            IconButton(onClick = onUseFromLibrary, enabled = state.allLibraryVideos.isNotEmpty()) {
                Icon(
                    imageVector = Icons.Filled.VideoLibrary,
                    contentDescription = stringResource(R.string.use_from_library)
                )
            }
        }
    ) {
        GroupRow {
            Text(
                text = stringResource(R.string.playback_mode_setting),
                style = MaterialTheme.typography.labelLarge
            )
            Spacer(Modifier.height(8.dp))
            SegRow {
                PlaybackMode.entries.forEach { mode ->
                    SegToggle(
                        label = playbackModeLabel(mode),
                        checked = info.playbackMode == mode,
                        modifier = Modifier.weight(1f),
                        onSelect = { viewModel.setSlotPlaybackMode(state.selectedSlot, mode) }
                    )
                }
            }
        }
        if (info.playlist.isEmpty()) {
            GroupRow {
                Text(
                    text = stringResource(R.string.playlist_instructions_empty),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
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
    var menuExpanded by remember(entry.fileName, entry.slot) { mutableStateOf(false) }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onActivate() }
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(48.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.surfaceContainerHighest),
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
        }
        if (isActive) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer
            ) {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = stringResource(R.string.active_badge),
                    modifier = Modifier
                        .padding(6.dp)
                        .size(16.dp)
                )
            }
            Spacer(Modifier.size(4.dp))
        }
        Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(
                    imageVector = Icons.Filled.MoreVert,
                    contentDescription = stringResource(R.string.more_options)
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false }
            ) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.tune_video)) },
                    leadingIcon = { Icon(Icons.Filled.Tune, contentDescription = null) },
                    onClick = { menuExpanded = false; onTune() }
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.move_up)) },
                    leadingIcon = { Icon(Icons.Filled.KeyboardArrowUp, contentDescription = null) },
                    onClick = { menuExpanded = false; onMoveUp() },
                    enabled = canMoveUp
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.move_down)) },
                    leadingIcon = { Icon(Icons.Filled.KeyboardArrowDown, contentDescription = null) },
                    onClick = { menuExpanded = false; onMoveDown() },
                    enabled = canMoveDown
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.remove_action)) },
                    leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
                    onClick = { menuExpanded = false; onRemove() }
                )
            }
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
        Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest))
    }
}

// --------------------------------------------------------------------------------------
// Playback / Motion & Touch / Display / Battery groups
// --------------------------------------------------------------------------------------

@Composable
private fun PlaybackGroup(state: UiState, viewModel: SettingsViewModel) {
    SettingsGroup(label = stringResource(R.string.settings_playback_header)) {
        GroupRow {
            Text(stringResource(R.string.start_time_label), style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.height(8.dp))
            SegRow {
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
        }
        GroupRow {
            Text(
                text = stringResource(R.string.status_bar_icons_label),
                style = MaterialTheme.typography.labelLarge
            )
            Spacer(Modifier.height(8.dp))
            SegRow {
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
}

@Composable
private fun MotionTouchGroup(state: UiState, viewModel: SettingsViewModel) {
    SettingsGroup(label = stringResource(R.string.settings_motion_header)) {
        GroupRow {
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
                    onFinished = viewModel::setParallaxStrength
                )
            }
        }
        GroupRow {
            Text(
                text = stringResource(R.string.touch_effects_label),
                style = MaterialTheme.typography.labelLarge
            )
            Spacer(Modifier.height(8.dp))
            SegRow {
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
                    onFinished = viewModel::setKineticIntensity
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
}

@Composable
private fun DisplayGroup(state: UiState, viewModel: SettingsViewModel) {
    SettingsGroup(label = stringResource(R.string.settings_display_header)) {
        GroupRow {
            SwitchRow(
                title = stringResource(R.string.floating_preview_label),
                subtitle = stringResource(R.string.floating_preview_description),
                checked = state.floatingPreviewEnabled,
                onCheckedChange = viewModel::setFloatingPreviewEnabled
            )
        }
    }
}

@Composable
private fun BatteryGroup(onOpenBatterySettings: () -> Unit) {
    SettingsGroup(label = stringResource(R.string.action_battery_optimization)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.errorContainer,
                contentColor = MaterialTheme.colorScheme.onErrorContainer
            ) {
                Icon(
                    imageVector = Icons.Filled.BatteryChargingFull,
                    contentDescription = null,
                    modifier = Modifier
                        .padding(10.dp)
                        .size(22.dp)
                )
            }
            Spacer(Modifier.size(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.battery_warning_title),
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = stringResource(R.string.battery_warning_desc),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(Modifier.size(8.dp))
            FilledTonalButton(
                onClick = onOpenBatterySettings,
                colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.secondaryContainer,
                    contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                )
            ) {
                Text(stringResource(R.string.battery_warning_btn), maxLines = 1)
            }
        }
    }
}

// --------------------------------------------------------------------------------------
// Set wallpaper split CTA (floating)
// --------------------------------------------------------------------------------------

@Composable
private fun SetWallpaperFab(
    state: UiState,
    enabled: Boolean,
    onSetWallpaper: (WallpaperSlot) -> Unit
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val populatedSlots = WallpaperSlot.entries.filter { state.infoFor(it).populated }
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center
    ) {
        SplitButtonLayout(
            leadingButton = {
                SplitButtonDefaults.LeadingButton(
                    onClick = { onSetWallpaper(state.selectedSlot) },
                    enabled = enabled
                ) {
                    Icon(imageVector = Icons.Filled.Wallpaper, contentDescription = null)
                    Text(
                        text = stringResource(R.string.set_wallpaper),
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
            },
            trailingButton = {
                SplitButtonDefaults.TrailingButton(
                    onClick = { menuExpanded = true },
                    enabled = populatedSlots.isNotEmpty()
                ) {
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
            populatedSlots.forEach { slot ->
                DropdownMenuItem(
                    text = {
                        Text(stringResource(R.string.set_wallpaper_for_slot, slotLabel(slot)))
                    },
                    leadingIcon = {
                        if (slot == state.selectedSlot) {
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
// Library picker sheet
// --------------------------------------------------------------------------------------

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LibraryPickerSheet(
    state: UiState,
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    val sheetState = rememberBottomSheetState(initialValue = SheetValue.PartiallyExpanded)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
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
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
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
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(MaterialTheme.colorScheme.surfaceContainerHighest),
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
                                Icon(
                                    imageVector = Icons.Filled.Check,
                                    contentDescription = stringResource(R.string.active_badge),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant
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
// Labels
// --------------------------------------------------------------------------------------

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
private fun playbackModeLabel(mode: PlaybackMode): String = stringResource(
    when (mode) {
        PlaybackMode.LOOP -> R.string.playback_mode_loop
        PlaybackMode.ONE_SHOT -> R.string.playback_mode_oneshot
        PlaybackMode.LOOP_ALL -> R.string.playback_mode_loop_all
        PlaybackMode.SHUFFLE -> R.string.playback_mode_shuffle
    }
)
