# GhostPin Automation API Reference

GhostPin exposes four automation interfaces:
1. **Native Tasker / MacroDroid Plugin UI** (Locale/Tasker Plugin API)
2. **Tasker / MacroDroid / ADB Broadcast Intents** (disabled by default; requires API key)
3. **Embedded HTTP(S) REST API** (default port `8765`, Bearer token required)
4. **WebSocket Live Stream & Command API** (`/ws`, first-frame auth)

---

## 1. Native Tasker & MacroDroid Plugin UI

Under Tasker / MacroDroid → **Plugins → GhostPin**, users can visually configure:
- **Action Plugin** (`com.twofortyfouram.locale.intent.action.EDIT_SETTING` / `FIRE_SETTING`): Teleport, Start Route (with speed/loop overrides), Start Geofence Patrol, Apply Profile, Pause, Resume, and Emergency Kill Stop.
- **State / Condition Plugin** (`EDIT_CONDITION` / `QUERY_CONDITION`): `ANY_ACTIVE`, `ACTIVE`, `PAUSED`, `ROUTE_PLAYING`, `IDLE`.

Exposed Tasker variables: `%ghostpin_status`, `%ghostpin_lat`, `%ghostpin_lng`, `%ghostpin_pin_name`, `%ghostpin_speed_kmh`.

> Security: Enable **Tasker / MacroDroid / ADB API** in GhostPin's **Auto** tab before plugin actions/conditions execute.

---

## 2. Broadcast Intents (Tasker / MacroDroid / ADB)

Enable **Tasker / MacroDroid / ADB API** under the **Auto** tab and copy the auto-generated `api_key`.
On Android 8+ (API 26+), always target `-n com.ghostpin.app/.automation.AutomationBroadcastReceiver` (or `.debug` for debug builds).

| Action | Extras | Description |
|---|---|---|
| `com.ghostpin.app.ACTION_TELEPORT` | `api_key`, `lat`, `lng`, optional `name` | Start spoofing or teleport immediately |
| `com.ghostpin.app.ACTION_START_MOCK` | same as above | Alias for `ACTION_TELEPORT` |
| `com.ghostpin.app.ACTION_STOP_MOCK` | `api_key` | Emergency Kill Switch (restores real GPS) |
| `com.ghostpin.app.ACTION_PAUSE_MOCK` | `api_key` | Pause active spoofing or route |
| `com.ghostpin.app.ACTION_RESUME_MOCK` | `api_key` | Resume paused spoofing or route |
| `com.ghostpin.app.ACTION_SET_SPEED` | `api_key`, `speed_kmh` | Adjust movement speed live |
| `com.ghostpin.app.ACTION_MOVE_VECTOR` | `api_key`, `bearing`, `distance_meters` | Step pin along bearing |
| `com.ghostpin.app.ACTION_START_ROUTE` | `api_key`, `route_name` or `route_id` | Play a saved route from Library |
| `com.ghostpin.app.ACTION_QUERY_STATUS` | `api_key` | Returns JSON status via ordered broadcast result data |

### ADB Examples
```bash
adb shell am broadcast -n com.ghostpin.app/.automation.AutomationBroadcastReceiver -a com.ghostpin.app.ACTION_TELEPORT --es api_key "YOUR_KEY" --ef lat 37.7749 --ef lng -122.4194 --es name "SF"
adb shell am broadcast -n com.ghostpin.app/.automation.AutomationBroadcastReceiver -a com.ghostpin.app.ACTION_MOVE_VECTOR --es api_key "YOUR_KEY" --ef bearing 90 --ef distance_meters 50
adb shell am broadcast -n com.ghostpin.app/.automation.AutomationBroadcastReceiver -a com.ghostpin.app.ACTION_START_ROUTE --es api_key "YOUR_KEY" --es route_name "Morning Walk"
adb shell am broadcast -n com.ghostpin.app/.automation.AutomationBroadcastReceiver -a com.ghostpin.app.ACTION_STOP_MOCK --es api_key "YOUR_KEY"
```

---

## 3. Local HTTP(S) REST API

Start the server on the **Auto** tab. A Bearer token is always required and auto-generated on first start:
```
Authorization: Bearer <token>
Content-Type: application/json
```
Optional **mDNS (`_ghostpin._tcp`)** advertises LAN instances, and optional **TLS/HTTPS** encrypts LAN traffic with a self-signed certificate whose SHA-256 fingerprint is shown in the Auto tab for pinning.

| Method & Path | Body (JSON) | Response |
|---|---|---|
| `GET /` | — | Web Remote UI (Leaflet street map, route drawing, offline `<canvas>` fallback) |
| `GET /api/status` | — | Telemetry snapshot JSON (includes `active_route` & active playlist state) |
| `POST /api/teleport` | `{"lat": 35.6762, "lng": 139.6503, "name": "Tokyo"}` | `{"ok": true, ...}` |
| `POST /api/move` | `{"bearing": 90, "distance_meters": 25}` | `{"ok": true}` |
| `POST /api/speed` | `{"speed_kmh": 12.5}` | `{"ok": true, "speed_kmh": 12.5}` |
| `POST /api/pause` | `{}` | `{"ok": true}` |
| `POST /api/resume` | `{}` | `{"ok": true}` |
| `POST /api/stop` | `{}` | `{"ok": true}` |
| `GET /api/favorites` | — | Array of saved favorites |
| `GET /api/routes` | — | Array of saved routes |
| `POST /api/route/start` | `{"route_id": 1, "speed_kmh": 10, "loop_mode": "LOOP"}` OR `{"name": "Drawn", "points": [{"lat": 37.7, "lng": -122.4}, ...], "loop_mode": "STOP"}` | `{"ok": true, "route": "..."}` |
| `POST /api/route/scrub` | `{"fraction": 0.5}` | `{"ok": true}` |
| `POST /api/route/stop` | `{}` | `{"ok": true}` |
| `GET /api/playlists` | — | Array of saved multi-route playlists |
| `POST /api/playlist/start` | `{"playlist_id": 1}` | `{"ok": true}` |
| `POST /api/playlist/stop` | `{}` | `{"ok": true}` |
| `POST /api/patrol/start` | `{"lat": 37.77, "lng": -122.42, "radius_meters": 500}` | `{"ok": true}` |
| `GET /api/profiles` | — | Array of built-in & custom profiles |
| `POST /api/profile/apply` | `{"profile_id": 1}` or `{"name": "Gaming"}` | `{"ok": true}` |

---

## 4. WebSocket API (`ws(s)://<host>:<port>/ws`)

Authenticate via `Authorization: Bearer <token>` header **or** send a first-frame auth message (query-string tokens are not accepted):
```json
{"cmd": "auth", "token": "<token>"}
```
Server broadcasts telemetry JSON every 1 second. Send commands anytime:
```json
{"cmd": "teleport", "lat": 51.5074, "lng": -0.1278, "name": "London"}
{"cmd": "move", "bearing": 0, "distance_meters": 20}
{"cmd": "speed", "speed_kmh": 10.0}
{"cmd": "scrub", "fraction": 0.4}
{"cmd": "route_start", "route_id": 1}
{"cmd": "route_stop"}
{"cmd": "playlist_start", "playlist_id": 1}
{"cmd": "playlist_stop"}
{"cmd": "pause"}
{"cmd": "resume"}
{"cmd": "stop"}
```

---

## 5. Python CLI (`scripts/ghostpin_remote.py`)

```bash
export GHOSTPIN_TOKEN="your_token"
python scripts/ghostpin_remote.py --host https://192.168.1.42:8765 --pin-sha256 "AA:BB:..." status
python scripts/ghostpin_remote.py --host http://127.0.0.1:8765 route-start 1 --loop LOOP
python scripts/ghostpin_remote.py --host http://127.0.0.1:8765 scrub 0.5
python scripts/ghostpin_remote.py --host http://127.0.0.1:8765 watch
```
