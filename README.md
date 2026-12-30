# StandBy Clock (Always-Horizontal OLED Clock + Spotify Across All Devices)

An always-horizontal Android bedside charging clock matching the giant overlapping blue/cyan StandBy clock and clean Spotify Web MiniPlayer — with **zero sensitive permissions** (Play Protect safe).

## Features
- **Always Horizontal Mode**: Opens straight into full-screen landscape mode (`sensorLandscape`) — and automatically rotates into horizontal inside Android's Charging Screen Saver (`DreamService`) even when Auto-Rotate is off!
- **Matches Both Reference Designs**:
  - Giant overlapping translucent bubbly digits (`3:25`) on pure OLED pitch black `#000000` with luminous circular colon dots and subtle bottom-right red alarm icon + time.
  - Clean minimal Spotify Web MiniPlayer card right beside it — large rounded-square album art, bold song title, soft gray artist, and Spotify green checkmark / live equalizer badge (tap the artwork to reveal playback controls).
- **Works With Spotify in Brave & Any Device**:
  - Uses Spotify's official OAuth 2.0 PKCE Web API (no Spotify Android app needed!).
  - Shows your **currently playing song** from Brave browser, PC, phone, or any Spotify Connect device — and automatically falls back to the **last Spotify song played** whenever nothing is currently playing!
- **Zero Sensitive Permissions**: Only requests standard `INTERNET` so Google Play Protect allows clean installation.

## Download & Install APK (v1.2.1)
1. Download directly in your phone browser (Brave / Chrome / Samsung Internet):
   👉 **[StandByClock-v1.2.1.apk](https://github.com/pitamar123/phone/raw/main/releases/StandByClock-v1.2.1.apk)**
2. Tap the downloaded file to install.
3. Open **StandBy Clock** → tap the Spotify card (or tap the clock → **Spotify / Settings**):
   - Tap **Open Dashboard** → Create an app → paste Redirect URI `standbyclock://callback` (use the **Copy Redirect URI** button) → check **Web API** → Save.
   - Paste your **Client ID** and tap **Connect Spotify** (logs in via Brave once and stays connected).
4. Tap **Open Screen Saver Settings** → select **StandBy Clock** → **While charging** (or add a Samsung Routine: *If Charging → Open StandBy Clock*).
