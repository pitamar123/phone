# StandBy Clock (OLED Bedside Clock + Live Spotify)

An Android bedside charging clock inspired by iOS StandBy and Spotify MiniPlayer — built with **zero sensitive permissions** (no Notification Access, no Overlay permissions) so it installs cleanly with Google Play Protect enabled.

## Features
- **Giant Overlapping Translucent Clock**: Pure OLED pitch-black background with ultra-rounded overlapping glowing digits (Ocean Cyan default + 5 more themes including **Album Sync** and **Night Red**).
- **Live Spotify Now Playing**: Displays official album artwork (via Spotify's public oEmbed), song title, artist, animated equalizer, live progress bar, and playback controls (play/pause, next, previous) using Spotify's built-in **Device Broadcast Status** — zero API keys or login required.
- **Adaptive Landscape Layouts**:
  - **Auto Split** (default): Giant clock fills the screen when idle, and smoothly splits to show Clock + Spotify MiniPlayer side-by-side when music plays.
  - **Spotify Focus**: Full landscape MiniPlayer spotlight with large rounded album artwork + compact corner clock.
  - **Clock Only**: Full-screen clock with a floating Now Playing pill at the bottom.
- **Next Alarm & Charging Battery Indicators**: Shows your next system alarm (e.g. `8:00 AM`) and live battery charging percentage.
- **Automatic Charging Mode**: Native Android **Screen Saver (`DreamService`)** starts automatically while charging (plus works seamlessly with Samsung **Modes & Routines** for instant launch on plug-in and automatic close on unplug!).
- **OLED Burn-In Protection & Gestures**:
  - Swipe **up / down** to cycle clock colors
  - Swipe **left / right** to cycle layouts
  - **Tap once** for quick controls (Theme, Font, Layout, Night Dim, Exit)

## Download & Install APK (v1.1.0)
1. **Direct download (recommended — download directly in Chrome / Samsung Internet):**
   👉 **[StandByClock-v1.1.0.apk](https://github.com/pitamar123/phone/raw/main/releases/StandByClock-v1.1.0.apk)**
2. Tap the downloaded APK in your browser or Files app to install.
3. Complete the quick 2-step setup:
   - **Spotify:** Open Spotify → Profile → **Settings and privacy** → **Apps and devices** (or **Playback**) → turn ON **Device Broadcast Status**.
   - **Charging mode:** Open **StandBy Clock** → tap **Screen Saver Settings** → choose **StandBy Clock** → **While charging** (on Samsung phones you can also set a Routine: *If Charging → Open StandBy Clock*).

## Building Locally
```bash
./gradlew testDebugUnitTest assembleRelease
```
