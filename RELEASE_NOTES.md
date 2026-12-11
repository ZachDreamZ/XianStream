# XianStream Release Notes

## v5.5.2 — Full-Sweep Reliability & Playback Bug-Fix Pass

### Fixed
- **Quality Switch Preserves Playback Position**: Switching stream sources in the Quality sheet or top bar now preserves `player.currentPosition` instead of resetting to the episode's initial resume timestamp, and episode-scoped states (`opSkippedForEpisode`, A-B loop, dropped frames, chapter markers) are keyed on `currentEpisode.id`.
- **SingleTask PiP / Background `onNewIntent` Support**: Tapping a different episode from the library while `DonghuaPlayerActivity` is alive in Picture-in-Picture now loads the new episode cleanly via `onNewIntent()` and `ViewModel.loadByIds()`.
- **Offline Download Service & Cancellation Hardening**: Guarded `OfflineDownloadService.onStartCommand()` with a single `collectorJob` to eliminate duplicate notification collectors, and made `IdmOfflineVideoDownloader.downloadSingleStream()` cooperatively cancellable so Pause/Delete immediately aborts the HTTP call and cleans up `.part` files.
- **Episode Switch Race & Progress Persistence**: Cancelled stale in-flight `loadEpisode()` coroutines on rapid Prev/Next/Drawer taps and wrapped `saveWatchProgress()` DB + tracker sync writes in `NonCancellable` so rapid exits never drop progress.
- **Non-IDM Fallback Headers & IDM Hedge Resilience**: Propagated `headersProvider` (`Referer`, `Cookie`, `Authorization`) into the fallback `OkHttpDataSource` when IDM Turbo is off, failed fast on closed-scope chunk launches in `IdmMultiStreamDataSource`, and cancelled losing primary workers when a hedged fetch wins.
- **HUD & Shader Polish**: Eliminated double GPU shader rebuilds on startup/tap, blocked background double-tap/drag gestures while modal sheets are open, synchronized `StreamQualityMode` ↔ `ResolutionCap` badges, prevented A-B Loop / Undo Skip pill overlap, wired embedded `edStartMs` chapter markers into Skip ED, fixed `CustomM3uDonghuaSource` series details & `SelfHostedDonghuaSource` pagination, and locked all telemetry/capture formatters to `Locale.US`.

---

## v5.5.1 — Manifest Security Hardening

### Changed
- **Cleaner AndroidManifest for Security Scanners**: Scoped `WRITE_EXTERNAL_STORAGE` to `maxSdkVersion="29"`, removed legacy `requestLegacyExternalStorage`/`preserveLegacyExternalStorage` flags, removed the unused protected permission `READ_APP_SPECIFIC_LOCALES`, stripped the exported `ShizukuProvider` (`INTERACT_ACROSS_USERS_FULL`) from the merged manifest, and re-enabled default Android WebView Safe Browsing.

---

## v5.5 — Custom Nano Banana 3 Jade & Gold Icon Pack

### Added
- **21 Bespoke Jade & Gold Glass Icons (`XianStreamIcons.kt`)**: Generated custom dark-mode transparent WebP icons in XianStream's frosted Jade-Emerald (`#5EEAD4`) & burnished Gold (`#E8C06A`) aesthetic, decoded once and cached in memory (`XianStreamIconCache`) with zero runtime bloat (45.1 KB total).
- **Rich Icon Gesture Banner (`GestureToast`)**: Upgraded the player gesture feedback pill to render custom `XianStreamIcon` badges for brightness, volume/200% boost, thermal CAS guard, auto-skip OP, sleep timer, ±10s/±1f seek, A-B loop, and frame capture.

### Changed
- **Zero-Emoji Player HUD & Cinema Sheets**: Replaced every system emoji across `DonghuaPlayerControlsOverlay`, `DonghuaPlayerSheets`, `JadeCinemaPill`, `DonghuaPlayerActivity`, and `SettingsReaderScreen` (Play, Pause, Prev, Next, Rewind, Forward, Bolt, Brightness, Volume, Lock, Unlock, Episodes, Download, Sparkle, Headphones, Loop, Camera, Stats, Moon, Thermal, and Clipboard).

---

## v5.4.2 — Donghua Terminology Cleanup

### Changed
- **Full Donghua & Episode Localization**: Replaced all remaining user-facing Mihon manga/chapter/reading strings across `strings.xml` and `plurals.xml` (`Missing %1$s episode(s)`, `Ep. %1$s - %2$s`, `Nothing watched recently`, `Airing finished`, `Studio`/`Creator`, `Watchlist`, `Watched`).

---

## v5.4.1 — Device QA Fixes (Cinema Sheet & Up Next)

### Fixed
- **Cinema Settings & Quality Sheet Seekbar Collision**: Moved `PlayerControlsOverlay` below all modal sheets in Z-order, hid the seekbar/HUD while Cinema Settings or Quality sheets are open, and added `verticalScroll` + system bar insets so the bottom row (`🔁 A-B`, `📸 Frame`, `📊 Stats`) is always tappable on compact landscape screens.
- **Up Next Same-Series Guard**: Hardened `DonghuaPlayerViewModel` episode list loading and `playEpisodeByOffset` to strictly filter and advance only within `chapter.mangaId == donghua.id`.
- **Fidelity Preset & Thermal Guard Alignment**: Unified `onSelectFidelity` with `ThermalCasGuard.resolveEffectivePreset` so manual preset changes respect thermal/battery-saver caps without conflicting shader resets.

---

## v5.4 — Performance, MediaSession & Release Hardening

### Added
- **Native Android `MediaSession` (`PlayerMediaSessionController`)**: Lock-screen playback controls, Bluetooth AVRCP play/pause/rewind/fast-forward/seek buttons, and smoother Picture-in-Picture handoffs with zero extra library bloat.
- **Thermal & Battery-Saver CAS Guard (`ThermalCasGuard`)**: Monitors Android 10+ thermal status and Battery Saver mode to automatically step down or bypass the 5-tap GLSL CAS sharpening shader when the device gets warm, preventing mid-episode frame drops.
- **Fail-Closed Release Signing Guard (`verifyReleaseSigning`)**: Verifies the pinned persistent release keystore SHA-256 (`2816e62f...4d26`) before packaging any CI release APK so in-place updates never break.

### Improved
- **Hybrid Seek Precision (`VideoOptimizationEngine.seekExact`)**: Timeline scrubbing and ±10s skips stay instant via `SeekParameters.CLOSEST_SYNC`, while `-1f`/`+1f` Frame Step and A-B Scene Loop dynamically queue `SeekParameters.EXACT` for true frame-accurate seeking.
- **Hardware-First Decoding**: Switched `DefaultRenderersFactory` to `EXTENSION_RENDERER_MODE_ON` so hardware `MediaCodec` decoders are prioritized ahead of software extensions, reducing CPU load, heat, and battery drain.
- **Standard Public Extension Protocol**: Defaulted extension installation to Android `PackageInstaller` (`LEGACY` fallback on MIUI) with least-privilege `<queries>` visibility for all 8 signed XianStream extensions.
- **Faster CI Builds**: Cut release APK build time by ~44% via fast R8 tree-shaking, 8 GB ParallelGC Gradle daemon, 4-worker R8, variant pruning, scoped JitPack repo, and parallel JUnit 5 forks.

---

## v5.3 — Cinema Lab & Modular Player Refactor
- **Cinema Audio DSP (`CinemaAudioEngine`)**: 4 native `Equalizer` + `LoudnessEnhancer` presets (`Standard`, `Voice`, `Night`, `Epic OST`).
- **A-B Scene Loop & Frame Step (`PlaybackLoopController`)**: Repeat any scene segment with auto-swap and step `-1f`/`+1f` while paused.
- **HUD-Free Frame Capture (`FrameCaptureHelper`)**: Clean `PixelCopy` PNG screenshots saved to `Pictures/XianStream`.
- **Interactive Telemetry Pro (`StreamDiagnosticsHelper`)**: Tap the live Jade telemetry pill for codec, resolution, FPS, bitrate, dropped frames, and 1-tap clipboard diagnostics.

## v5.2 — Release Build & Migration Hardening
- Fixed Android 11+ packaged extension visibility via least-privilege `<queries>` (without `QUERY_ALL_PACKAGES`).
- Preserved `eu.kanade.tachiyomi.source.**` and `**$DefaultImpls` under R8 shrinking for `ConfigurableSource` extensions.
- Aligned release `versionName` (`0.21.3.<count>`) with GitHub Release tags to eliminate false update prompts.
