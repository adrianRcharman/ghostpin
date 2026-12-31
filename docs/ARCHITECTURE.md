# GhostPin Architecture

GhostPin is structured as a multi-module Android project (`:app` and optional `:wear`) following **MVVM + Ports & Adapters** with **Koin** dependency injection.

## Modules

- **`:app`**: Main Android phone application (Kotlin, Jetpack Compose, Material 3, MapLibre Native, Room v3, DataStore, Ktor CIO, Play Services Wearable).
- **`:wear`**: Optional Wear OS companion app and Tile (`minSdk 30`), communicating with `:app` via the Wearable Data Layer (`MessageClient` / `DataClient`). Phone builds never require a paired watch.

## Layer Overview (`:app`)

```text
com.ghostpin.app
├── di/              Koin modules (database, network, engine, automation, viewModel)
├── domain/          Pure Kotlin models, math, codecs (GPX/KML/KMZ/GeoJSON/TCX/CSV/NMEA),
│                    realism pipeline (FixModifier chain), route physics, ports interfaces
├── data/
│   ├── db/          Room v3 (folders, favorites, history, saved_routes, schedules,
│   │                profiles, playlists, playlist_steps) + versioned migrations (1->2->3)
│   ├── prefs/       DataStore AppSettings + SecretStore encryption
│   ├── backup/      AES-256-GCM .gpbackup export/import, Merge vs Replace, ID remapping
│   ├── remote/      Nominatim/Photon, OSRM, Open-Meteo Elevation, IP mismatch, MapStyles
│   └── repository/  Room implementations of domain repository ports
├── engine/          MockLocationEngine, SpoofingSessionCoordinator, MotionSource,
│                    RouteSimulationEngine, PlaylistRunner, RealGpsRecorder,
│                    SpoofSessionRecorder, OfflineMapManager
│   └── tiles/       Loopback-only (127.0.0.1) Ktor tile server for .mbtiles / .pmtiles
├── service/         SpoofingForegroundService, SpoofingCommandDispatcher,
│                    SpoofingStateHolder, SpoofTileService, NotificationHelper
├── overlay/         JoystickOverlayController (+ RadialFavoritesWheel),
│                    TelemetryHudController (+ HudReverseGeocoder)
├── automation/      LocalApiServer (HTTP/HTTPS + WS + mDNS + Leaflet Web Remote),
│                    AutomationBroadcastReceiver, ScheduleManager (DST-safe java.time)
│   └── tasker/      Native Locale/Tasker & MacroDroid plugin UI + Fire/Query receivers
├── wear/            WearProtocol, WearTelemetryBridge, WearCommandListenerService
├── widget/          1-Tap Teleport & Multi-Pin Material You widgets + Dynamic Shortcuts
└── ui/              Compose Navigation screens, MapLibreView, RouteEditorSheet,
                     ViewModels, DiagnosticsScreen, Material 3 / OLED / High-Contrast themes
```

## Key Data & Command Flows

1. **Unified Command Dispatch**: UI ViewModels, Notifications, Quick Settings Tile, Widgets, Broadcast API, Native Tasker Plugin, Local REST/WS API, Scheduler, and Wear OS commands all funnel through `SpoofingCommandDispatcher` for coordinate validation, background-start safety, and Android 14/15 `ForegroundServiceStartNotAllowedException` notification fallback.
2. **Realism Simulation Loop**: `SpoofingForegroundService` delegates ticks to the JVM-testable `SpoofingSessionCoordinator`, which pulls the next pose from a `MotionSource` (Static, Joystick, Route, or Geofence Patrol), advances `PlaylistRunner` itineraries, applies the `FixModifier` pipeline (`RealismEngine`), records injected fixes via `SpoofSessionRecorder` when active, and pushes them through `MockLocationEngine`.
3. **Offline Local Tile Serving**: When a user imports an `.mbtiles` or `.pmtiles` archive, `LocalTileServer` binds strictly to `127.0.0.1` on an ephemeral port and serves `/tilejson.json`, `/style.json`, and `/tiles/{z}/{x}/{y}` directly from SQLite (with TMS-to-XYZ Y flip) or PMTiles v3 Hilbert byte ranges.
4. **Encrypted Backup & Room Migrations**: Room exports versioned schemas (`1.json`, `2.json`, `3.json`) verified by both Robolectric unit tests and instrumented `MigrationTestHelper` tests. Backups redact secrets by default and support optional AES-256-GCM passphrase encryption (`.gpbackup`).
