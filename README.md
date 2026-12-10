<div align="center">

<img src="assets/banner-hero.svg" alt="XianStream — Lossless Donghua Streaming & Offline Player" width="100%" />

<br />
<br />

[![Build APK](https://img.shields.io/github/actions/workflow/status/ZachDreamZ/XianStream/build-xianstream-apk.yml?branch=main&style=for-the-badge&logo=githubactions&logoColor=5EE6B8&label=APK%20Build&color=0F6B50)](https://github.com/ZachDreamZ/XianStream/actions)
[![Latest Release](https://img.shields.io/github/v/release/ZachDreamZ/XianStream?include_prereleases&style=for-the-badge&color=E8C06A&labelColor=0D1214&label=Download%20APK)](https://github.com/ZachDreamZ/XianStream/releases)
[![Engine](https://img.shields.io/badge/Engine-IDM_v4_Hedged_16x-5EE6B8?style=for-the-badge&labelColor=0D1214)](#-idm-v4-zero-buffer-engine)
[![Player](https://img.shields.io/badge/Player-Media3_1.5.1_GPU_Fidelity-E8C06A?style=for-the-badge&labelColor=0D1214)](#-jade--ink-cinema-player)
[![Extensions](https://img.shields.io/badge/Extensions-libVersion_2.0-5EE6B8?style=for-the-badge&labelColor=0D1214)](https://github.com/ZachDreamZ/xianstream-extensions)

<br />

**A dedicated, zero-buffer Donghua streaming & offline playback Android app engineered in Jade & Ink Material 3.**

[Download Latest APK](https://github.com/ZachDreamZ/XianStream/releases) • [Official Extensions Repo](https://github.com/ZachDreamZ/xianstream-extensions) • [IDM v4 Engine](#-idm-v4-zero-buffer-engine) • [Cinema Player](#-jade--ink-cinema-player)

</div>

## ⚡ IDM v4 Zero-Buffer Streaming & Offline Engine
- **AIMD Congestion-Aware Multi-Stream (`IdmMultiStreamDataSource`)**: Splits direct MP4/MKV/WebM streams across up to 16 parallel byte-range sockets, automatically caps to 3 sockets on ~1 Mbps links to prevent TCP thrashing, backs off cleanly on HTTP `429`/`503`, and recovers additively on fast Wi-Fi/5G.
- **Adaptive P90 Hedged Straggler-Killer (Streaming + Offline)**: Measures live EMA chunk latency and races a duplicate fetch on a fresh socket whenever any chunk stalls past `clamp(ema * 1.8, 650ms, 3000ms)`—eliminating tail-latency freezes during both live playback and offline downloads.
- **IDM v4 Offline Downloader (`IdmOfflineVideoDownloader`)**: Pre-allocated `FileChannel` `pwrite` resume checkpoints, parallel sidecar `.srt`/`.ass`/`.vtt` subtitle downloads, 256 KB buffered HLS-to-`.ts` lossless merging, and live ETA / peak-throughput telemetry.
- **Happy Eyeballs & Next-Episode Pre-Buffer (`VideoCacheManager`)**: OkHttp `fastFallback(true)`, persistent 2–4 GB LRU `SimpleCache`, and automatic 6 MB next-episode pre-buffering at 65% watch progress.

## 🎬 Jade & Ink Cinema Player
- **Frosted Obsidian Glass HUD (`JadeCinemaPill.kt`)**: Hairline jade (`#2DD4BF`) and imperial gold (`#E8C06A`) dock pills with spring-physics transitions and an animated pulsing **Live Telemetry Pill** showing real-time resolution & codec (`1080p · HEVC`), IDM connections, throughput, buffer ahead, and stalls killed.
- **In-Player Quality & Resolution Picker**: Switch stream variants and live HLS/DASH ABR resolution caps (`Auto ABR`, `1080p+ Hi-Fi`, `720p Smooth`, `480p Saver`, `360p Ultra-Lite`) mid-playback without reloading.
- **Hardware GPU Video Fidelity (`DonghuaFidelityEnhancer`)**: Media3 `1.5.1` OpenGL ES GPU shaders (`Original`, `Crisp 360p+`, `Cinema Vivid`) lift low-bitrate compression haze with zero CPU overhead.
- **Universal Per-Series Auto-Skip OP + Undo**: Tapping `SKIP OP` learns each series' exact intro window in local storage and automatically level-triggers across Episodes 2+, backed by a 4-second `UNDO SKIP` pill.
- **Automatic External Tracking (`WatchProgressTracker`)**: Crossing 85% completion automatically syncs once to connected **AniList, MyAnimeList, Kitsu, Bangumi, and Shikimori** accounts (with offline retry via `DelayedTrackingUpdateWorker`) and accurate non-double-counted watch duration.
- **Full Cinema Controls**: Netflix-style 5s Up Next card, Crunchyroll-style Cinema Settings (OP duration, live White/Xianxia Gold subtitles, subtitle scale, GPU fidelity), Sleep Timer with 5s audio fade-out, 200% `LoudnessEnhancer` audio boost, double-tap `±10s`, swipe brightness/volume, `2.0x` hold, persisted playback speed, PiP, and screen lock.

## 🧩 Dedicated `libVersion 2.0` Extension Ecosystem
XianStream isolates video plugins with `xianstream.extension` and `libVersion 2.0`, using `ExtensionInstaller.PRIVATE` by default for smooth installation on Huawei EMUI / HarmonyOS and Android 8–16 devices. Add the official repository under **Settings → Browse → Extension repos**:

```text
https://raw.githubusercontent.com/ZachDreamZ/xianstream-extensions/main/index.min.json
```

## 🛠️ Architecture & CI
| Component | Stack / Verification |
|---|---|
| **Playback & GPU Shaders** | AndroidX Media3 `1.5.1` (`exoplayer`, `hls`, `dash`, `ui`, `datasource-okhttp`, `effect`) |
| **DI & Persistence** | Metro DI, SQLDelight, ProtoBuf Backup/Restore round-trip verified |
| **Unit Tests (`XianStreamPlayerEngineTest`)** | JUnit 5 + Kotest covering timestamps, Auto-Skip OP, sleep fade, fidelity/quality caps, tracker sync, ETA, and ProtoBuf backup round-trips |
| **CI Workflows** | SHA-pinned Actions, deterministic `BUILD_TIME` cache, `Build XianStream APK` (~2m34s), `Build & Test` checks (~2m59s on push) |

## 📜 License
Licensed under the [Apache License 2.0](LICENSE).
