# Video Wallpaper — FAQ

Video Wallpaper is an offline, Pixel-first live wallpaper app built with
Jetpack Compose and Material 3 Expressive. It turns videos stored on your
phone into animated home and lock screen wallpapers. It requires
Android 15 or newer (minSdk 35).

## Does it work out of the box?

Yes. The app ships with built-in default wallpapers:

- **Light:** *Rowing Past the Break — Day*
- **Dark:** *Rowing Past the Break — Dawn*

They are set up for the Home Light and Home Dark slots, so the wallpaper
plays as soon as you apply Video Wallpaper as your live wallpaper — no
video needs to be picked first. Lock screen slots fall back to the
matching Home video until you assign one of your own (see below).

## Can I use different videos on the Home screen and Lock screen, and for Light and Dark mode?

Yes — this is a headline feature of this fork. There are four independent
slots: **Home Light, Home Dark, Lock Light, and Lock Dark**. Switch
between them with the Home/Lock and Light/Dark toggles at the top of the
settings screen, and assign a video (or playlist) to each one.

The wallpaper switches automatically when the system reports a
home/lock change or a light/dark theme change. If a slot is empty, the
app falls back in this order, and the preview shows a “Falling back to …”
badge so you know which video will actually play:

1. The exact slot (e.g. Lock Dark)
2. Same screen, other theme (Lock Light)
3. Other screen, same theme (Home Dark)
4. Other screen, other theme (Home Light)

Note that a few phone makers (notably some Xiaomi/HyperOS builds)
restrict third-party live wallpapers on the lock screen regardless of
app settings. If your lock screen stays static there, first make sure
Video Wallpaper is applied to both Home and Lock screens in the system
live wallpaper picker.

## How do I pick a custom video?

1. Select the slot you want to change (Home or Lock, Light or Dark).
2. Tap **Pick video** (or **Replace**, or **Add video** in the playlist
   section) and choose a video in the Android system file picker. The
   app reads only the video you pick — it does not scan your whole
   media library.
3. Or tap **Use from library** to assign a video you already imported
   to this slot, without copying it again.
4. Tap **Tune** to adjust that video for this slot: scaling
   (Fit/Fill/Stretch), zoom, pan, rotation, flip, brightness, contrast,
   and saturation.
5. Tap **Set wallpaper** and confirm Video Wallpaper in the system
   picker. Choose playback behaviour per slot under **Playback**
   (Loop, One-shot, Loop all, or Shuffle).

Each slot keeps its own playback mode and per-video tuning, so the same
file can be framed differently on Home and Lock screens.

## How do I clear a slot or go back to a previous video?

Select the slot, then tap **Clear**. That removes the active video from
that slot; playlist entries and imported files are kept, so you can
re-assign a video from your library at any time. To remove a video from
a slot's playlist entirely, use the remove action in the playlist
section and confirm.

Clearing a slot does not leave you with a broken wallpaper: the
fallback chain above applies, so another populated slot (or a built-in
default) is shown instead.

## Which video formats are supported? Do I need a hardware decoder?

The picker offers `video/*` files, and imports are validated as real,
playable video before they are copied in. In practice:

- **Most reliable:** MP4 (H.264), at or below 4K. MP4 files decode
  efficiently on virtually every Android phone.
- **Depends on your phone:** other containers and codecs (such as
  MKV, WebM, HEVC, or AV1) only play if your device has a codec that
  can decode them — ideally in hardware. If a video stutters, freezes,
  or fails to play, re-encode it to MP4/H.264.
- **Limits:** files up to 500 MB and up to roughly 4K resolution
  (about 12 megapixels per frame) are accepted. Very large or
  high-frame-rate videos can exceed what a phone's hardware decoder
  can handle smoothly, even if the file itself is valid.
- **GIFs and image sequences are not supported.** A GIF is decoded
  frame-by-frame in software, which drains battery. Convert it to an
  MP4 clip first.

Video Wallpaper plays video through Android's hardware-accelerated
Media3 ExoPlayer/OpenGL pipeline, so playback uses the phone's
dedicated video decoder chip rather than the CPU wherever the device
supports it.

## How much battery does it use?

Hardware video decoding is far cheaper than software decoding, but a
live wallpaper is still a continuously running background service, so
some drain is unavoidable. To keep it low:

- Prefer a single seamlessly looping clip over long playlists.
- Avoid unnecessarily large resolutions and extreme frame rates —
  downscale to your screen size if the original is much larger.
- Be aware that effects such as parallax and touch effects add a
  small amount of GPU work.

## My wallpaper freezes, stops, or reverts to a static background. Why?

Usually the phone maker's battery optimisation is killing the
wallpaper service in the background:

1. Look for the built-in **Allow background performance** card in the
   app and tap **Fix**.
2. In the system battery settings for Video Wallpaper, allow
   background usage and select **Unrestricted** (wording varies by
   manufacturer; “Don't optimise” is the equivalent on some phones).
   Merely toggling a main battery switch is often not enough on
   aggressive OEM builds.

If it still stops, re-apply the wallpaper with **Set wallpaper**, and
check for a phone-maker “battery saver” or app-lock feature that
supersedes the system setting.

## Touch effects and parallax don't react. Why?

**Touch effects** (Bounce, Shake, Hop) and **parallax** only work if
your launcher forwards touches and page swipes to the wallpaper layer.
Many stock launchers do; some heavily customised OEM launchers
swallow those touches before they reach the wallpaper, and no
wallpaper app can work around that. Trying a different launcher is
the usual fix. For the same reason, some launchers show a blurred
static frame in the app drawer instead of blurring the live video —
that is a launcher battery-saving shortcut, not something the
wallpaper controls.

## Why don't my status bar icons match the wallpaper colours?

The app extracts colours from your video (Material You dynamic
colour) and suggests matching status bar icon colours to the system.
Some manufacturers ignore or override those suggestions — notably,
some Samsung One UI versions rescan the screen and choose colours
themselves. On Pixel and near-stock Android this normally works as
expected; where it doesn't, it is an OS limitation rather than a
setting in this app.

## The file picker shows no thumbnails, or the picker is missing

The app deliberately uses the Android system file picker so it never
needs broad storage access. Grey or missing thumbnails usually mean
the ROM's media indexer is disabled or stripped; a missing/broken
picker means the system documents/media provider is missing on that
ROM. Re-enabling or reinstalling your system documents provider (or
using a stock-based ROM) fixes both.

## Is my data private?

Yes. Video Wallpaper is completely offline: it has no INTERNET
permission, no analytics, no tracking, and no ads. It only reads the
videos you explicitly pick (plus the bundled defaults), and everything
stays on your device. Debug logging is optional, off unless you turn
it on, and a log only leaves the phone if you explicitly share it.
See [PRIVACY_POLICY.md](PRIVACY_POLICY.md) for details.
