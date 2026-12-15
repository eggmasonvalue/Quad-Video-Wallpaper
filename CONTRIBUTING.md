# Contributing to Video Wallpaper

Video Wallpaper is an open-source, offline video live wallpaper app for
Pixel-class Android devices — Jetpack Compose with Material 3
Expressive, Media3 ExoPlayer, and an OpenGL ES rendering pipeline.
This repository (`eggmasonvalue/Quad-Video-Wallpaper`) is a fork of
[maocide/UndeadWallpaper](https://github.com/maocide/UndeadWallpaper),
distributed under the GNU General Public License v3.0 (see `LICENSE`).

## Requirements

- **Android 15 or newer** — `minSdk 35`. Active development targets the
  current release only; there are no legacy backports.
- **JDK 21** and the Android SDK platform matching `compileSdk` in
  `app/build.gradle.kts`.
- Kotlin and Jetpack Compose (Material 3 Expressive). Keep new UI in
  Compose; do not add View-system screens, layouts, or dependencies
  without discussing them in an issue first.

Build and test locally:

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Releases are published as signed APKs on **GitHub Releases** from this
repository. Build from source if you prefer not to use a release
binary; third-party repacks with different signatures are unsupported.

## Principles

Every change should keep these properties:

1. **Stay in scope.** The app does one thing: it plays videos you
   already have on your phone as home/lock screen wallpapers, in four
   slots (Home/Lock × Light/Dark). It is not a file manager, gallery,
   or downloader, and it must stay completely offline — no network
   features, analytics, telemetry, or ads, ever.
2. **Performance and battery first.** This runs as a continuous
   background service, so small inefficiencies compound. Avoid memory
   leaks, thread starvation, unnecessary wake locks, and anything that
   forces software video decoding. Use the hardware decoder path.
3. **Simple core flow.** Pick a video, choose a slot, set the
   wallpaper — done in a couple of taps. Advanced controls (zoom, pan,
   rotation, flip, colour) belong in the per-video settings sheet, out
   of the way of everyday use.

A note on names: the app label is “Video Wallpaper”, but the existing
package/application identity is intentionally unchanged so installs
upgrade in place. Please do not rename the package, applicationId, or
persisted storage keys as part of unrelated work.

## AI-assisted contributions

AI tools are welcome as part of the workflow, paired with human
judgement. You are responsible for every line you submit:

- Do not submit unreviewed, automatically generated dumps. Be able to
  explain what your change does, how it affects memory and battery,
  and how it fits the principles above.
- Speculative feature proposals without a working prototype will be
  closed without engagement.

## Licensing

The project is licensed under the **GNU GPL v3.0**. Contributions are
accepted under the same license. If you fork the code, derivative
distributions must remain open source under the GPLv3 with matching
source code. Upstream attribution must be preserved — see `README.md`
and `LICENSE`.

## Submitting changes

1. **Discuss first.** Open an issue before writing code for anything
   beyond a small fix, and check the change fits the principles above.
2. **Keep it atomic.** One pull request = one specific fix or
   enhancement. Do not bundle UI refactors with engine changes.
3. **Verify on hardware.** Test on a physical Android 15+ device, not
   only an emulator, and note the device and refresh rate you tested
   with in the pull request.
4. **Do not stage secrets.** Keystores, signing passwords, and
   `local.properties` are git-ignored for a reason — keep them out of
   commits and pull requests.
