package com.ghostpin.app.automation

import android.content.Context
import com.ghostpin.app.data.db.GhostPinDatabase
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.service.SpoofingForegroundService
import com.ghostpin.app.service.SpoofingStateHolder
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.Frame
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject
import java.net.Inet4Address
import java.net.NetworkInterface

/**
 * Embedded Ktor CIO HTTP + WebSocket remote control server.
 * Serves a sleek built-in web controller at `/` plus JSON REST endpoints & live `/ws` telemetry stream.
 */
class LocalApiServer(
    private val context: Context,
    private val database: GhostPinDatabase
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var server: EmbeddedServer<*, *>? = null
    private var activePort: Int = 8765
    private var activeToken: String = ""

    val isRunning: Boolean get() = server != null

    fun start(settings: AppSettings) {
        stop()
        val host = if (settings.localApiBindAll) "0.0.0.0" else "127.0.0.1"
        val port = settings.localApiPort.coerceIn(1024, 65535)
        activePort = port
        activeToken = settings.localApiToken.trim()

        scope.launch {
            runCatching {
                val embedded = embeddedServer(CIO, host = host, port = port) {
                    install(WebSockets)

                    routing {
                        get("/") {
                            call.respondText(buildWebRemoteHtml(), ContentType.Text.Html)
                        }

                        get("/api/status") {
                            if (!checkAuth(call)) return@get
                            call.respondText(buildStatusJson().toString(), ContentType.Application.Json)
                        }

                        post("/api/teleport") {
                            if (!checkAuth(call)) return@post
                            val body = runCatching { JSONObject(call.receiveText()) }.getOrNull()
                            val lat = body?.optDouble("lat", Double.NaN) ?: Double.NaN
                            val lng = body?.optDouble("lng", Double.NaN) ?: Double.NaN
                            val name = body?.optString("name").orEmpty()
                            if (lat.isNaN() || lng.isNaN() || lat !in -90.0..90.0 || lng !in -180.0..180.0) {
                                call.respondText("""{"ok":false,"error":"Invalid lat/lng"}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                                return@post
                            }
                            SpoofingForegroundService.sendTeleport(context, lat, lng, name, "LOCAL_API")
                            call.respondText("""{"ok":true,"lat":$lat,"lng":$lng}""", ContentType.Application.Json)
                        }

                        post("/api/stop") {
                            if (!checkAuth(call)) return@post
                            SpoofingForegroundService.sendAction(context, SpoofingForegroundService.ACTION_KILL_SWITCH)
                            call.respondText("""{"ok":true}""", ContentType.Application.Json)
                        }

                        post("/api/pause") {
                            if (!checkAuth(call)) return@post
                            SpoofingForegroundService.sendAction(context, SpoofingForegroundService.ACTION_PAUSE)
                            call.respondText("""{"ok":true}""", ContentType.Application.Json)
                        }

                        post("/api/resume") {
                            if (!checkAuth(call)) return@post
                            SpoofingForegroundService.sendAction(context, SpoofingForegroundService.ACTION_RESUME)
                            call.respondText("""{"ok":true}""", ContentType.Application.Json)
                        }

                        post("/api/speed") {
                            if (!checkAuth(call)) return@post
                            val body = runCatching { JSONObject(call.receiveText()) }.getOrNull()
                            val kmh = body?.optDouble("speed_kmh", Double.NaN) ?: Double.NaN
                            if (kmh.isNaN() || kmh <= 0.0) {
                                call.respondText("""{"ok":false,"error":"Invalid speed_kmh"}""", ContentType.Application.Json, HttpStatusCode.BadRequest)
                                return@post
                            }
                            SpoofingForegroundService.sendSetSpeed(context, kmh)
                            call.respondText("""{"ok":true,"speed_kmh":$kmh}""", ContentType.Application.Json)
                        }

                        post("/api/move") {
                            if (!checkAuth(call)) return@post
                            val body = runCatching { JSONObject(call.receiveText()) }.getOrNull()
                            val bearing = body?.optDouble("bearing", 0.0)?.toFloat() ?: 0f
                            val distance = body?.optDouble("distance_meters", 15.0) ?: 15.0
                            val svc = android.content.Intent(context, SpoofingForegroundService::class.java).apply {
                                action = SpoofingForegroundService.ACTION_MOVE_VECTOR
                                putExtra(SpoofingForegroundService.EXTRA_BEARING, bearing)
                                putExtra(SpoofingForegroundService.EXTRA_DISTANCE_METERS, distance)
                            }
                            context.startService(svc)
                            call.respondText("""{"ok":true}""", ContentType.Application.Json)
                        }

                        post("/api/route/start") {
                            if (!checkAuth(call)) return@post
                            val body = runCatching { JSONObject(call.receiveText()) }.getOrNull()
                            val routeId = body?.optLong("route_id", -1L) ?: -1L
                            val route = if (routeId > 0) database.savedRouteDao().getById(routeId) else null
                            if (route == null) {
                                call.respondText("""{"ok":false,"error":"Route not found"}""", ContentType.Application.Json, HttpStatusCode.NotFound)
                                return@post
                            }
                            val pts = runCatching {
                                Json.decodeFromString(
                                    ListSerializer(GeoPoint.serializer()),
                                    route.snappedPointsJson.ifBlank { route.waypointsJson }
                                )
                            }.getOrDefault(emptyList())
                            val mode = runCatching { LoopMode.valueOf(route.loopMode) }.getOrDefault(LoopMode.STOP)
                            SpoofingForegroundService.sendStartRoute(context, route.name, pts, mode, route.defaultSpeedKmh)
                            call.respondText("""{"ok":true,"route":"${route.name}"}""", ContentType.Application.Json)
                        }

                        get("/api/favorites") {
                            if (!checkAuth(call)) return@get
                            val favs = database.favoriteDao().getAll()
                            val arr = JSONArray()
                            favs.forEach {
                                arr.put(
                                    JSONObject()
                                        .put("id", it.id)
                                        .put("name", it.name)
                                        .put("lat", it.lat)
                                        .put("lng", it.lng)
                                        .put("tags", it.tagsCsv)
                                )
                            }
                            call.respondText(arr.toString(), ContentType.Application.Json)
                        }

                        get("/api/routes") {
                            if (!checkAuth(call)) return@get
                            val routes = database.savedRouteDao().getAll()
                            val arr = JSONArray()
                            routes.forEach {
                                arr.put(
                                    JSONObject()
                                        .put("id", it.id)
                                        .put("name", it.name)
                                        .put("distance_meters", it.totalDistanceMeters)
                                        .put("speed_kmh", it.defaultSpeedKmh)
                                        .put("loop_mode", it.loopMode)
                                )
                            }
                            call.respondText(arr.toString(), ContentType.Application.Json)
                        }

                        webSocket("/ws") {
                            if (activeToken.isNotEmpty()) {
                                val tok = call.request.queryParameters["token"].orEmpty()
                                val header = call.request.headers["Authorization"].orEmpty().removePrefix("Bearer ").trim()
                                if (tok != activeToken && header != activeToken) {
                                    send(Frame.Text("""{"ok":false,"error":"Unauthorized"}"""))
                                    return@webSocket
                                }
                            }
                            val pusher = launch {
                                while (isActive) {
                                    send(Frame.Text(buildStatusJson().toString()))
                                    delay(1000L)
                                }
                            }
                            try {
                                for (frame in incoming) {
                                    if (frame is Frame.Text) {
                                        handleWsCommand(frame.readText())
                                    }
                                }
                            } finally {
                                pusher.cancel()
                            }
                        }
                    }
                }.start(wait = false)

                server = embedded
                val displayHost = if (settings.localApiBindAll) detectLanIp() else "127.0.0.1"
                SpoofingStateHolder.setLocalServerState(true, "http://$displayHost:$port")
            }.onFailure {
                server = null
                SpoofingStateHolder.setLocalServerState(false, "Error: ${it.message}")
            }
        }
    }

    fun stop() {
        runCatching { server?.stop(200, 500) }
        server = null
        SpoofingStateHolder.setLocalServerState(false, "")
    }

    private suspend fun checkAuth(call: ApplicationCall): Boolean {
        if (activeToken.isEmpty()) return true
        val bearer = call.request.headers["Authorization"].orEmpty().removePrefix("Bearer ").trim()
        val query = call.request.queryParameters["token"].orEmpty()
        if (bearer == activeToken || query == activeToken) return true
        call.respondText("""{"ok":false,"error":"Unauthorized"}""", ContentType.Application.Json, HttpStatusCode.Unauthorized)
        return false
    }

    private fun handleWsCommand(raw: String) {
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return
        when (obj.optString("cmd")) {
            "teleport" -> {
                val lat = obj.optDouble("lat", Double.NaN)
                val lng = obj.optDouble("lng", Double.NaN)
                if (!lat.isNaN() && !lng.isNaN()) {
                    SpoofingForegroundService.sendTeleport(context, lat, lng, obj.optString("name"), "WEBSOCKET")
                }
            }
            "move" -> {
                val bearing = obj.optDouble("bearing", 0.0).toFloat()
                val dist = obj.optDouble("distance_meters", 15.0)
                val svc = android.content.Intent(context, SpoofingForegroundService::class.java).apply {
                    action = SpoofingForegroundService.ACTION_MOVE_VECTOR
                    putExtra(SpoofingForegroundService.EXTRA_BEARING, bearing)
                    putExtra(SpoofingForegroundService.EXTRA_DISTANCE_METERS, dist)
                }
                context.startService(svc)
            }
            "speed" -> {
                val kmh = obj.optDouble("speed_kmh", 5.0)
                SpoofingForegroundService.sendSetSpeed(context, kmh)
            }
            "pause" -> SpoofingForegroundService.sendAction(context, SpoofingForegroundService.ACTION_PAUSE)
            "resume" -> SpoofingForegroundService.sendAction(context, SpoofingForegroundService.ACTION_RESUME)
            "stop" -> SpoofingForegroundService.sendAction(context, SpoofingForegroundService.ACTION_KILL_SWITCH)
        }
    }

    private fun buildStatusJson(): JSONObject {
        val t = SpoofingStateHolder.telemetry.value
        val p = t.actualEmitted ?: t.targetPin
        return JSONObject().apply {
            put("ok", true)
            put("status", t.status.name)
            put("mock_active", t.isMockFlagActive)
            put("pin_name", t.pinName)
            put("lat", p?.lat ?: 0.0)
            put("lng", p?.lng ?: 0.0)
            put("alt", p?.alt ?: 0.0)
            put("accuracy_m", t.accuracyMeters)
            put("speed_kmh", t.speedMps * 3.6)
            put("bearing_deg", t.bearingDegrees)
            put("polling_ms", t.pollingRateMs)
            put("cooldown_remaining_s", t.cooldownRemainingSeconds)
            put("route_progress", t.routeProgressFraction)
            put("tick", t.tickCount)
        }
    }

    private fun detectLanIp(): String {
        return runCatching {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            while (ifaces.hasMoreElements()) {
                val iface = ifaces.nextElement()
                val addrs = iface.inetAddresses
                while (addrs.hasMoreElements()) {
                    val addr = addrs.nextElement()
                    if (!addr.isLoopbackAddress && addr is Inet4Address) {
                        return@runCatching addr.hostAddress ?: "127.0.0.1"
                    }
                }
            }
            "127.0.0.1"
        }.getOrDefault("127.0.0.1")
    }

    private fun buildWebRemoteHtml(): String = """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1"/>
<title>GhostPin Remote</title>
<style>
  body { margin:0; font-family:system-ui,-apple-system,sans-serif; background:#000; color:#e2e8f0; display:flex; justify-content:center; padding:24px; }
  .card { width:100%; max-width:460px; background:#0c141d; border:1px solid #1f3344; border-radius:18px; padding:20px; box-sizing:border-box; }
  h1 { margin:0 0 6px; font-size:20px; color:#00d4aa; }
  .sub { font-size:12px; color:#94a3b8; margin-bottom:16px; }
  .mono { font-family:ui-monospace,monospace; background:#050a0f; border:1px solid #1b2c3a; padding:12px; border-radius:10px; font-size:12px; white-space:pre-line; }
  label { display:block; font-size:12px; color:#94a3b8; margin-top:12px; }
  input { width:100%; box-sizing:border-box; background:#071018; border:1px solid #263e52; color:#fff; border-radius:8px; padding:8px 10px; margin-top:4px; }
  .row { display:flex; gap:8px; margin-top:10px; }
  button { flex:1; border:0; border-radius:10px; padding:10px; font-weight:600; cursor:pointer; background:#00d4aa; color:#041214; }
  button.sec { background:#1e293b; color:#e2e8f0; }
  button.danger { background:#ef4444; color:#fff; }
  .dpad { display:grid; grid-template-columns:repeat(3,1fr); gap:8px; margin-top:12px; }
</style>
</head>
<body>
<div class="card">
  <h1>GhostPin Remote</h1>
  <div class="sub">Local HTTP / WebSocket GPS Controller</div>
  <div class="mono" id="status">Connecting WebSocket...</div>
  <label>Bearer Token (if configured)</label>
  <input id="tok" placeholder="Optional API token"/>
  <div class="row">
    <input id="lat" placeholder="Latitude (e.g. 35.6762)"/>
    <input id="lng" placeholder="Longitude (e.g. 139.6503)"/>
  </div>
  <div class="row">
    <button onclick="teleport()">Teleport</button>
    <button class="sec" onclick="post('/api/pause')">Pause</button>
    <button class="sec" onclick="post('/api/resume')">Resume</button>
  </div>
  <div class="row">
    <button class="danger" onclick="post('/api/stop')">Emergency Kill Stop</button>
  </div>
  <div class="dpad">
    <div></div><button class="sec" onclick="move(0)">▲ N</button><div></div>
    <button class="sec" onclick="move(270)">◀ W</button>
    <button class="sec" onclick="move(180)">▼ S</button>
    <button class="sec" onclick="move(90)">▶ E</button>
  </div>
</div>
<script>
const headers = () => {
  const t = document.getElementById('tok').value.trim();
  const h = {'Content-Type':'application/json'};
  if (t) h['Authorization'] = 'Bearer ' + t;
  return h;
};
async function post(url, body) {
  await fetch(url, {method:'POST', headers:headers(), body:body ? JSON.stringify(body) : undefined});
}
function teleport() {
  const lat = parseFloat(document.getElementById('lat').value);
  const lng = parseFloat(document.getElementById('lng').value);
  if (!isNaN(lat) && !isNaN(lng)) post('/api/teleport', {lat, lng, name:'Web Remote'});
}
function move(brg) { post('/api/move', {bearing: brg, distance_meters: 25}); }
function connectWs() {
  const proto = location.protocol === 'https:' ? 'wss:' : 'ws:';
  const t = document.getElementById('tok').value.trim();
  const ws = new WebSocket(proto + '//' + location.host + '/ws' + (t ? '?token=' + encodeURIComponent(t) : ''));
  ws.onmessage = (e) => {
    const d = JSON.parse(e.data);
    document.getElementById('status').textContent =
      `STATUS: ${'$'}{d.status} | MOCK: ${'$'}{d.mock_active ? 'ON':'OFF'}\n` +
      `LAT/LNG: ${'$'}{Number(d.lat).toFixed(6)}, ${'$'}{Number(d.lng).toFixed(6)}\n` +
      `ALT: ${'$'}{Number(d.alt).toFixed(1)}m | ACC: ±${'$'}{Number(d.accuracy_m).toFixed(1)}m\n` +
      `SPD: ${'$'}{Number(d.speed_kmh).toFixed(1)} km/h | BRG: ${'$'}{Math.round(d.bearing_deg)}°\n` +
      `TICK: #${'$'}{d.tick} | CD: ${'$'}{d.cooldown_remaining_s}s`;
  };
  ws.onclose = () => setTimeout(connectWs, 2000);
}
connectWs();
</script>
</body>
</html>
""".trimIndent()
}
