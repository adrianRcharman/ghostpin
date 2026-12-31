# GhostPin — Open-Source No-Root Android GPS Spoofer

[![Android CI](https://github.com/adrianRcharman/ghostpin/actions/workflows/android-ci.yml/badge.svg)](https://github.com/adrianRcharman/ghostpin/actions/workflows/android-ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-00D4AA.svg)](LICENSE)
[![Platform](https://img.shields.io/badge/Android-8.0%2B%20(API%2026--35)-38BDF8.svg)]()

A modern, native **Kotlin + Jetpack Compose** GPS spoofing & route simulation suite for Android requiring **no root** (uses Android Developer Options Mock Location API + Play Services Fused Mock Mode). Built with **MapLibre**, **Room v3**, **DataStore**, **Koin**, **Ktor CIO**, **Wear OS**, and **Material 3 OLED True Black / High-Contrast** theming.

See [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) for the MVVM + Ports & Adapters overview and [docs/AUTOMATION_API.md](docs/AUTOMATION_API.md) for automation and remote control APIs.

---

## Highlights & Capabilities

### Core Engine, Maps & Offline Tiles
- **No-Root Mock Location** across `GPS_PROVIDER`, `NETWORK_PROVIDER`, API 31+ `FUSED_PROVIDER`, and Play Services Fused Mock Mode.
- **MapLibre Native** with zero API keys (Standard OSM, Dark Vector, Satellite, Terrain) + custom self-hosted OSRM, Nominatim/Photon, and Open-Meteo Elevation endpoints.
- **Local Loopback Tile Server (`127.0.0.1`)** streaming offline **`.mbtiles`** (SQLite read-only with TMS-to-XYZ Y flip) and **`.pmtiles` v3** archives (Hilbert byte-range reader) with auto-generated TileJSON & MapLibre style JSON.
- **MapLibre Offline Region Caching**, geofence rings, favorites overlay, and history trail overlay.

### Routes, Playlists & QA Session Recording
- **Interactive Route Editor** with direct on-map **waypoint dragging** (debounced OSRM re-snap + single undo snapshot per gesture), **mid-segment polyline insertion**, reorder, reverse, per-waypoint pause/speed overrides, and undo/redo.
- **Multi-Route Playlists & Chained Daily Itineraries** (`TELEPORT`, `ROUTE`, `PATROL`, `WAIT`) stored in Room v3 with loop/stop modes, live notification progress, scheduler integration, and REST/WS API endpoints.
- **Multi-Format Geo Codecs**: Import/export **GPX 1.1** (including timestamp-preserving replay), **KML/KMZ**, **GeoJSON**, **TCX**, and **CSV**.
- **Real GPS Path Recorder** (foreground service) & **Spoofed Session QA Recorder** capturing every injected `RealisticFix` with **NMEA 0183** (`$GPGGA`, `$GPRMC`, `$GPVTG` + XOR checksums) and **GPX 1.1** export plus deterministic replay.
- **Custom Use-Case Profiles** & **Geofence Patrol** autonomous roaming.

### Floating Overlays, Widgets, Diagnostics & Accessibility
- **Floating Joystick Overlay** with Analog / 8-Way D-Pad modes, Compass Heading, Auto-Walk Lock, 2× Sprint, collapsible mini-bubble, **1-thumb Radial Quick-Favorites Wheel** (with TalkBack list fallback), and toggleable **haptic feedback**.
- **Floating Telemetry HUD** with coordinates, speed, bearing, accuracy, mock status, cooldown, **rate-limited reverse-geocoded street/city line** (`≥150m` move gate reusing `NominatimClient` cache/throttle), and **cumulative session distance & elapsed timer**.
- **Provider Health & Diagnostics Screen** with per-provider latency/error metrics and redacted report copy.
- **Multi-Pin & 1-Tap Material You Widgets**, **Dynamic App Shortcuts**, and live **Quick Settings Tile**.
- **Full Localization & RTL Support**: `en`, `es`, `de`, `fr`, `ja` strings and `<plurals>` enforced by `lintDebug` (`MissingTranslation` as error), plus OLED True Black & **High-Contrast** themes.

### Security, Encrypted Backups & Automation
- **Encrypted `.gpbackup` (AES-256-GCM)** backup/restore with selective category export, secret redaction, and Merge vs. Replace restore (including playlists & foreign-key ID remapping).
- **Local HTTP(S) / WebSocket API Server** with required Bearer token, constant-time comparison, Host/Origin CSRF defenses, optional **self-signed TLS/HTTPS**, **mDNS (`_ghostpin._tcp`)** discovery, **QR code pairing**, upgraded **Leaflet interactive slippy street map + desktop route drawing** Web Remote (with offline `<canvas>` fallback), and Python CLI (`scripts/ghostpin_remote.py`).
- **Native Tasker & MacroDroid Plugin UI** (`EDIT_SETTING`, `FIRE_SETTING`, `EDIT_CONDITION`, `QUERY_CONDITION`) exposing live `%ghostpin_*` variables while respecting explicit automation opt-in.
- **DST-Safe Scheduled Spoofing** (`java.time.ZonedDateTime`) supporting Teleports, Routes, Playlists, and Stop actions.

### Wear OS Companion (`:wear`)
- Optional **Wear OS Tile & Compose Companion App** communicating over the Wearable Data Layer API with live status/speed, Emergency Kill Switch, Pause/Resume toggle, Speed preset cycling, and 1-tap teleport for top 4 favorites.

---

## Quick Start (Phone Setup)

1. Download the signed release APK from **[GitHub Releases](https://github.com/adrianRcharman/ghostpin/releases)**.
2. Install GhostPin and grant **Location** & **Notifications** permissions.
3. Enable **Developer options** (Settings → About phone → tap Build number 7 times).
4. Set **Developer options → Select mock location app → GhostPin**.
5. *(Optional)* In **Settings**, tap **Anti-Doze** to exempt battery optimization and grant **Display over other apps** for the floating joystick & HUD.

---

## Building & Testing

Requires **JDK 17** and **Android SDK 35**.

```bash
# Static analysis (Detekt, maxIssues = 0)
./gradlew :app:detekt

# Unit tests (phone + Wear OS)
./gradlew :app:testDebugUnitTest :wear:testDebugUnitTest

# Android Lint (includes MissingTranslation error check)
./gradlew :app:lintDebug

# Build debug APKs & instrumented test APK
./gradlew :app:assembleDebug :wear:assembleDebug :app:assembleDebugAndroidTest

# Run instrumented Compose UI & Room MigrationTestHelper tests on emulator/device
./gradlew :app:connectedDebugAndroidTest

# Build Release R8/ProGuard APK
./gradlew :app:assembleRelease
```

### Release Signing Secrets (GitHub Actions)

Tagging `v*` triggers `.github/workflows/release.yml`, which fails closed unless all four repository secrets are configured:

| Secret | Description |
|---|---|
| `KEYSTORE_BASE64` | Base64-encoded release `.jks` keystore |
| `KEYSTORE_PASSWORD` | Keystore password |
| `KEY_ALIAS` | Signing key alias |
| `KEY_PASSWORD` | Private key password |

---

## Disclaimer & License

GhostPin is intended for privacy protection, QA/developer testing, and educational use. Respect the terms of service of any applications or platforms you use.

Released under the [MIT License](LICENSE).
