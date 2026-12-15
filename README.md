# Video Wallpaper

An offline, OpenGL-accelerated, Media3 ExoPlayer video live wallpaper app redesigned for Pixel phones with **Material 3 Expressive** (Jetpack Compose) and **4-slot wallpapers** (Home/Lock × Light/Dark).

> Fork of [maocide/UndeadWallpaper](https://github.com/maocide/UndeadWallpaper) (GPLv3), stripped of zombie theming and overhauled for modern Pixel devices (Android 15–17, `minSdk 35`, `compileSdk 37.1`).

<div align="center">
  <img src="assets/demo.webp" width="320" alt="Video Wallpaper Demo">
</div>

<p align="center">
  <sub>Full-resolution recording: <a href="assets/demo.mp4">assets/demo.mp4</a></sub>
</p>

## Highlights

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
