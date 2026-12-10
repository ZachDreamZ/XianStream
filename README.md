# XianStream

**XianStream** is a Donghua-only Android video streaming and offline playback app built on Mihon's architecture, reskinned with a **Jade & Ink (Guochao / Xianxia)** Material 3 theme and powered by **AndroidX Media3 (ExoPlayer)** with an **IDM-style multi-connection zero-buffering engine**.

## Key Features

- **Branding & Theme**: Rebranded as **XianStream** (`app.xianstream`) with Jade & Ink Material 3 palette, custom play-crest icons, `xianstream://` deep links, and full Donghua/Episode/Watching/Player/Subber copy.
- **IDM Zero-Buffer Streaming Engine (`ui/player/engine/`)**:
  - `IdmMultiStreamDataSource`: 8x–16x parallel HTTP byte-range chunk pipelining with per-chunk retry and stall isolation.
  - `HlsSegmentPrefetcher`: Locks onto highest-BANDWIDTH HLS variants (Lossless Quality Lock) and prefetches upcoming segments in parallel into `SimpleCache`.
  - `VideoCacheManager`: 2 GB persistent LRU disk cache, 16-connection OkHttp pool, and automatic 75% next-episode pre-buffering.
  - `VideoOptimizationEngine`: Aggressive `60s–180s` Zero-Buffer `DefaultLoadControl` (128 MB RAM budget), Lossless Quality Lock (no ABR downscaling), and hardware async MediaCodec decoding.
- **IDM Offline Episode Downloader (`IdmOfflineVideoDownloader`)**:
  - Multi-connection (`8x`–`16x`) parallel byte-range downloads with pause/resume and sidecar subtitle saving (`.srt`/`.vtt`/`.ass`).
  - Lossless HLS-to-local `.ts` offline episode downloads.
  - Instant offline playback priority (`0 ms` buffering, zero mobile data).
- **Enhanced Donghua Player (`DonghuaPlayerActivity`)**:
  - Touch gestures: double-tap left/right (`±10s`), left vertical swipe (brightness), right vertical swipe (volume), long-press hold (`2.0x Turbo`).
  - One-tap **Save Offline**, **Live IDM Telemetry HUD**, **Skip OP (+85s)**, **Screen Lock**, **Aspect Ratio Switcher (Fit/Crop/Stretch/Width)**, **200% Audio Boost (`LoudnessEnhancer`)**, **Subtitle Toggle (`CC`)**, **In-Player Episode Drawer**, **5s Auto-Play Next Countdown**, and **Picture-in-Picture (PiP)**.

## Building

Open in **Android Studio** or run with an Android SDK installed:

```bash
./gradlew :app:assembleDebug
```
