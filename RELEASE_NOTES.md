# XianStream Release Notes

## v5.4 — Performance, MediaSession & Release Hardening

### Added
- **Media3 `MediaSession` (`PlayerMediaSessionController`)**: Native lock-screen playback controls, Bluetooth AVRCP play/pause/skip buttons, and smoother Picture-in-Picture handoffs.
- **Thermal & Battery-Saver CAS Guard (`ThermalCasGuard`)**: Monitors Android 10+ thermal status and Battery Saver mode to automatically step down or bypass the 5-tap GLSL CAS sharpening shader when the device gets warm, preventing mid-episode frame drops.
- **Fail-Closed Release Signing Guard (`verifyReleaseSigning`)**: Verifies the pinned persistent release keystore SHA-256 (`2816e62f...4d26`) before packaging any CI release APK so in-place updates never break.

### Improved
- **Hybrid Seek Precision (`VideoOptimizationEngine.seekExact`)**: Timeline scrubbing and ±10s skips stay instant via `SeekParameters.CLOSEST_SYNC`, while `-1f`/`+1f` Frame Step and A-B Scene Loop dynamically queue `SeekParameters.EXACT` for true frame-accurate seeking.
- **Hardware-First Decoding & Dynamic Scheduling**: Switched `DefaultRenderersFactory` to `EXTENSION_RENDERER_MODE_ON` (preferring hardware `MediaCodec` before software fallback) and enabled Media3 dynamic playback scheduling (`experimentalSetDynamicSchedulingEnabled`) to reduce CPU wakeups, heat, and battery drain.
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
