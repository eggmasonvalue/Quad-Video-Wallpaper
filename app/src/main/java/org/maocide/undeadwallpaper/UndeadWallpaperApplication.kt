package org.maocide.undeadwallpaper

import android.app.Application
import android.content.Context
import android.os.UserManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import org.maocide.undeadwallpaper.data.PreferencesManager
import org.maocide.undeadwallpaper.data.VideoFileManager
import org.maocide.undeadwallpaper.utils.FileLogger

class UndeadWallpaperApplication : Application() {

    override fun onCreate() {
        super.onCreate()

        // Direct Boot guard: credential-encrypted storage (preferences, filesDir
        // logs, external video files) is unavailable until the user unlocks.
        // The wallpaper engine re-checks on ACTION_USER_UNLOCKED and visibility.
        // No forced night mode: the app and wallpaper follow the system
        // light/dark setting naturally.
        val userManager = getSystemService(Context.USER_SERVICE) as? UserManager
        if (userManager != null && !userManager.isUserUnlocked) {
            FileLogger.i("UndeadWallpaperApplication", "Storage locked (Direct Boot); deferring init until unlock.")
            return
        }

        // Read preferences and initialize the FileLogger
        val prefs = PreferencesManager(this)
        FileLogger.setLoggingEnabled(prefs.isLoggingEnabled())
        FileLogger.init(this)

        // Asynchronously perform storage and playlist startup maintenance on Dispatchers.IO
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                VideoFileManager(this@UndeadWallpaperApplication).performStartupMaintenance()
            } catch (e: Exception) {
                if (e is CancellationException) {
                    ensureActive()
                }
                FileLogger.e("UndeadWallpaperApplication", "Startup maintenance failed", e)
            }
        }
    }
}
