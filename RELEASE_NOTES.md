# XianStream Release Notes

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
