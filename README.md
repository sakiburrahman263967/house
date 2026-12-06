<div align="center">

<img src="docs/assets/banner.svg" alt="MyMovieHouse" width="100%">

<br>

**A fast, native Android media hub and download manager for Stremio-compatible addons.**
Stream with a PotPlayer-style player, download with multi-connection resumable downloads, and watch offline.

<br>

![Kotlin](https://img.shields.io/badge/Kotlin-1.9.22-7F52FF?style=for-the-badge&logo=kotlin&logoColor=white)
![Jetpack Compose](https://img.shields.io/badge/Jetpack%20Compose-BOM%202024.02-4285F4?style=for-the-badge&logo=jetpackcompose&logoColor=white)
![Media3](https://img.shields.io/badge/Media3-1.3.1-0E7490?style=for-the-badge&logo=android&logoColor=white)
![minSdk](https://img.shields.io/badge/minSdk-26-3DDC84?style=for-the-badge&logo=android&logoColor=white)
![CI](https://img.shields.io/badge/CI-GitHub%20Actions-2088FF?style=for-the-badge&logo=githubactions&logoColor=white)

[**Features**](#-features) ·
[**Screenshots**](#-screenshots) ·
[**Install**](#-install) ·
[**How it works**](#-how-it-works) ·
[**Tech stack**](#-tech-stack) ·
[**Diagnostics**](#-diagnostics) ·
[**Security**](#-security) ·
[**Legal**](#-legal-disclaimer)

</div>

---

## ✨ Highlights

<table>
  <tr>
    <td width="33%" valign="top">
      <h3>🎬 Watch</h3>
      One player for everything: Media3 (ExoPlayer) and LibVLC, video filters, audio modes, subtitles, a quick side panel and a fixed, never-scrolling control bar.
    </td>
    <td width="33%" valign="top">
      <h3>⚡ Download</h3>
      Segmented, resumable HTTP Range downloads with smart quality, language and size picking, built to survive app kills and bad networks.
    </td>
    <td width="33%" valign="top">
      <h3>🧩 Extend</h3>
      Install any Stremio-compatible addon by manifest URL, bulk-import lists, toggle catalogs and put your Home rows in the order you like.
    </td>
  </tr>
</table>

---

## 🚀 Features

### 🔎 Discover
- 🧩 **Addon manager**: add addons by manifest URL, enable or disable individual catalogs, reorder rows, bulk-import lists, see per-addon health.
- 🏠 **Home rows**: catalog shelves built from your enabled addons and sources, with cached-first loading.
- 🔞 **Gated 18+ section**: adult catalogs live in their own tab behind a one-time age confirmation.

### 📺 Watch
- 🗂️ **Resources box**: one stream list per title, grouped by addon, with quality, language and size filters and a retry per addon.
- 🎬 **Dual-engine player**: AndroidX Media3 (ExoPlayer) and LibVLC, with presets, audio modes, equalizer, subtitles, speed and aspect controls.
- 🎞️ **Auto trailer backdrop**: inline trailer on the details page with mute toggle and graceful fallbacks.
- 📺 **Clean series flow**: all seasons first, then the episode list, and streams are fetched only after you pick an episode.

### ⬇️ Download
- ⚡ **Segmented, resumable downloads**: multi-connection Range downloads with ETag/If-Range resume, retry with backoff and stall detection.
- 🎯 **Smart auto-pick**: choose quality, `Hindi` / `English` / `Both`, and a size range per episode; the app picks the best matching source for each episode.
- 📶 **Wi-Fi + mobile data boost** *(opt-in, OFF by default)*: uses both networks for one download, with per-host **BDIX / Wi-Fi-only** pinning and automatic fallback.
- 📂 **Offline library**: pause, resume, inspect speed per network, and play finished files offline.

### 🛡️ Privacy & safety
- 🔐 Tokenized addon URLs stay on the device and are never printed in logs (host only).
- 🚫 App data is excluded from cloud backup and device-to-device transfer.

> 🧪 **In progress / experimental:** persistent API cache (stale-while-revalidate) for instant start, an experimental Rust download engine behind a setting, animated launch screen.

---

## 📸 Screenshots

> Put your device captures in `docs/screenshots/` with the file names below and they will show up here.

<div align="center">

| 🏠 Home | 🎞️ Details & Resources | ▶️ Player | ⬇️ Downloads |
| :---: | :---: | :---: | :---: |
| <img src="docs/screenshots/home.png" width="200"> | <img src="docs/screenshots/detail.png" width="200"> | <img src="docs/screenshots/player.png" width="200"> | <img src="docs/screenshots/downloads.png" width="200"> |

</div>

```text
docs/screenshots/
├── home.png
├── detail.png
├── player.png
└── downloads.png
```

---

## 📲 Install

Download the latest APK from the [**Releases**](../../releases/latest) page of this repository.

| Your phone | File to install |
| :--- | :--- |
| Most modern phones (64-bit) | `app-arm64-v8a-debug.apk` |
| Older 32-bit phones | `app-armeabi-v7a-debug.apk` |

1. Open the APK on your phone and allow *Install unknown apps* for your browser or file manager when asked.
2. Open the app, allow notifications (needed for download progress), and add your addons from **Settings → Addons**.

<details>
<summary><b>🛠️ Build from source</b></summary>

<br>

**Requirements:** JDK 17 and Android SDK 34 (`minSdk 26`, `targetSdk 34`).

1. Create `android-native/local.properties` with your own local values. **Never commit this file.**
   ```properties
   sdk.dir=/path/to/Android/Sdk
   # Optional placeholders only:
   TMDB_API_KEY=your_tmdb_v3_api_key_here
   ```
2. Build and test:
   ```bash
   cd android-native
   chmod +x gradlew
   ./gradlew testDebugUnitTest
   ./gradlew assembleDebug
   ```
3. Install on a connected device:
   ```bash
   adb install -r app/build/outputs/apk/debug/app-arm64-v8a-debug.apk
   ```

</details>

---

## 🧭 How it works

```mermaid
flowchart LR
    A["📱 MyMovieHouse"] -->|"catalog · meta · stream · subtitles"| B["🧩 Stremio addons<br/>and direct sources"]
    B --> C["🗂️ Resources box"]
    C -->|"stream URL + headers"| D["🎬 Player<br/>Media3 / LibVLC"]
    C -->|"HTTP Range workers"| E["⚡ Segmented<br/>download engine"]
    E --> F["📂 Offline library"]
    F --> D
```

**Series flow**

```mermaid
flowchart LR
    S["Season chips<br/>S1 · S2 · Specials last"] --> E["Episode list"]
    E -->|"tap an episode"| R["Sources for that episode"]
    R --> P["▶️ Play"]
    R --> D["⬇️ Download one source"]
    S --> B["⬇️ Download season"]
    B -->|"quality → size range → language"| Q["Best source per episode"]
```

---

## 🧱 Tech stack

| Layer | Technology |
| :--- | :--- |
| 🎨 UI | Kotlin `1.9.22`, Jetpack Compose (BOM `2024.02.00`), Material 3 |
| 🏗️ Architecture | MVVM, `ViewModel` + `StateFlow`, Coroutines `1.7.3` |
| 🎬 Playback | AndroidX Media3 ExoPlayer `1.3.1`, LibVLC `3.6.0` |
| 🌐 Network & parsing | OkHttp `4.12.0`, Gson `2.10.1`, Jsoup `1.18.3`, NanoHTTPD `2.3.1` |
| 💾 Storage | Room `2.6.1` (KSP), `SharedPreferences` |
| 🖼️ Images | Coil Compose `2.6.0` |
| 🔧 Build & CI | Android Gradle Plugin `8.2.0`, Gradle Kotlin DSL, GitHub Actions |

---

## 🩺 Diagnostics

The central `AppLogger` masks tokenized URLs (host only), auth headers and API keys, and writes structured tags:

| Tag | What it shows |
| :--- | :--- |
| `ADDON` | addon sync, manifest resolution, meta merges, provider scraping |
| `DL` | download queue, range workers, network binding, fallbacks |
| `TRAILER` | trailer discovery and playback state |
| `STREAMS` | stream resolution, host extraction, source selection |
| `CACHE` | cache hits, misses and refreshes (no URLs) |

```bash
adb logcat -c
adb logcat -d -s ADDON:D DL:D TRAILER:D STREAMS:D CACHE:D > log.txt
```

---

## 🔒 Security

- **Private storage & log masking:** addon URLs, settings and download metadata stay on the device in private app storage. Logs never contain URL paths, query strings, bearer tokens or API keys.
- **Backup exclusion:** backup rules and data-extraction rules exclude preferences, download databases and cache files from cloud backup and device transfers.
- **Repository hygiene:** never commit `local.properties`, `.env*`, signing keystores (`*.jks`, `*.keystore`) or tokenized manifest URLs. Personal addon links are added through the app (Import list), not stored in source code.

---

## 🗺️ Roadmap

- [x] Addon manager with bulk import and Home row ordering
- [x] Segmented resumable download engine
- [x] Season batch downloads with quality, language and size range
- [ ] Persistent stale-while-revalidate API cache for instant start
- [ ] Choose where downloads are saved (phone, SD card, custom folder)
- [ ] Fast-first source ordering with latency probing
- [ ] Animated launch screen
- [ ] Experimental Rust download engine

---

## ⚖️ Legal disclaimer

MyMovieHouse is an independent client application. It **does not host, upload, index or distribute** any movies, series, streams or media files. All catalogs, metadata and stream links are fetched at runtime from third-party Stremio addons and external sources that the user configures.

Users are solely responsible for the addons and sources they add and for following the copyright and media laws that apply to them. The **18+ section** is intended only for consenting adults in places where such content is legal and sits behind a one-time age confirmation.

---

## 🙏 Credits & open-source libraries

| Library | License |
| :--- | :--- |
| [AndroidX Media3 (ExoPlayer)](https://github.com/androidx/media) | Apache 2.0 |
| [LibVLC for Android](https://code.videolan.org/videolan/libvlc-android) | LGPL 2.1+ |
| [OkHttp](https://square.github.io/okhttp/) | Apache 2.0 |
| [AndroidX Room](https://developer.android.com/jetpack/androidx/releases/room) | Apache 2.0 |
| [Jetpack Compose & Material 3](https://developer.android.com/jetpack/compose) | Apache 2.0 |
| [Coil](https://coil-kt.github.io/coil/) · [Gson](https://github.com/google/gson) · [Jsoup](https://jsoup.org/) · [NanoHTTPD](https://github.com/NanoHttpd/nanohttpd) · [Kotlinx Coroutines](https://github.com/Kotlin/kotlinx.coroutines) | Apache 2.0 / MIT / BSD-3-Clause |

<br>

<img src="docs/assets/footer.svg" alt="" width="100%">

---

<div align="center">

## 🌐 Connect with me

<img src="docs/assets/name.svg" alt="Sakibur Rahman" width="520">

[![Facebook](https://img.shields.io/badge/Facebook-1877F2?style=for-the-badge&logo=facebook&logoColor=white)](https://www.facebook.com/profile.php?id=61575507776452)
[![Instagram](https://img.shields.io/badge/Instagram-E4405F?style=for-the-badge&logo=instagram&logoColor=white)](https://www.instagram.com/sakibur.rahman.0007/)
[![Portfolio](https://img.shields.io/badge/Portfolio-0A3556?style=for-the-badge&logo=googlechrome&logoColor=white)](https://sakibur-rahman.base44.app/)

</div>
