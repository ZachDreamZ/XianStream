<div align="center">

<img src="assets/banner-hero.svg" alt="XianStream — Lossless Donghua Streaming & Offline Player" width="100%" />

<br />
<br />

[![Build APK](https://img.shields.io/github/actions/workflow/status/ZachDreamZ/XianStream/build-xianstream-apk.yml?branch=main&style=for-the-badge&logo=githubactions&logoColor=5EE6B8&label=APK%20Build&color=0F6B50)](https://github.com/ZachDreamZ/XianStream/actions)
[![Latest Release](https://img.shields.io/github/v/release/ZachDreamZ/XianStream?include_prereleases&style=for-the-badge&color=E8C06A&labelColor=0D1214&label=Download%20APK)](https://github.com/ZachDreamZ/XianStream/releases)
[![Engine](https://img.shields.io/badge/Engine-IDM_v4_Hedged_16x-5EE6B8?style=for-the-badge&labelColor=0D1214)](#streaming-engine)
[![Player](https://img.shields.io/badge/Player-Media3_1.5.1_GPU_Fidelity-E8C06A?style=for-the-badge&labelColor=0D1214)](#player)
[![Extensions](https://img.shields.io/badge/Extensions-libVersion_2.0-5EE6B8?style=for-the-badge&labelColor=0D1214)](https://github.com/ZachDreamZ/xianstream-extensions)

<br />

Stream donghua and download episodes for offline viewing on Android. XianStream uses Media3 for playback and supports installable source extensions.

</div>

## First run

[Download APK](https://github.com/ZachDreamZ/XianStream/releases) · [Extensions](#extensions) · [Player](#player)

1. **Set up.** On an ARM64 Android device, install `XianStream-arm64-v8a-release.apk` from [Releases](https://github.com/ZachDreamZ/XianStream/releases). Add the [extension repository](#extensions) and install a source you trust.
2. **Try it.** Open an episode you have permission to watch. Start playback, pause, then download the episode. Once the download finishes, switch to airplane mode and play the saved copy.

## Streaming engine
- **AIMD Congestion-Aware Multi-Stream (`IdmMultiStreamDataSource`)**: Splits direct MP4/MKV/WebM streams across up to 16 parallel byte-range sockets, automatically caps to 3 sockets on ~1 Mbps links to prevent TCP thrashing, backs off cleanly on HTTP `429`/`503`, and recovers additively on fast Wi-Fi/5G.
- **Adaptive P90 Hedged Straggler-Killer (Streaming + Offline)**: Measures live EMA chunk latency and races a duplicate fetch on a fresh socket whenever any chunk stalls past `clamp(ema * 1.8, 650ms, 2800ms)` during playback, or `clamp(ema * 1.8, 700ms, 3000ms)` during offline downloads.
- **IDM v4 Offline Downloader (`IdmOfflineVideoDownloader`)**: Pre-allocated `FileChannel` `pwrite` resume checkpoints, parallel sidecar `.srt`/`.ass`/`.vtt` subtitle downloads, 256 KB buffered HLS-to-`.ts` lossless merging, and live ETA / peak-throughput telemetry.
- **Happy Eyeballs & Next-Episode Pre-Buffer (`VideoCacheManager`)**: OkHttp `fastFallback(true)`, persistent LRU `SimpleCache` (2 GB by default, configurable), and automatic 24 MiB next-episode pre-buffering at 65% watch progress.

## Player
- **Frosted Obsidian Glass HUD (`JadeCinemaPill.kt`)**: Hairline jade (`#2DD4BF`) and imperial gold (`#E8C06A`) dock pills with spring-physics transitions and an animated pulsing **Live Telemetry Pill** showing real-time resolution & codec (`1080p · HEVC`), IDM connections, throughput, buffer ahead, and stalls killed.
- **In-Player Quality & Resolution Picker**: Switch stream variants and live HLS/DASH ABR resolution caps (`Auto ABR`, `1080p+ Hi-Fi`, `720p Smooth`, `480p Saver`, `360p Ultra-Lite`) mid-playback without reloading.
- **Hardware GPU Video Fidelity (`DonghuaFidelityEnhancer`)**: Media3 `1.5.1` OpenGL ES GPU shaders (`Original`, `Crisp 360p+`, `Cinema Vivid`) lift low-bitrate compression haze with zero CPU overhead.
- **Universal Per-Series Auto-Skip OP + Undo**: Tapping `SKIP OP` learns each series' exact intro window in local storage and automatically level-triggers across Episodes 2+, backed by a 4-second `UNDO SKIP` pill.
- **Automatic External Tracking (`WatchProgressTracker`)**: Crossing 85% completion automatically syncs once to connected **AniList, MyAnimeList, Kitsu, Bangumi, and Shikimori** accounts (with offline retry via `DelayedTrackingUpdateWorker`) and accurate non-double-counted watch duration.
- **Full Cinema Controls**: Netflix-style 5s Up Next card, Crunchyroll-style Cinema Settings (OP duration, live White/Xianxia Gold subtitles, subtitle scale, GPU fidelity), Sleep Timer with 5s audio fade-out, 200% `LoudnessEnhancer` audio boost, double-tap `±10s`, swipe brightness/volume, `2.0x` hold, persisted playback speed, PiP, and screen lock.

## Extensions
XianStream loads video plugins that declare `xianstream.extension` and `libVersion 2.0`. The default installer is the standard Android **PackageInstaller**. On MIUI, the default is **Legacy**, because PackageInstaller sessions are unreliable there.

Huawei EMUI / HarmonyOS devices can fail to install extensions with PackageInstaller. To switch installers:

1. Open **More → Settings → Advanced**.
2. Under **Extensions**, open **Installer**.
3. Choose **Private** when that option is listed. Private installation stores the extension inside the app and does not use the system package installer.
4. Official release builds currently hide **Private**. On those builds, choose **Legacy** if PackageInstaller fails. Debug and nightly builds still list **Private**.

Add the official repository under **More → Settings → Browse → Extension stores**:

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
