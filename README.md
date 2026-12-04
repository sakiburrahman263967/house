# My Movie House

[![Android CI/CD](https://github.com/sakiburrahman263967/MY-MOVIE-HOUSE/actions/workflows/android.yml/badge.svg)](https://github.com/sakiburrahman263967/MY-MOVIE-HOUSE/actions/workflows/android.yml)
![Kotlin](https://img.shields.io/badge/Kotlin-1.9.22-7F52FF?logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-BOM%202024.02-4285F4?logo=jetpackcompose&logoColor=white)
![minSdk](https://img.shields.io/badge/minSdk-26%20(Android%208.0%2B)-3DDC84?logo=android&logoColor=white)
![License](https://img.shields.io/badge/License-See%20Notice-lightgrey)

Standalone native Kotlin & Jetpack Compose Stremio-compatible media hub and downloader for Android—built for fast streaming, multi-connection downloads, and offline playback with a Liquid Glass spatial UI.

---

## Features

- 🧩 **Stremio-Compatible Addon Manager** — Install addons by manifest URL, toggle individual catalogs, reorder rows, and bulk-import addon lists.
- 🏠 **Unified Home Rows** — Dynamic catalog shelves populated directly from your enabled addons and configured sources.
- 🗂️ **Consolidated Resources Box** — Unified per-title stream list grouped by addon with quality, language, and size filters plus per-addon retry.
- 🎬 **PotPlayer-Style Dual-Engine Player** — Powered by **AndroidX Media3 (ExoPlayer)** and **LibVLC**, featuring video filters, audio modes, quick-switch side panel, and subtitle support.
- 🎞️ **Auto Trailer Backdrop** — Automatic inline trailer playback on title detail pages with mute toggle and fallback handling.
- 📺 **Clean Seasons & Episodes Flow** — On-demand season/episode loading (Specials sorted last) so streams are only fetched when you select an episode, plus season batch downloads.
- ⚡ **Segmented Resumable Downloads** — Multi-connection HTTP Range downloader with smart auto-pick size targets and `Hindi` / `English` / `Both` audio preferences.
- 📶 **Wi-Fi + Mobile Data Boost** — Opt-in dual-network aggregation (OFF by default with data-usage warning), per-host **BDIX / Wi-Fi-Only** pinning, and automatic cellular-failure fallback.
- 📂 **Offline Playback** — Dedicated Downloads library to pause, resume, inspect per-network speeds, and play completed files offline.
- 🔞 **Gated 18+ Section** — Adult catalogs remain separated behind a one-time age confirmation prompt.

---

## Screenshots

> Add your device captures under `docs/screenshots/` using the filenames below to render them automatically.

| Home | Detail & Resources | Player | Downloads |
| :---: | :---: | :---: | :---: |
| ![Home](docs/screenshots/home.png) | ![Detail](docs/screenshots/detail.png) | ![Player](docs/screenshots/player.png) | ![Downloads](docs/screenshots/downloads.png) |

```text
docs/screenshots/
├── home.png
├── detail.png
├── player.png
└── downloads.png
```

---

## How It Works

```mermaid
flowchart LR
    App["My Movie House (Android App)"] -->|"Catalog / Meta / Stream / Subtitles (HTTPS)"| Addons["Stremio Addons & Direct Sources"]
    Addons -->|"Resolved Streams & Metadata"| Box["Consolidated Resources Box"]
    Box -->|"Stream URL + Headers"| Player["Dual Player (Media3 / LibVLC)"]
    Box -->|"HTTP Range Workers"| DL["Segmented Download Engine (Room + OkHttp)"]
    DL -->|"MP4 / MKV Storage"| Offline["Offline Library & Playback"]
```

---

## Tech Stack

| Layer | Technology |
| :--- | :--- |
| Language & UI | Kotlin `1.9.22`, Jetpack Compose (BOM `2024.02.00`), Material 3 |
| Architecture | MVVM (`ViewModel` + Kotlin `StateFlow`), Coroutines `1.7.3` |
| Media Playback | AndroidX Media3 ExoPlayer `1.3.1`, LibVLC `3.6.0` |
| Networking & Parsing | OkHttp `4.12.0`, Gson `2.10.1`, Jsoup `1.18.3`, NanoHTTPD `2.3.1` |
| Persistence | AndroidX Room `2.6.1` (KSP), `SharedPreferences` (`MODE_PRIVATE`) |
| Images | Coil Compose `2.6.0` |
| Build & CI | Android Gradle Plugin `8.2.0`, Gradle Kotlin DSL, GitHub Actions |

---

## Build & Installation

### Prebuilt APK (Recommended)
Download the latest APK directly from the **[GitHub Releases](https://github.com/sakiburrahman263967/MY-MOVIE-HOUSE/releases)** page:
- **`app-arm64-v8a-debug.apk`** — Modern 64-bit Android phones (most devices)
- **`app-armeabi-v7a-debug.apk`** — Older 32-bit Android devices

### Local Build
**Requirements:** JDK 17, Android SDK 34 (`minSdk 26`, `targetSdk 34`).

1. Configure `android-native/local.properties` with **your own local paths / placeholder values** (never commit this file):
   ```properties
   sdk.dir=/path/to/Android/Sdk
   # Example optional placeholders only:
   MY_MANIFEST_URL=https://example.com/manifest.json
   TMDB_API_KEY=your_tmdb_v3_api_key_here
   ```
2. Build and test from `android-native/`:
   ```bash
   cd android-native
   chmod +x gradlew
   ./gradlew testDebugUnitTest
   ./gradlew assembleDebug
   ```
3. Install the generated `arm64-v8a` APK onto your connected device:
   ```bash
   adb install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
   ```

---

## Logging & Diagnostics

The centralized `AppLogger` masks tokenized URLs (host-only), auth headers, and API keys while emitting structured tags:

| Tag | Scope |
| :--- | :--- |
| `ADDON` | Addon sync, manifest resolution, `META` merges, and `PROVIDERS` scraping |
| `DL` | Segmented download queue, worker range requests, network binding, and fallbacks |
| `TRAILER` | YouTubio / TMDB trailer discovery and playback state |
| `STREAMS` | Stream resolution, host extraction, and playback selection |

Stream filtered logs over ADB:
```bash
adb logcat -v time ADDON:D DL:D TRAILER:D STREAMS:D *:S
```
*(In-log `META` and `PROVIDERS` diagnostics are emitted under the `ADDON` tag.)*

---

## Security Notes

- **Private Storage & Log Masking**: Addon manifest URLs, settings, and download metadata remain strictly on-device in private app storage (`Context.MODE_PRIVATE` SharedPreferences and Room DB). `AppLogger` automatically strips URL paths, query strings, bearer tokens, API keys, and auth headers before writing to `logcat`. *(Note: at-rest `SharedPreferences` are currently standard app-sandbox storage; migrating sensitive preferences to `EncryptedSharedPreferences` is recommended if stronger hardware-backed encryption is desired.)*
- **Backup & Transfer Exclusion**: `backup_rules.xml` and `data_extraction_rules.xml` exclude `mmh_standalone_prefs.xml`, `mmh_prefs.xml`, `mmh_downloads.db*`, and `keystore` from Android cloud backups and device-to-device transfers.
- **Repository Hygiene**: Never commit `local.properties`, `.env*`, signing keystores (`*.jks`, `*.keystore`), or tokenized manifest URLs.

---

## Legal Disclaimer

My Movie House is an independent client application. It **does not host, upload, index, or distribute** any movies, series, streams, or media files. All catalogs, metadata, and stream links are fetched dynamically at runtime exclusively from third-party Stremio addons and external sources configured or enabled by the user.

Users are solely responsible for the addons/sources they add and for ensuring compliance with all applicable local copyright and media laws. The **18+ section** is strictly intended for consenting adults in jurisdictions where such content is legal and is gated behind a one-time age confirmation.

---

## Credits & Open-Source Libraries

This app is built using the following open-source libraries:

- **[AndroidX Media3 (ExoPlayer)](https://github.com/androidx/media)** — Apache License 2.0
- **[LibVLC for Android](https://code.videolan.org/videolan/libvlc-android)** — LGPLv2.1+
- **[OkHttp](https://square.github.io/okhttp/)** — Apache License 2.0
- **[AndroidX Room](https://developer.android.com/jetpack/androidx/releases/room)** — Apache License 2.0
- **[Jetpack Compose & AndroidX Material 3](https://developer.android.com/jetpack/compose)** — Apache License 2.0
- **[Coil](https://coil-kt.github.io/coil/)**, **[Gson](https://github.com/google/gson)**, **[Jsoup](https://jsoup.org/)**, **[NanoHTTPD](https://github.com/NanoHttpd/nanohttpd)**, and **[Kotlinx Coroutines](https://github.com/Kotlin/kotlinx.coroutines)** — Apache 2.0 / MIT / BSD-3-Clause
