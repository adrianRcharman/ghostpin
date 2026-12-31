# GhostPin — Open-Source No-Root Android GPS Spoofer

[![Android CI](https://github.com/adrianRcharman/ghostpin/actions/workflows/android-ci.yml/badge.svg)](https://github.com/adrianRcharman/ghostpin/actions/workflows/android-ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-00D4AA.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026--35)-38BDF8.svg)]()

A modern, native **Kotlin + Jetpack Compose** GPS spoofing & route simulation suite for Android requiring **no root** (uses Android Developer Options Mock Location API + Play Services Fused Mock Mode). Built with **MapLibre**, **Room**, **DataStore**, **Ktor CIO**, and **Material 3 OLED True Black** theming.

---

## Features (Full Pro Suite — 58/58 Spec Implemented)

### 1. Platform & Spoofing Engine
- Native Android support (`minSdk 26`, `targetSdk 35`)
- Standard **No-Root Mock Location** via Developer Options (`GPS_PROVIDER`, `NETWORK_PROVIDER`, API 31+ `FUSED_PROVIDER`, and `FusedLocationProviderClient` mock mode)
- Built-in **Use-Case Quick Presets** (`Privacy`, `Dev & QA`, `Gaming`, `Geo-Test`, `Route Sim`)

### 2. Map Engine & Pin Controls
- **OpenStreetMap / MapLibre** (100% free, zero API keys required)
- Tap / long-press pin drop (long-press teleports instantly)
- **Address & Place Search** powered by Nominatim
- **Manual Lat/Lng Input** supporting Decimal, DMS (`37°46'29.6"N 122°25'09.8"W`), and DDM
- **Paste Maps URL / Geo URI** (Google Maps, `maps.app.goo.gl` redirects, Apple Maps, OpenStreetMap, `geo:`)
- **Share-from-Google-Maps Intent** (`ACTION_SEND` + `ACTION_VIEW`)
- **Random Location in Radius** (area-uniform random coordinate generator)
- **4 Map Layers**: Standard OSM, Dark Vector (OpenFreeMap), Satellite (Esri World Imagery), Terrain (OpenTopoMap)
- **Geofence / Radius Circle Overlay** (`100m`, `500m`, `1km`, `5km`, `25km`)
- **Offline Map Tile Caching** via MapLibre `OfflineManager`

### 3. Movement, Joystick & Routes
- **Floating On-Screen Joystick Overlay** (`TYPE_APPLICATION_OVERLAY`, native Canvas)
- Customizable **size**, **active opacity**, **idle auto-fade**, and **Auto-Walk Lock**
- **Analog Thumbstick / 8-Way D-Pad** toggle + **Compass Heading Mode**
- **Speed Presets** (`Walk`, `Jog`, `Bike`, `Drive`) + live slider (`km/h` or `mph`)
- **Hold-to-Sprint Boost** (`2x` speed multiplier while held)
- **Point-to-Point Direct Move** ("Walk Here") & **Multi-Waypoint Route Builder**
- **Snap-to-Roads Real Street Routing** via free **OSRM** (`foot`, `cycling`, `driving`)
- **Loop Modes**: `Stop at End`, `Loop`, `Ping-Pong`
- **Pause/Resume & Interactive 0–100% Route Scrubbing**
- **Realistic Turn Slowdowns & Intersection Stop Pauses**
- **GPX 1.1 Import & Export** (`<trkpt>`, `<rtept>`, `<wpt>`)
- **Real GPS Path Recorder** for saving actual walks/drives as mock replay routes

### 4. Realism, Physics & Stability
- **Correlated GPS Jitter / Micro-Drift** (Ornstein-Uhlenbeck motion inside configurable radius)
- **Auto Terrain Altitude + Noise** via free **Open-Meteo Elevation API**
- **Fluctuating Accuracy Radius** (e.g. `3m–12m`) + realistic vertical/speed/bearing accuracies
- **True Bearing & Velocity Vector Injection**
- **Custom Polling / Update Rate** (`200ms` to `2500ms`, quick chips for `250/500/1000/2000ms`)
- **Persistent Foreground Service** + `PARTIAL_WAKE_LOCK` + **1-Tap Battery/Doze Exemption Helper**
- **Auto-Resume After Reboot** (`BOOT_COMPLETED`)
- **Instant Emergency Kill Switch** (clears test providers and restores real GPS immediately)

### 5. Safety, Cooldown & Stealth
- **Smart Teleport Cooldown Timer** (distance-tiered countdown up to 2h max)
- **Distance & Real Travel-Time Calculator** (Walk / Drive / Train / Flight)
- **Persistent Notification** with quick Pause/Resume & Kill Stop buttons
- **Discreet / Stealth Mode** (disguises notification as *"System Sync Service"* with `VISIBILITY_SECRET`)
- **VPN / IP-Location Mismatch Warning** (compares public IP country via `ipwho.is` against reverse-geocoded spoof country)

### 6. Bookmarks, Widgets & UX
- **Favorites with Custom Folders, Color Dots & Tags**
- **Full Location & Route History Log** with timestamps, jump distance, and 1-tap re-teleport
- **Saved Route Library** (play, export GPX, delete)
- **Android Quick Settings Tile** (`GhostPin`)
- **Home Screen 1-Tap Teleport Widgets** (bind each widget to any Favorite or Last Active Pin)
- **JSON Backup & Restore** (folders, favorites, routes, schedules, history, settings)
- **OLED True-Black (`#000000`) & Material You Dynamic Color** theme

### 7. Automation & Power-User APIs
- **Tasker / MacroDroid Broadcast Intents API**
- **ADB Command-Line Control** (`adb shell am broadcast ...`)
- **Embedded Local HTTP / WebSocket Server** (`Ktor CIO`) with built-in **Web Remote Controller** at `/`
- **Time-Based Scheduled Spoofing** (`AlarmManager` with exact/inexact fallback)
- **Floating Live Telemetry Debug HUD**

---

## Quick Start (Phone Setup)

1. Download the signed release APK from **[GitHub Releases](https://github.com/adrianRcharman/ghostpin/releases)**.
2. Install GhostPin and grant **Location** & **Notifications** permissions.
3. Open **Settings → About phone** and tap **Build number** 7 times to enable **Developer options**.
4. Open **Developer options → Select mock location app → GhostPin**.
5. *(Optional)* In GhostPin's **Settings** tab, tap **1-Tap Disable Battery Killing (Doze)** and grant **Display over other apps** for the floating joystick & HUD.

---

## Automation Examples

See [docs/AUTOMATION_API.md](docs/AUTOMATION_API.md) for the complete reference.

### ADB CLI
*(On Android 8+, explicit `-n com.ghostpin.app/.automation.AutomationBroadcastReceiver` targeting and `api_key` are required.)*
```bash
# Teleport to Tokyo
adb shell am broadcast -n com.ghostpin.app/.automation.AutomationBroadcastReceiver -a com.ghostpin.app.ACTION_TELEPORT --es api_key "YOUR_KEY" --ef lat 35.6762 --ef lng 139.6503 --es name "Tokyo"

# Change movement speed (km/h)
adb shell am broadcast -n com.ghostpin.app/.automation.AutomationBroadcastReceiver -a com.ghostpin.app.ACTION_SET_SPEED --es api_key "YOUR_KEY" --ef speed_kmh 15.0

# Emergency Kill Stop (restore real GPS)
adb shell am broadcast -n com.ghostpin.app/.automation.AutomationBroadcastReceiver -a com.ghostpin.app.ACTION_STOP_MOCK --es api_key "YOUR_KEY"
```

### Python Remote Script
```bash
export GHOSTPIN_TOKEN="your_token"
python scripts/ghostpin_remote.py --host http://192.168.1.42:8765 status
python scripts/ghostpin_remote.py --host http://192.168.1.42:8765 teleport 48.8566 2.3522 --name "Paris"
python scripts/ghostpin_remote.py --host http://192.168.1.42:8765 route-start 1 --loop LOOP
python scripts/ghostpin_remote.py --host http://192.168.1.42:8765 stop
```

---

## Building from Source

Requires **JDK 17** and **Android SDK 35**.

```bash
# Run unit tests
./gradlew testDebugUnitTest

# Run Android Lint
./gradlew lintDebug

# Build debug APK
./gradlew assembleDebug

# Build signed release APK (optional env vars)
KEYSTORE_FILE=/path/to/release.jks \
KEYSTORE_PASSWORD=... \
KEY_ALIAS=... \
KEY_PASSWORD=... \
./gradlew assembleRelease
```

---

## Disclaimer & License

GhostPin is intended for privacy protection, QA/developer testing, and educational use. Respect the terms of service of any applications or platforms you use.

Released under the [MIT License](LICENSE).
