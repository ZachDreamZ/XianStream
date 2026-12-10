<div align="center">

<img src="assets/banner-hero.svg" alt="XianStream — Lossless Donghua Streaming & Offline Player" width="100%" />

<br />
<br />

[![Build APK](https://img.shields.io/github/actions/workflow/status/ZachDreamZ/XianStream/build-xianstream-apk.yml?branch=main&style=for-the-badge&logo=githubactions&logoColor=5EE6B8&label=APK%20Build&color=0F6B50)](https://github.com/ZachDreamZ/XianStream/actions)
[![Latest Release](https://img.shields.io/github/v/release/ZachDreamZ/XianStream?include_prereleases&style=for-the-badge&color=E8C06A&labelColor=0D1214&label=Download%20APK)](https://github.com/ZachDreamZ/XianStream/releases)
[![Engine](https://img.shields.io/badge/Engine-IDM_v3_Adaptive_16x-5EE6B8?style=for-the-badge&labelColor=0D1214)](#-idm-v3-zero-buffer-engine)
[![Player](https://img.shields.io/badge/Player-Media3_1.5.1_Lossless-E8C06A?style=for-the-badge&labelColor=0D1214)](#-donghua-player-features)
[![Extensions](https://img.shields.io/badge/Extensions-libVersion_2.0-5EE6B8?style=for-the-badge&labelColor=0D1214)](https://github.com/ZachDreamZ/xianstream-extensions)

<br />

**A dedicated, zero-buffer Donghua video streaming & offline playback Android app built in Jade & Ink Material 3.**

[Download Latest APK](https://github.com/ZachDreamZ/XianStream/releases) • [Official Extensions Repo](https://github.com/ZachDreamZ/xianstream-extensions) • [IDM v3 Engine](#-idm-v3-zero-buffer-engine) • [Features](#-donghua-player-features)

</div>

## ⚡ IDM v3 Zero-Buffer Engine
- **AIMD Congestion-Aware Parallelism (8x–16x)**: Splits video streams into parallel byte-range chunks, backs off smoothly on HTTP `429`/`503` (honoring `Retry-After`), and ramps back up cleanly once healthy.
- **Adaptive P90 Hedged Straggler-Killer**: Computes live EMA chunk latency and fires a duplicate hedged fetch on a fresh socket after `clamp(ema * 1.8, 650ms, 2800ms)`—eliminating 99th-percentile stall spikes on mobile data.
- **Lossless Quality Lock + 10-Bit HDR Hardware Decode**: Locks Media3 `DefaultTrackSelector` to maximum bitrate/resolution with asynchronous MediaCodec queueing and `CLOSEST_SYNC` instant seeking.
- **Batch Season Offline Downloader**: Downloads full seasons with 2-episode thermal throttling, `FileChannel` `pwrite` resume checkpoints, HLS-to-`.ts` lossless saving, sidecar `.srt`/`.ass`/`.vtt` subtitles, and optional watched auto-cleanup.

## 🎬 Donghua Player Features
- **Smart OP/ED Skip & Auto-Skip**: Floating Jade & Gold `Skip OP (+85s)` and `Skip ED → Next Episode` pills + configurable Auto-Skip OP.
- **Multi-Track Audio & Styled Subtitles**: Switch Mandarin / Cantonese / Japanese / English audio and embedded/external subtitle tracks with high-contrast White or Xianxia Gold (`#E8C06A`) outlined captions.
- **Sleep Timer with Smooth Audio Fade-Out**: `15m`, `30m`, `45m`, `60m`, or `End of Episode` with 5-second volume fade-out.
- **Full Gesture Suite**: Double-tap `±10s`, left/right swipe brightness & volume, long-press `2.0x` hold, 200% `LoudnessEnhancer` audio boost, PiP, screen lock, slide-in Episode Drawer, and 65% next-episode 24 MB pre-buffering.

## 🧩 Dedicated `libVersion 2.0` Extension Ecosystem
XianStream uses the `xianstream.extension` manifest feature and `libVersion 2.0`, cleanly isolating it from legacy Mihon/Tachiyomi manga plugins. Add the official repository under **Settings → Browse → Extension repos**:

```text
https://raw.githubusercontent.com/ZachDreamZ/xianstream-extensions/main/index.min.json
```
