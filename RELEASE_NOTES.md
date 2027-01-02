# XianStream Release Notes

## 1-tap in-app feedback, opt-in health counters & autonomous improvement loop

- Added a 1-tap **Send feedback** dialog under **More**, **Settings → Security & privacy**, and the player's **Video unavailable** screen so broken sources, playback errors, or feature ideas can be reported in seconds with automatic URL/IP scrubbing.
- Added an **opt-in (OFF by default)** anonymous health-counter toggle under **Settings → Security & privacy** and Step 5 of the Setup Wizard. It stays disabled by default, automatically pauses in Incognito mode, and never records series titles, episode names, watch history, URLs, or personal identifiers.
- Connected XianStream's release pipeline and scheduled self-improvement harness to a dedicated privacy-first edge collector (`Cloudflare Workers + D1`) with strict Before → After build quality gates.

---

## Redesigned 5-step Setup Wizard with 1-tap donghua sources

- Replaced the old blank onboarding with a guided 5-step Setup Wizard (**Welcome → Sources → Storage → Experience → Ready**) so new users land directly into live donghua instead of an empty screen.
- Added 1-tap Official XianStream Catalog setup with Instant In-App (**Private**) extension installation by default — no Android "Install unknown apps" prompts or per-APK popups, with full cryptographic signature verification.
- Automatically detects pre-installed extensions and verifies them when the official catalog is connected, with live per-source progress, retry, and custom catalog URL support.
- Made storage folder selection non-blocking (offline donghua downloads work out of the box), added live theme + playback toggles (Nexus Recovery, Auto-Play Next, Turbo Stream, Wi-Fi Only Downloads), and added **Run Setup Wizard** shortcuts on empty Home and Browse screens.

---

## Complete removal of dormant telemetry & Firebase scaffolding

- Removed the unused upstream `:telemetry` module, `app/google-services.json`, Firebase/Crashlytics Gradle plugins and library entries, `PrivacyPreferences`, and all dead telemetry UI/DI hooks so the repository and release builds contain zero telemetry scaffolding.
- Retained `android.webkit.WebView.MetricsOptOut = true` and the local on-device player diagnostics HUD.

---

## English subtitle default & readable track labels

- Episodes with multiple subtitle tracks now default to English (preferring human English over auto-generated English) instead of defaulting to the first listed foreign language.
- Episodes with burned-in English hardsubs no longer auto-enable non-English scraped tracks such as Vietnamese, French, or Indonesian unless you pick them manually.
- Fixed blank subtitle pills in **Quality & 60 FPS → Subtitles** by normalizing localized language names, collapsing duplicate HLS/external tracks, and storing clean language tags on downloaded offline sidecars.

---

## Episode list readability

- Episode numbers now appear first when a title repeats the series name. Long titles wrap instead of getting cut off.

## Older episodes and unavailable videos

- The player now explains when a link is missing, removed, blocked, or slow to respond. You can retry or look for another source when available.
- Playback can refresh an expired link and try backup sources while keeping your position and preferring the same quality. You can turn off automatic recovery in player settings.
- Manual downloads can try alternate sources without silently changing the quality you selected.
- Update your donghua extensions too. The latest versions skip known deleted videos and keep backup links for older episodes.

---

## More reliable offline downloads

- Anime4i, DonghuaKai, and DonghuaStream downloads can now reuse completed segments when Dailymotion refreshes its links for the same episode and quality.
- If a segment fails repeatedly, the app refreshes the playlist once and retries missing segments. It stops if the stream has changed rather than mixing different versions.
- Concurrent downloads share a connection limit so slower networks have fewer simultaneous requests to handle.

---

## Faster playback start, skip-marker fixes, and cleanup

- Online videos start sooner by streaming initial bytes straight to the player, keeping read-ahead downloads from competing with startup, recovering from stalled or dropped connections, and canceling unused connections on seek or close.
- HLS streams wait until playback is ready before prefetching upcoming segments, and resume prefetching from your current playback position instead of restarting from the beginning.
- Broken intro and ending chapter timestamps are ignored, so playback no longer skips the wrong scene or jumps ahead incorrectly.
- The README now matches the default extension installer. Release builds can switch to the Private installer, including on Huawei devices.
- Unused manga reader screens were removed. Episodes still open in the player.

This release retains the existing app package and release signing certificate for in-app updates.

---

## Safer offline downloads & accessible player controls

- Offline video downloads and automatic episode preparation respect the Wi-Fi-only preference, pause safely on low storage, and retain valid download progress when transfers can resume.
- Player controls have clearer TalkBack labels, larger touch targets, optional system caption styles, and reduced-motion support.
- Copied diagnostic reports include bounded recent playback failures and recovery events without stream URLs or credentials.
- Explicit Media3 API opt-ins and full Android debug lint verification improve maintenance reliability.

This release retains the existing app package and release signing certificate for in-app updates.

---

## v6.4 — Native Donghua Trackers, AniSkip v2, Offline Vault & Styled ASS Subtitles

### Added & Fixed
- **Native Donghua Tracking (AniList, MyAnimeList, Bangumi)**: Switched AniList GraphQL queries to `type: ANIME` (`episodes` + `anilist.co/anime/...` + `Donghua` format label), MyAnimeList to `/anime`, `/users/@me/animelist`, `num_episodes`, `num_watched_episodes`, `watching`/`plan_to_watch`, and studio metadata, and Bangumi search to `type = 2` (Anime / 动画) without manga-only platform filtering so Chinese donghua sync accurately.
- **AniSkip v2 Community OP/ED Auto-Skip (`AniSkipClient`)**: Automatically fetches and caches crowdsourced OP/ED skip intervals from `api.aniskip.com` for MAL-tracked series, feeding exact timestamps into Auto-Skip OP and Jade/Gold seekbar shading right from Episode 1.
- **Offline Vault & Export to `Movies/XianStream` (`OfflineVideoExporter`, `DownloadQueueScreen`)**: Upgraded the Downloads screen with an **Offline Vault** showing total saved storage, 1-tap **Play Offline**, 1-tap **Export MP4** to public `Movies/XianStream/<Series>/` via MediaStore (zero extra permissions on Android 10+), and 1-tap **Delete**.
- **Pure-Kotlin Styled ASS/SSA Subtitle Engine (`AssSubtitleParser`)**: Parses `[Script Info]` (`PlayResX`/`PlayResY`), `[V4+ Styles]` (BGR colors, bold/italic, 9-point alignment), and `[Events]` (`\an1..9`, `\pos(x,y)`, `\c`/`\1c`, `\i1`, `\b1`, `\N`) while stripping vector-drawing/karaoke tags—rendering styled signs and dialogue crisply in both external `+ Load Sub` and `+ Dual Sub` modes.

---

## v6.3.2 — Unified Offline Video Downloader Fix (Detail Screen + IDM/HLS Engine)

### Fixed
- **Donghua Detail Screen & Updates Download Routing (`Downloader`, `DownloadManager`, `MangaViewModel`)**: Routed `VideoSource` episode downloads through `IdmOfflineVideoDownloader` instead of Mihon's manga image/CBZ pipeline (which previously spun, downloaded the video URL as an image, and failed with `Not a valid image`). Synced offline download checkmarks, live 0–100% progress, and deletion between the Detail Screen, Download Queue, and Player.
- **Opaque HLS Proxy URL Detection (`OfflineDownloadHelpers.isHlsPlaylist`)**: Added 512-byte stream probing (`Content-Type` + `#EXTM3U` magic bytes) so HLS playlists without `.m3u8` in the URL are downloaded via the HLS engine instead of being saved as a 2 KB text file named `episode.mp4`.
- **AES-128 Encrypted HLS & fMP4 (`#EXT-X-MAP`) Support**: Added full `AES-128-CBC` segment decryption (both explicit hex `IV=0x...` and RFC 8216 `#EXT-X-MEDIA-SEQUENCE` IVs) and `#EXT-X-MAP` init segment prepending (`episode.mp4`), with atomic `.part` → final file rename so interrupted merges never leave corrupt files.
- **Strict Media Integrity & Truncated-Chunk Guards**: Rejected HTML/Cloudflare block pages, JSON errors, 0-byte/tiny `<4 KB` files, and truncated HTTP 206 chunks (automatically falling back to single-stream download or alternate mirrors when a host fails).
- **Live Player Download Feedback**: Added `Queued...` and `Retry DL` states in the player top bar plus instant toast banners when an offline download completes or fails with a specific reason.

---

## v6.3.1 — Empirical Player Stability & Bug-Fix Sweep

### Fixed
- **Crash Fix — Main-Thread ExoPlayer Reconnect Guard**: Dispatched `ConnectivityManager.NetworkCallback.onAvailable` onto `runOnUiThread` with an active-player guard so `player.isPlaying` is never accessed from Android's background `ConnectivityThread`.
- **Crash Fix — Compose Recycled Bitmap Guard**: Removed manual `.recycle()` calls on Compose-observed `scrubPreviewBitmap` to eliminate `Canvas: trying to use a recycled bitmap` crashes during fast scrubbing or activity disposal.
- **Quality & 60 FPS Override Conflict (`TrackSelectorHelper.pickAutoHfrTrack`)**: Stopped `applyFpsPreference` from overwriting manual video track selections or exceeding an active `ResolutionCap` whenever `onTracksChanged` fires.
- **Mid-Scrub Controls Auto-Hide Lock**: Prevented controls from auto-hiding while `isScrubbing` is active, and added safety resets when controls hide or episodes change so the seekbar can never freeze permanently.
- **Seekbar Snap-Back Flicker**: Updated `currentPositionMs` synchronously alongside `player.seekTo(...)` on scrub release, double-tap seek, ±10s buttons, and Skip OP.
- **Gapless Next-Episode `mediaId` & Mirror Preservation**: Unified `PlaybackResilienceController.buildMediaId(...)` across active playback and preloaded next-episode queueing (including `subtitleOffsetMs`) and preserved the full `preloadedNextVideos` mirror list on gapless transitions.
- **Pinch-to-Zoom vs. Drag Gesture Conflict**: Added a multi-touch guard (`isMultiTouchPinchingRef`) so two-finger pinch-to-fill/fit never triggers accidental seek, brightness, or volume drags.
- **Startup GPU Shader Reset**: Aligned initial `lastAppliedEffectKey` with `ORIGINAL:STANDARD` to avoid a redundant `setVideoEffects(emptyList())` reset on every launch.
- **Dual-Subtitle Top HUD Clearance**: Shifted dual-language secondary subtitle top padding dynamically when controls or gesture banners are visible.
- **Android 14+ Receiver Compliance**: Registered `ACTION_AUDIO_BECOMING_NOISY` via `ContextCompat.registerReceiver(..., ContextCompat.RECEIVER_NOT_EXPORTED)`.
- **Episode-Switch State Reset & Streaming Guards**: Reset duration/position/scrub state cleanly on episode changes, closed stale `opened` transfer state on `IdmMultiStreamDataSource` re-open, and guarded `Range` header overwrite in `VideoCacheManager.prebufferNextEpisode`.

---

## v6.3 — Smart Cinema Intelligence & Seamless Binge

### Added
- **Real-Time Cinema Color Studio (`CinemaColorEffect`)**: Added single-pass OpenGL ES color grading presets (`Standard`, `Xianxia Vivid`, `OLED Deep`, `Shadow Lift`) with luma-masked shadow lift for dark 3D donghua fights, chained seamlessly with `DeBand` + `CAS` and protected by `ThermalCasGuard`.
- **Dual-Language Subtitles (`DualSubtitleController`)**: Added simultaneous secondary `.srt`/`.vtt` subtitle loading (`+ Dual Sub` in Cinema Settings) with live `O(log N)` cue syncing and `subtitleOffsetMs` alignment.
- **Custom Per-Series OP/ED Marker Editor**: Added 1-tap `OP Start`, `OP End`, `ED Start`, and `Clear` controls in Cinema Settings persisted in `SeriesWatchProfileStore`, driving exact Jade OP / Gold ED seekbar shading and frame-accurate auto-skip per series.
- **Resilient Playback Guards (`PlaybackResilienceController`)**: Added automatic stream reconnect when network drops and recovers, instant pause on Bluetooth/headphone disconnect (`ACTION_AUDIO_BECOMING_NOISY`), and a toggleable **Background Audio-Only Mode** (`Bg Audio: ON / OFF`).
- **Watch Stats & Cultivation Realm Dashboard (`WatchStatsStore`)**: Added an Obsidian & Jade Cultivation Realm progression strip in the Library Home Hub tracking total watch hours, completed episodes, and daily binge streaks (*Qi Condensation → Immortal Ascension*).

---

## v6.2 — Auto-Failover, Precision Sync Studio, De-Band Shader & Series Profiles

### Added
- **Auto-Failover Mirror Switching (`MirrorFailoverController`)**: Automatically hot-swaps to the next healthy server mirror at the exact current timestamp when an online stream throws a network/HTTP error or stalls buffering for >8 seconds, prioritizing the highest-resolution remaining mirror.
- **Bluetooth Audio Sync & Subtitle Timing Studio (`SyncOffsetController`)**: Added real-time `±500 ms` Bluetooth lip-sync adjustment (`25 ms` steps via Media3 `ForwardingAudioSink`), `±5.0 s` live SRT/VTT subtitle timing offset (`100 ms` steps), and a **`+ Load Sub`** picker for external `.srt`/`.ass`/`.vtt` files inside Cinema Settings.
- **De-Banding & Dark-Scene Denoise GLSL Shader (`DebandDenoiseEffect`)**: Added a 4-tap edge-preserving OpenGL ES de-banding pass (`DeBand` preset + light pass in `Crisp`/`Vivid`, guarded by `ThermalCasGuard`) to clean up dark-scene macroblocking and gradient banding while preserving sharp lineart.
- **Visual OP/ED Seekbar Shading & Online Scrub Previews**: Shaded detected/learned OP (Jade) and ED (Gold) ranges directly on the timeline scrubber, added chapter/bookmark labels (`Opening (OP)`, `Ending (ED)`, bookmark title) to the scrub preview card, and enabled online keyframe thumbnails for direct MP4/MKV/WebM streams.
- **Per-Series Watch Profiles (`SeriesWatchProfileStore`)**: Automatically remembers preferred quality mirror, playback speed, skip-OP duration, and subtitle sync offset independently for each donghua series.

---

## v6.1.1 — Quality Picker Fix & 60 FPS Smooth Cinema Engine

### Fixed
- **Quality Picker Z-Order, Touch Target & Live Track Switching**: Moved the floating Jade Quick-Control Dock above the controls overlay, cleared the top-bar status strip overlap, wired the top-bar `Quality` button directly into the unified **Quality & 60 FPS** sheet, and removed the 4-item truncation limit with horizontally scrollable rows.
- **Direct HLS/DASH Video Track Override + Multi-Source Matching**: Listed every real adaptive video track (`1080p 60fps`, `1080p`, `720p`, `480p`, `360p`) with instant `TrackSelectionOverride` switching, raised bitrate caps so 60fps streams aren't rejected, refreshed badges live via `onTracksChanged`, and auto-matched multi-URL extension `Video` sources when picking a resolution cap.

### Added
- **60 FPS Priority & Display Refresh Rate Lock (`FpsPreferenceMode`)**: Added `Auto FPS`, `60 FPS`, and `Max Hz` modes inside the Quality & 60 FPS sheet (defaulting to `60 FPS`), prioritizing 60fps tracks/sources, locking the Activity window to 60Hz (or 120Hz/Max Hz on high-refresh panels), and showing live FPS in the video badge (`1080p · 60fps · HEVC`).

---

## v6.1 — Flagship Gesture & Cinema Immersion Suite

### Added
- **Unified Axis-Locked Swipe-to-Scrub**: Swipe horizontally anywhere on the video to scrub smoothly with a live Obsidian & Jade time/delta HUD (`04:12 / 24:00 · +0:35`) without interfering with left-side brightness or right-side volume drags.
- **Two-Finger Pinch-to-Zoom**: Pinch out anywhere on the video to snap to **Fill Screen (Crop)** and pinch in to return to **Fit Screen**, with tactile haptic feedback.
- **Accumulating Double-Tap Seek**: Rapid double-taps on the left/right side stack cleanly (`+10s → +20s → +30s`) with haptic ticks.
- **Dual-Side Long-Press Hold Speed**: Long-press the **right half** for `2.0x Hold` fast-forward or the **left half** for **`0.5x Slow-Mo`** to admire 3D donghua fight choreography in slow motion.
- **Live Cinema Status Strip**: Displays current clock, battery percentage, and speed-adjusted episode finish time (`21:18 · 84% · Ends 21:37`) right in the top HUD.
- **Eye-Care Warm Amber Filter (`WarmFilterPreset`) & Timeline Bookmark Dots**: Added a 3-level late-night warm eye-care tint (`OFF / Warm / Deep Amber`) in Cinema Settings and golden Scene Bookmark markers directly on the video scrubber bar.

### Improved
- **Unobtrusive Playback (Skip OP & Screen Lock)**: Removed the persistent floating `SKIP OP` pill over the video (manual Skip OP remains neatly tucked inside the bottom controls bar), and added **5-second auto-hide** to the Screen Lock pill (hides 5s after locking whether playing or paused, reappears on tap, and auto-hides again after 5s).

---

## v6.0 — Flagship Donghua Cinema Suite

### Added
- **Flagship Home Hub (`DonghuaHomeHub` & `DonghuaScheduleHelper`)**: Added a **"Continue Watching" Hero Rail** at the top of the Library with live episode progress bars and 1-tap direct-to-player resume, plus a toggleable Mon–Sun **Weekly Donghua Airing Calendar** grouping ongoing library series by release day.
- **Gapless Next-Episode Binge Engine**: Preloads and appends the next episode directly into ExoPlayer's `MediaItem` playlist at 65% playback for <150 ms zero-reload transitions when tapping Skip ED / Next Episode or finishing an episode.
- **Donghua Subtitle Studio & Night Dimmer**: Added configurable subtitle edge styles (`Outline`, `Shadow`, `Clean`), vertical subtitle height positioning (`5%–20%`), and a 4-level **Night Brightness Dimmer** scrim (`OFF / 25% / 45% / 65%`) below Android's 5% hardware brightness floor.
- **Smart Offline Binge Queue & Auto-Management**: Added **Auto-Download Next N Unwatched Episodes** (with Wi-Fi-only guard), **Auto-Delete Watched Offline Episodes** at 85% completion, a 1-tap **"Queue +3 Offline"** + storage meter bar in the Episode Drawer, and full controls in Settings.
- **Pro Player Scrub Preview & Scene Bookmarks (`SceneBookmarkStore`)**: Added a floating Obsidian & Jade scrub preview card (with real local frame thumbnails for offline episodes + exact seek delta) and persistent 1-tap **Scene Bookmarks** per episode accessible from the Episode Drawer.
- **Header-Injecting LAN Cast Proxy (`LocalCastProxyServer`)**: Built a lightweight local HTTP/1.1 Range streaming proxy that injects extension `Referer`/`Cookie`/`User-Agent` headers (and serves offline files) so Smart TVs, DLNA renderers, and external players stream without 403 errors.

---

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
