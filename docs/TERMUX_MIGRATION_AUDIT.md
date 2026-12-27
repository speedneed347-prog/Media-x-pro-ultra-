# MediaX — Termux to Embedded Python Migration Audit

## 1. Current Workspace Audit (Verified Facts)

No previous Termux implementation, Python source files, `pip freeze` output, `yt-dlp` config, JavaScript runtime, or native binaries were found in this repository.

| Component | Current APK Status | Verified Evidence |
| :--- | :--- | :--- |
| Embedded CPython (`libpython3*.so` / Chaquopy) | **Not bundled** | No Chaquopy plugin in `build.gradle.kts` / `settings.gradle.kts`; no `.so` files in `jniLibs` |
| `yt-dlp` | **Manifest JSON only** (`2025.04.18`, 435 bytes) | `app/src/main/assets/recovery/packages/yt_dlp-2025.04.18.zip` contains `engine.json` & `format_rules.json` only |
| `gallery-dl` | **Manifest JSON only** (`1.29.2`, 367 bytes) | Declarative JSON metadata only |
| `streamlink` | **Manifest JSON only** (`7.1.3`, 364 bytes) | Declarative JSON metadata only |
| `you-get` | **Manifest JSON only** (`0.4.1710`, 185 bytes) | Declarative JSON metadata only |
| JavaScript runtime (`deno` / `quickjs` / `node`) | **Not bundled** | No JS runtime binary or library present |
| Native `ffmpeg` / `ffprobe` | **Not bundled** | On-device resizing/audio extraction currently uses `androidx.media3:media3-transformer:1.11.2` |
| Active extractor engine | **Kotlin OkHttp + OpenGraph/JSON-LD + HLS/DASH** | `MediaExtractorService.kt` (cannot execute YouTube/Facebook/Instagram JS extractors) |

## 2. What Cannot Be Recovered Without Your Termux Environment

Because no Termux artifacts exist inside this project, the following must be supplied from your working Termux installation before exact parity can be reproduced:

```bash
python3 --version
yt-dlp --version
pip freeze
ffmpeg -version | head -n 1
ffprobe -version | head -n 1
which deno node quickjs 2>/dev/null || echo "no js runtime"
cat ~/.config/yt-dlp/config 2>/dev/null || echo "no yt-dlp config"
cat ~/.config/gallery-dl/config.json 2>/dev/null || echo "no gallery-dl config"
```

Include any custom downloader wrapper scripts, player client flags (e.g. `--extractor-args "youtube:player_client=..."`), and non-sensitive network options. **Do not paste cookies, tokens, or credentials.**

## 3. Target Embedded Architecture (AGP 9.1.1 / Kotlin 2.4.21 Compatible)

To reproduce real Termux extraction parity **inside the APK** without requiring Termux:

1. **Chaquopy 17.2.0+ (AGP 9.x compatible)** or **`io.github.junkfood02.youtubedl-android`** (pre-compiled `yt-dlp` + CPython + `ffmpeg` + `aria2c` packaged as APK `jniLibs`).
2. **JavaScript runtime for EJS challenges**: bundle Android-compiled **QuickJS-NG** (small footprint) or **Deno** in `jniLibs` and pass `--js-runtimes quickjs:<path>` (or `deno:<path>`) when initializing `yt-dlp`.
3. **Python packages**: `yt-dlp[default]` (includes `yt-dlp-ejs` challenge solver scripts), `gallery-dl`, `streamlink`, `you-get`, `certifi`, `mutagen`, `pycryptodomex`, `urllib3`, `websockets` — pinned to match your Termux `pip freeze`.
4. **Native FFmpeg & FFprobe**: static/shared ABI builds (`arm64-v8a`, `armeabi-v7a`, `x86_64`) packaged in `jniLibs` at APK build time (not downloaded dynamically at runtime, respecting Google Play Dynamic Code Loading policy).
5. **Preserve existing MediaX layers**: keep the calm M3 UI, built-in Media3 player, Room DB & Downloads Vault, ECDSA P-256 + SHA-256 manifest verification, and HTTP 403/429 diagnostic system intact.

## 4. Regression Test Matrix (Run Once Native Runtime Is Bundled)

| Platform | Required Public Test | Metadata Only? | Full Download + FFmpeg Merge Verified? |
| :--- | :--- | :--- | :--- |
| YouTube | Public 1080p/4K + Audio | Required | **Pending native CPython + JS runtime + FFmpeg** |
| Facebook | Public video / reel | Required | **Pending native CPython + yt-dlp** |
| Instagram | Public reel / video | Required | **Pending native CPython + yt-dlp** |
| Direct MP4 | Public `.mp4` | Verified (OkHttp + Media3) | Supported |
| HLS `.m3u8` | Public adaptive playlist | Verified (OkHttp + HLS parser) | Supported |
| DASH `.mpd` | Public non-DRM manifest | Verified (DASH MPD parser) | Supported |
