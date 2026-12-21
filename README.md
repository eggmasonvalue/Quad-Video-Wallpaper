# Video Wallpaper

An offline, OpenGL-accelerated, Media3 ExoPlayer video live wallpaper app redesigned for Pixel phones with **Material 3 Expressive** (Jetpack Compose) and **4-slot wallpapers** (Home/Lock × Light/Dark).

> Fork of [maocide/UndeadWallpaper](https://github.com/maocide/UndeadWallpaper) (GPLv3), reworked for modern Pixel devices (Android 15–17, `minSdk 35`, `compileSdk 37.1`).

https://github.com/user-attachments/assets/cde1eab3-93fd-423b-a361-899cf425a27a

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
  - OpenGL ES + Media3 ExoPlayer pipeline with gapless playlist chunking (`Loop`, `One-shot`, `Loop all`, `Shuffle`), VSYNC-aligned frame pacing and surface frame-rate voting inherited from the upstream `v1.5.1` engine.
  - Per-video transform sheet (`Fit` / `Fill` / `Stretch`, zoom, pan X/Y, rotation, flip H/V, brightness, contrast, saturation, backdrop canvas and Material You accent) with live preview.
  - Launcher parallax, touch effects (`Bounce`, `Shake`, `Hop`) with haptics, status bar icon contrast hints, and strict offline privacy (zero ads, zero telemetry, zero network permissions).
- **Reproducible Performance Methodology**
  - Exact `ffmpeg` test-clip generation, thermal/warmup gates, and stock `adb` / SurfaceFlinger / `perfetto` verification commands are published in **[BENCHMARKS.md](BENCHMARKS.md)** — ported from upstream, where the reference numbers were measured. Re-run the protocol on your own device rather than trusting any table.

## Building

Requires JDK 21 and Android SDK Platform `37.1` (`compileSdk 37.1`, `minSdk 35`):

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

Install directly to a connected device over ADB:

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Official Builds & Signature Verification

Official binaries of **this fork** are distributed only through this repository's
[GitHub Releases](https://github.com/eggmasonvalue/Quad-Video-Wallpaper/releases).
Forks and APKs from third-party mirrors or re-uploads are unofficial: verify before
installing.

> **Not upstream's fingerprints:** Upstream
> [maocide/UndeadWallpaper](https://github.com/maocide/UndeadWallpaper#official-builds--signature-verification)
> publishes its maintainer/Play signing certificates
> (`62593e63…f0b8`, `f3fa6cc…a21`). Those keys sign **upstream** builds only —
> this fork is signed with its own maintainer key (held in GitHub Actions
> secrets, see `.github/workflows/release.yml`), and no fork release is signed
> by upstream's keys. The fork's release-certificate SHA-256 will be published
> in the notes of the first signed release; until then, verify a downloaded APK
> by checking that `apksigner` reports a signer and that it matches your
> previously installed fork build.

Official builds declare **no `INTERNET` permission**. An APK carrying this name
that requests network access is not ours.

```bash
# Android SDK build-tools
apksigner verify --print-certs VideoWallpaper-<tag>.apk
#   Signer #1 certificate SHA-256 digest: …

# Any JDK 11+ (prints the same digest as uppercase hex with colons)
keytool -printcert -jarfile VideoWallpaper-<tag>.apk
#   SHA256: …
```

## License

Licensed under the [GNU General Public License v3.0](LICENSE).
