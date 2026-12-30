# XianStream — Engineering Handoff Document

> **Base Repository**: Converted from `mihonapp/mihon` (commit `f7f2945`)
> **App Name**: **XianStream** (`applicationId = "app.xianstream"`)
> **Purpose**: Donghua Android video streaming and offline episode downloads, powered by AndroidX Media3 (ExoPlayer).

---

## 1. How to build

- **JDK**: 21 (see `.github/.java-version`). The Gradle wrapper is committed.
- **Android SDK**: compile SDK 37.2, target SDK 36, min SDK 26, NDK 29.0.14206865.
- **Local debug APK**: `./setup-and-build.sh` (Linux/macOS) or `setup-and-build.bat` (Windows). These detect the SDK, write `local.properties`, run `./gradlew :app:assembleDebug`, and copy `XianStream-debug.apk` to the repo root.
- **Checks**: `./gradlew check`. CI also runs `spotlessCheck`, `verifySqlDelightMigration`, `testDebugUnitTest`, and `:app:lintDebug`.
- **Release APKs**: pushing to `main` runs `.github/workflows/build-xianstream-apk.yml`, which publishes a signed arm64-v8a GitHub release. Do not push directly to `main`.

Google AI Studio cannot compile this Android project.

---

## 2. Architecture and file map

### Branding, theme and copy
| File | Role |
| :--- | :--- |
| `app/build.gradle.kts` | `applicationId = "app.xianstream"`, Media3 dependencies, version name from the commit count. `versionCode` is currently fixed at 40. |
| `gradle/libs.versions.toml` | Media3 `1.5.1` and the rest of the library catalog. |
| `app/src/main/AndroidManifest.xml` | Registers `DonghuaPlayerActivity` and keeps `ReaderActivity` as a redirect into the player. |
| `i18n/src/commonMain/moko-resources/base/strings.xml` | User-facing copy (`Donghua`, `Episode`, `Player`). |

### Video player and streaming engine (`app/src/main/java/eu/kanade/tachiyomi/ui/player/`)
| File | Responsibility |
| :--- | :--- |
| `DonghuaPlayerActivity.kt` | Fullscreen player activity: gestures, telemetry HUD, offline save, skip OP, PiP, and screen lock. |
| `DonghuaPlayerViewModel.kt` | Loads the series and episode list, prefers a local offline copy, caches resolved URLs, stores watch progress in `lastPageRead` (seconds), marks episodes watched at 85%, and starts 24 MiB next-episode pre-buffering at 65%. |
| `engine/IdmMultiStreamDataSource.kt` | Media3 `DataSource` for direct files. Uses 2–16 parallel byte-range sockets, AIMD backoff on HTTP 429/503, and an adaptive hedge delay of `clamp(ema * 1.8, 650ms, 2800ms)`. |
| `engine/HlsSegmentPrefetcher.kt` | Prefetches upcoming HLS segments into `SimpleCache`. |
| `engine/VideoCacheManager.kt` | Dedicated OkHttp pool, persistent LRU `SimpleCache`, and next-episode pre-buffering. Default cache size is 2 GB. |
| `engine/VideoOptimizationEngine.kt` | Builds the tuned ExoPlayer instance. |
| `engine/IdmOfflineVideoDownloader.kt` | Parallel offline downloader with resume checkpoints, sidecar subtitles, and a hedge delay of `clamp(ema * 1.8, 700ms, 3000ms)`. |
| `engine/ConnectionPreWarmer.kt` | DNS/TLS pre-warm and in-memory episode URL cache. |
| `engine/VideoOptimizationPreferences.kt` | Persistent player, cache, and download settings. |

### Sources, extensions and leftover Mihon pieces
| File | Responsibility |
| :--- | :--- |
| `source-api/.../model/Video.kt` and `VideoSource.kt` | Extension runtime contract. Do not change this without a coordinated extension release. |
| `source-local/` | Local video files and sidecar subtitles. |
| `app/.../source/donghua/` | Built-in Jellyfin/Emby, M3U, and LAN discovery sources. |
| `app/.../extension/util/ExtensionInstaller.kt` | PackageInstaller, Legacy, Private, and Shizuku install paths. Default is PackageInstaller, or Legacy on MIUI. Private is available in release builds. |
| `app/.../ui/reader/ReaderActivity.kt` | Compatibility entry point. `newIntent()` and `onCreate()` open `DonghuaPlayerActivity`. |
| `app/.../presentation/more/settings/screen/SettingsReaderScreen.kt` | Player settings, including one-tap auto-setup. |
| `app/src/main/java/mihon/app/di/AppGraph.kt` | Metro DI graph. |

The database, backup format, and many preference keys still use Mihon manga/chapter names. Keep those names unless a migration is intentional.

---

## 3. Current verification status

- GitHub Actions **Build & Test** runs formatting, SQLDelight migration verification, debug unit tests, and Android lint.
- GitHub Actions **Build XianStream APK** builds the signed release after CI on `main`.
- Local verification for a change is `./gradlew check` plus `:app:assembleDebug`.

---

## 4. Recommended first steps

1. Build a debug APK and install it on an ARM64 device or emulator.
2. Add `https://raw.githubusercontent.com/ZachDreamZ/xianstream-extensions/main/index.min.json` under **Settings → Browse → Extension stores**.
3. Play a local episode from the Local source, then try an installed extension source.
4. Open **Settings → Player** to review IDM, cache, and buffer options.
