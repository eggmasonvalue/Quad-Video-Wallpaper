# Video Wallpaper

An offline, OpenGL-accelerated, Media3 ExoPlayer video live wallpaper app redesigned for Pixel phones with **Material 3 Expressive** (Jetpack Compose) and **4-slot wallpapers** (Home/Lock × Light/Dark).

> Fork of [maocide/UndeadWallpaper](https://github.com/maocide/UndeadWallpaper) (GPLv3), reworked for modern Pixel devices (Android 15–17, `minSdk 35`, `compileSdk 37.1`).

**▶ Watch the demo:** [assets/demo.mp4](assets/demo.mp4) — a full-resolution screen recording of the app in use.

<!--
GitHub only renders an inline video player for a
https://github.com/user-attachments/assets/<uuid> URL (it strips <video>
tags and ignores raw .mp4 embeds). To get an inline player, drag
assets/demo.mp4 into the GitHub web editor (github.com) and replace the
link above with the generated user-attachments URL.
-->

## Highlights

- **Works Out of the Box**
  - Ships with built-in default Light and Dark wallpapers — *Rowing Past the Break — Day* (Light) and *Rowing Past the Break — Dawn* (Dark) — so a wallpaper plays immediately after install. Pick your own videos per slot, or clear a slot, at any time from the slot toggles and library picker.
- **Pixel-Native Material 3 Expressive UI**
  - Built with Jetpack Compose (`compose-bom:2026.12.00`, `material3:1.5.0` stable), `MaterialExpressiveTheme`, `MotionScheme.expressive()`, and Pixel dynamic color (`dynamicLightColorScheme` / `dynamicDarkColorScheme`).
  - Uses your Pixel's system **Google Sans Flex** (`DeviceFontFamilyName("google-sans-flex")`) across all baseline and emphasized typography scales with zero bundled font bloat.
  - Pure `ComponentActivity` with edge-to-edge rendering, adaptive + monochrome themed launcher icons, and clean neutral tonal surfaces.
- **Separate Home / Lock & Light / Dark Wallpapers (4 Slots)**
  - Assign independent videos and playlists to **Home Light**, **Home Dark**, **Lock Light**, and **Lock Dark** — or reuse already-imported videos across slots without duplicating files.
  - **Live automatic switching:** uses `WallpaperService.Engine.getWallpaperFlags()` / `onWallpaperFlagsChanged()` plus keyguard and `uiMode` listeners to switch seamlessly on lock/unlock and system Light/Dark theme changes.
  - **Automatic fallback chain:** unset slots fall back cleanly (`exact` → `same screen, other theme` → `other screen, same theme` → `other screen, other theme`), with an indicator badge in the preview.
- **Hardware-Accelerated Playback & Controls**
  - OpenGL ES + Media3 ExoPlayer pipeline with gapless playlist chunking (`Loop`, `One-shot`, `Loop all`, `Shuffle`).
  - Per-video transform sheet (`Fit` / `Fill` / `Stretch`, zoom, pan X/Y, rotation, flip H/V, brightness, contrast, saturation) with live preview.
  - Launcher parallax, touch effects (`Bounce`, `Shake`, `Hop`) with haptics, status bar icon contrast hints, and strict offline privacy (zero ads, zero telemetry, zero network permissions).

## Building

Requires JDK 21 and Android SDK Platform `37.1` (`compileSdk 37.1`, `minSdk 35`):

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Install directly to a connected device over ADB:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## License

Licensed under the [GNU General Public License v3.0](LICENSE).
