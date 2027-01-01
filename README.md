<div align="center">

<img src="assets/player.webp" width="100%" alt="XianStream · Android Player" />

**Watch donghua on Android. Pick up where you left off, online or offline.**

[![Download APK](https://img.shields.io/badge/Download_APK-ARM64-E8C06A?style=flat-square&labelColor=0B1B1B)](https://github.com/ZachDreamZ/XianStream/releases)
[![Build](https://img.shields.io/github/actions/workflow/status/ZachDreamZ/XianStream/build-xianstream-apk.yml?branch=main&style=flat-square&label=Android&labelColor=0B1B1B&color=5EE6B8)](https://github.com/ZachDreamZ/XianStream/actions/workflows/build-xianstream-apk.yml)
[![Sources](https://img.shields.io/badge/Extensions-Browse_catalog-5EE6B8?style=flat-square&labelColor=0B1B1B)](https://github.com/ZachDreamZ/xianstream-extensions#catalog)

[Get started](#get-started) · [Player](#player) · [Offline viewing](#offline-viewing) · [Extensions](#extensions)

</div>

## Get started

1. On an ARM64 Android device, install **`XianStream-arm64-v8a-release.apk`** from [Releases](https://github.com/ZachDreamZ/XianStream/releases). Choose the release build, not the Dev app.
2. Open **Browse → Extensions** and install a donghua source. If the list is empty, [add the official catalog](#extensions).
3. Open a source, find a series and tap an episode to play. Return to **Home** to resume it later.

## Player

| When you want to… | Try this |
| :--- | :--- |
| Keep playback smooth | Leave quality on **Auto**, or choose an available resolution to limit data use. |
| Bring out fine details | Compare **Original** with a sharper picture preset in the player. |
| Skip a familiar opening | Tap **Skip OP** to teach the player the intro length for that series. Use **Undo** if it skips too far. |
| Watch another episode | Use **Up Next** near the credits, or dismiss it to stay on the current episode. |

## Offline viewing

Tap the download button beside an episode and choose from the qualities the source offers. **720p** and **1080p** only appear when the episode exposes those streams. Playback and download options can differ.

Before a trip, wait for the download to finish, switch to airplane mode and play the saved episode. If a quality is missing, check another available stream or update the source extension.

## Extensions

XianStream is a player. Each [source extension](https://github.com/ZachDreamZ/xianstream-extensions#catalog) connects it to a separate website. Only install extensions you trust and access content you have permission to use.

In **More → Settings → Browse → Extension stores**, add this URL:

```text
https://raw.githubusercontent.com/ZachDreamZ/xianstream-extensions/main/index.min.json
```

If the Android package installer fails on EMUI or HarmonyOS, open **More → Settings → Advanced → Extensions → Installer** and select **Private**. This stores extensions inside XianStream instead of installing them system-wide.

## Streaming engine

Media3 handles playback, HLS and DASH. Direct video files can use parallel range requests when the server supports them. The downloader saves checkpoints so interrupted transfers can resume without starting over.

For implementation details, see the [Android app](app/), [build workflows](.github/workflows/) and [extension compatibility guide](https://github.com/ZachDreamZ/xianstream-extensions/blob/main/COMPATIBILITY.md).

---

[Apache License 2.0](LICENSE) · [Report an issue](https://github.com/ZachDreamZ/XianStream/issues) · [Extension catalog](https://github.com/ZachDreamZ/xianstream-extensions)
