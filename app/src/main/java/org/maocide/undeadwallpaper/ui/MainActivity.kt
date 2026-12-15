package org.maocide.undeadwallpaper.ui

import android.app.WallpaperManager
import android.content.ComponentName
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import org.maocide.undeadwallpaper.R
import org.maocide.undeadwallpaper.service.UndeadWallpaperService
import org.maocide.undeadwallpaper.ui.theme.VideoWallpaperTheme
import org.maocide.undeadwallpaper.utils.FileLogger

/** Top-level navigation destinations for the single-activity app. */
private enum class Screen { SETTINGS, ABOUT }

class MainActivity : ComponentActivity() {

    private val viewModel: SettingsViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        window.setHideOverlayWindows(true)

        setContent {
            VideoWallpaperTheme {
                VideoWallpaperApp(viewModel = viewModel)
            }
        }
    }
}

@Composable
private fun VideoWallpaperApp(viewModel: SettingsViewModel) {
    val context = LocalContext.current
    var screen by rememberSaveable { mutableStateOf(Screen.SETTINGS) }

    // Refresh battery-optimization state and slot/library data whenever we return.
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                viewModel.refreshBatteryOptimizationState()
                viewModel.refresh()
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    val pickVideoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            viewModel.importVideo(uri)
        }
    }

    val onPickVideo: () -> Unit = {
        pickVideoLauncher.launch(arrayOf("video/*"))
    }

    val onSetWallpaper: (org.maocide.undeadwallpaper.model.WallpaperSlot) -> Unit = { slot ->
        val hasVideo = viewModel.prepareSetWallpaper(slot)
        if (!hasVideo) {
            Toast.makeText(
                context,
                context.getString(R.string.select_video_first_message),
                Toast.LENGTH_SHORT
            ).show()
        } else {
            Toast.makeText(
                context,
                context.getString(R.string.activating_wallpaper_message),
                Toast.LENGTH_SHORT
            ).show()
            launchWallpaperPicker(context)
        }
    }

    val onOpenBatterySettings: () -> Unit = { openBatteryOptimizationSettings(context) }
    val onOpenFaq: () -> Unit = { openFaq(context) }

    when (screen) {
        Screen.SETTINGS -> SettingsScreen(
            viewModel = viewModel,
            onPickVideo = onPickVideo,
            onSetWallpaper = onSetWallpaper,
            onOpenAbout = { screen = Screen.ABOUT },
            onOpenBatterySettings = onOpenBatterySettings,
            onOpenFaq = onOpenFaq
        )
        Screen.ABOUT -> AboutScreen(
            viewModel = viewModel,
            onBack = { screen = Screen.SETTINGS }
        )
    }
}

private fun launchWallpaperPicker(context: android.content.Context) {
    val intent = Intent(WallpaperManager.ACTION_CHANGE_LIVE_WALLPAPER).apply {
        putExtra(
            WallpaperManager.EXTRA_LIVE_WALLPAPER_COMPONENT,
            ComponentName(context, UndeadWallpaperService::class.java)
        )
    }
    try {
        context.startActivity(intent)
    } catch (e: Exception) {
        FileLogger.e("MainActivity", "Failed to launch wallpaper picker", e)
        Toast.makeText(
            context,
            context.getString(R.string.error_device_not_supported),
            Toast.LENGTH_LONG
        ).show()
    }
}

private fun openBatteryOptimizationSettings(context: android.content.Context) {
    val requestIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
        data = "package:${context.packageName}".toUri()
    }
    try {
        context.startActivity(requestIntent)
        return
    } catch (e: Exception) {
        FileLogger.w("MainActivity", "IGNORE_BATTERY_OPTIMIZATIONS unavailable, falling back", e)
    }
    try {
        context.startActivity(
            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = "package:${context.packageName}".toUri()
            }
        )
    } catch (e: Exception) {
        FileLogger.e("MainActivity", "Failed to open app settings", e)
        Toast.makeText(
            context,
            context.getString(R.string.error_open_settings_failed),
            Toast.LENGTH_SHORT
        ).show()
    }
}

private fun openFaq(context: android.content.Context) {
    try {
        context.startActivity(
            Intent(Intent.ACTION_VIEW).apply {
                data = "https://github.com/maocide/UndeadWallpaper/blob/master/FAQ.md".toUri()
            }
        )
    } catch (e: Exception) {
        FileLogger.e("MainActivity", "Failed to open FAQ", e)
        Toast.makeText(
            context,
            context.getString(R.string.error_no_browser),
            Toast.LENGTH_SHORT
        ).show()
    }
}
