# GhostPin Automation API Reference

GhostPin exposes three power-user automation interfaces:
1. **Tasker / MacroDroid / ADB Broadcast Intents**
2. **Embedded HTTP REST API** (default port `8765`)
3. **WebSocket Live Stream & Command API** (`/ws`)

---

## 1. Broadcast Intents (Tasker / MacroDroid / ADB)

Enable **Tasker / MacroDroid / ADB API** under the **Auto** tab. If you configure an optional `api_key`, include `--es api_key YOUR_KEY` on every broadcast.

| Action | Extras | Description |
|---|---|---|
| `com.ghostpin.app.ACTION_TELEPORT` | `lat` (float/double/string), `lng`, optional `name` | Start spoofing or teleport immediately |
| `com.ghostpin.app.ACTION_START_MOCK` | same as above | Alias for `ACTION_TELEPORT` |
| `com.ghostpin.app.ACTION_STOP_MOCK` | — | Emergency Kill Switch (restores real GPS) |
| `com.ghostpin.app.ACTION_PAUSE_MOCK` | — | Pause active spoofing or route |
| `com.ghostpin.app.ACTION_RESUME_MOCK` | — | Resume paused spoofing or route |
| `com.ghostpin.app.ACTION_SET_SPEED` | `speed_kmh` | Adjust movement speed live |
| `com.ghostpin.app.ACTION_MOVE_VECTOR` | `bearing` (deg), `distance_meters` | Step pin along bearing |
| `com.ghostpin.app.ACTION_START_ROUTE` | `route_name` or `route_id` | Play a saved route from Library |
| `com.ghostpin.app.ACTION_QUERY_STATUS` | — | Returns JSON status via ordered broadcast result data |

### ADB Examples
```bash
adb shell am broadcast -a com.ghostpin.app.ACTION_TELEPORT --ef lat 37.7749 --ef lng -122.4194 --es name "SF"
adb shell am broadcast -a com.ghostpin.app.ACTION_MOVE_VECTOR --ef bearing 90 --ef distance_meters 50
adb shell am broadcast -a com.ghostpin.app.ACTION_START_ROUTE --es route_name "Morning Walk"
adb shell am broadcast -a com.ghostpin.app.ACTION_STOP_MOCK
```

---

## 2. Local HTTP REST API

Start the server on the **Auto** tab. When a Bearer token is set, pass:
```
Authorization: Bearer <token>
```
(or `?token=<token>` as a query parameter).

| Method & Path | Body (JSON) | Response |
|---|---|---|
| `GET /` | — | Built-in Web Remote Controller UI |
| `GET /api/status` | — | Current telemetry snapshot JSON |
| `POST /api/teleport` | `{"lat": 35.6762, "lng": 139.6503, "name": "Tokyo"}` | `{"ok": true, ...}` |
| `POST /api/move` | `{"bearing": 90, "distance_meters": 25}` | `{"ok": true}` |
| `POST /api/speed` | `{"speed_kmh": 12.5}` | `{"ok": true, "speed_kmh": 12.5}` |
| `POST /api/pause` | — | `{"ok": true}` |
| `POST /api/resume` | — | `{"ok": true}` |
| `POST /api/stop` | — | `{"ok": true}` |
| `GET /api/favorites` | — | Array of saved favorites |
| `GET /api/routes` | — | Array of saved routes |
| `POST /api/route/start` | `{"route_id": 1}` | `{"ok": true, "route": "..."}` |

---

## 3. WebSocket API (`ws://<host>:<port>/ws`)

Server broadcasts status JSON every 1 second. Send JSON commands at any time:

```json
{"cmd": "teleport", "lat": 51.5074, "lng": -0.1278, "name": "London"}
{"cmd": "move", "bearing": 0, "distance_meters": 20}
{"cmd": "speed", "speed_kmh": 10.0}
{"cmd": "pause"}
{"cmd": "resume"}
{"cmd": "stop"}
```
