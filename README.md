# StandBy Clock (OLED Bedside Clock + Live Spotify)

An Android bedside charging clock inspired by iOS StandBy and Spotify MiniPlayer.

## Features
- **Giant Overlapping Translucent Clock**: Pure OLED pitch-black background with ultra-rounded overlapping glowing digits (Ocean Cyan default + 5 more themes including **Album Sync** and **Night Red**).
- **Live Spotify Now Playing**: Automatically displays album artwork, song title, artist, live animated equalizer, track progress bar, and tactile playback controls (play/pause, next, previous) with **no Spotify login or API keys required**.
- **Adaptive Landscape Layouts**:
  - **Auto Split** (default): Giant clock fills the screen when idle, and smoothly splits to show Clock + Spotify MiniPlayer side-by-side when music plays.
  - **Spotify Focus**: Full landscape MiniPlayer spotlight with large rounded album artwork + compact corner clock.
  - **Clock Only**: Full-screen clock with a floating Now Playing pill at the bottom.
- **Next Alarm & Charging Battery Indicators**: Shows your next system alarm (e.g. `8:00 AM`) and live battery charging percentage.
- **Two Charging Activation Modes**:
  1. **Native Android Screen Saver (`DreamService`)**: Zero battery overhead — automatically starts when your phone charges.
  2. **Instant Auto-Launch on Plug-in**: Optional background listener that opens the bedside clock the second you connect the charger and closes automatically when unplugged.
- **OLED Burn-In Protection & Gestures**:
  - Swipe **up / down** to cycle clock colors
  - Swipe **left / right** to cycle layouts
  - **Tap once** for quick controls (Theme, Font, Layout, Night Dim, Exit)

## Download & Install APK
1. **Direct download (instant):** tap **[StandByClock-v1.0.0.apk](https://github.com/pitamar123/phone/raw/main/releases/StandByClock-v1.0.0.apk)** on your Android phone (also published automatically in **[Releases](https://github.com/pitamar123/phone/releases)**).
2. Tap the downloaded APK and allow installing from your browser/Files app if prompted.
3. Open **StandBy Clock** and complete the quick 2-tap setup:
   - Tap **Open Settings** on Step 1 and enable **StandBy Clock (Spotify Display)** under Notification Access.
   - Tap **Screen Saver** on Step 2, pick **StandBy Clock**, and set **When to start** → **While charging** (or toggle Step 3 for instant plug-in launch).
4. Plug in your phone in landscape orientation and enjoy!

## Building Locally
```bash
./gradlew testDebugUnitTest assembleRelease
```
The installable APK is generated at `app/build/outputs/apk/release/app-release.apk`.
