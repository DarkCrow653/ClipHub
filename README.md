# ClipHub

ClipHub is an Android video downloader app that lets you download videos and audio from YouTube, Instagram, Facebook, and other platforms directly to your device. Built with Kotlin, Jetpack Compose, and the youtubedl-android library.

## Features

- **Multi-platform downloads** — YouTube, Instagram, Facebook, and more via yt-dlp engine
- **Format selection** — Choose video quality (360p, 480p, 720p, 1080p) or audio-only
- **Built-in browser** — Browse and log into sites to enable cookie-based downloads
- **Download manager** — Pause, resume, and cancel downloads with progress tracking
- **Library** — Browse and manage your downloaded videos and music
- **History** — Track all download attempts with status and error details
- **Foreground service** — Downloads continue even when the app is in the background

## Tech Stack

| Component | Technology |
|-----------|-----------|
| Language | Kotlin |
| UI | Jetpack Compose + Material 3 |
| Architecture | MVVM (ViewModel + Repository) |
| Database | Room (SQLite, cliphub.db) |
| Download engine | youtubedl-android (yt-dlp) |
| Media extraction | MediaExtractor API + yt-dlp |
| Build system | Gradle 9.3.1 + AGP 9.1.1 |
| Package | com.cliphub |
| Application ID | com.cliphub |
| Min SDK | 24 (Android 7.0) |
| Target SDK | 36 (Android 16) |

## Project Structure

```
ClipHub/
├── app/
│   └── src/main/java/com/cliphub/
│       ├── ClipHubApp.kt                 # Application class (cookie provider init)
│       ├── MainActivity.kt               # Single-activity entry point
│       ├── data/
│       │   └── local/
│       │       ├── AppDatabase.kt        # Room database
│       │       ├── DownloadEntity.kt      # Download record model
│       │       └── MediaDao.kt           # Data access objects
│       ├── engine/
│       │   ├── YtDlpEngine.kt           # yt-dlp download/extraction engine
│       │   └── MediaExtractorEngine.kt   # Native media extraction
│       ├── model/
│       │   ├── MediaFormatOption.kt      # Format selection model
│       │   └── MediaExtractionException.kt
│       ├── repository/
│       │   └── MediaRepository.kt        # Data layer
│       ├── service/
│       │   └── DownloadForegroundService.kt  # Background download service
│       └── ui/
│           ├── theme/                    # Material 3 theme
│           ├── viewmodel/
│           │   └── MainViewModel.kt      # State management
│           └── screens/
│               ├── MainScreen.kt         # Navigation scaffold
│               ├── HomeScreen.kt         # URL input + format picker
│               ├── DownloadsScreen.kt    # Active/completed downloads
│               ├── LibraryScreen.kt      # Saved videos & music
│               └── BrowserScreen.kt       # In-app WebView browser
```

## Building

### Prerequisites

- Android Studio (latest canary channel recommended)
- JDK 17 or higher
- Android SDK with:
  - Platform 36 (Android 16)
  - Build-Tools 36.0.0
  - Platform-Tools

### Steps

1. Clone or extract this project
2. Open it in Android Studio
3. Let Gradle sync complete
4. Click **Run** or build with Gradle:

```bash
./gradlew :app:assembleDebug
```

The APKs will be generated at:
```
app/build/outputs/apk/debug/
├── app-arm64-v8a-debug.apk      # 64-bit ARM (modern phones)
└── app-armeabi-v7a-debug.apk     # 32-bit ARM (older phones)
```

## Installation

1. Transfer the APK to your Android device
2. Enable **"Install unknown apps"** in Settings > Security
3. Open the APK file and tap **Install**
4. Launch ClipHub from your app drawer

## Usage Guide

### Downloading a Video

1. **Paste a URL** — Copy a video link from YouTube, Instagram, or Facebook and paste it on the Home screen
2. **Select quality** — Choose from available video resolutions or audio-only formats
3. **Start download** — Tap the download button. Progress appears in the Downloads tab
4. **Pause/Resume** — You can pause and resume downloads at any time

### Using the Browser

1. Open the **Browser** tab
2. Navigate to Instagram, Facebook, or any site that requires login
3. Log in to your account
4. The app automatically captures session cookies for downloads

### Managing Downloads

- **Downloads tab** — View active, paused, completed, and failed downloads
- **Library tab** — Browse your saved videos and music
- **Delete from history** — When deleting a completed download, you choose:
  - "Solo del historial" — Remove from history, keep the file on your device
  - "Historial y archivo" — Remove from history and delete the file

## Bug Fixes Applied

This version includes the following fixes:

### 1. YouTube "process id already exists" on pause/resume
Stale yt-dlp processes are now destroyed before starting a new download and when pausing, preventing the "process id already exists" error.

### 2. YouTube download progress not advancing
A file-size-based progress monitor runs every 2 seconds as a fallback when the yt-dlp callback doesn't fire. The `downloadedBytes` field now reports the actual file size from the output directory.

### 3. Instagram downloads failing
Cookie providers are now initialized globally in `ClipHubApp.onCreate()` instead of only when the Browser tab is active. This ensures cookies are available for Instagram downloads even when pasting a URL directly.

### 4. Facebook huge error messages
Error messages are now truncated to 200 characters. Platform-specific error messages were added for Instagram and Facebook with clear, actionable guidance.

### 5. Deleting from history removed files from phone storage
A confirmation dialog now appears when deleting a download, offering two options: delete only the history record (keeping the file) or delete both the record and the file.

### 6. "Requested format is not available" error
Format selectors now use resolution-based queries (e.g., `bestvideo[height<=720]+bestaudio/best`) instead of hardcoded format IDs, with an automatic fallback to `best` if the selected format is still unavailable.

## Configuration

### Cookies
The app uses `CookieManager` from Android's WebView to capture session cookies. Cookies are shared globally between the browser and the download engines. No cookie files are stored on disk unless a download requires them.

### yt-dlp Extractor Args
The app uses `youtube:player_client=default,android_vr` to improve compatibility and bypass certain restrictions.

## Troubleshooting

| Problem | Solution |
|---------|----------|
| Instagram download fails | Log in to Instagram via the Browser tab first |
| Facebook only shows 720p | Log in to Facebook via the Browser tab |
| YouTube "format not available" | The app will auto-fallback to best quality. Try selecting a different quality |
| Download stuck at 0% | Wait a few seconds — the progress monitor updates every 2 seconds |
| "process id already exists" | Pause and resume the download — this is now fixed |

## License

This project is for educational purposes. The youtubedl-android library is licensed under its own terms. Respect the terms of service of the platforms you download from.
