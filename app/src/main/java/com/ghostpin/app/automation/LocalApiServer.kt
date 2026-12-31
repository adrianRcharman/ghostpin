package com.ghostpin.app.automation

import android.content.Context
import android.net.ConnectivityManager
import com.ghostpin.app.data.db.GhostPinDatabase
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.ports.PlaylistsRepository
import com.ghostpin.app.domain.ports.ProfilesRepository
import com.ghostpin.app.domain.ports.RoutesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.service.SpoofCommand
import com.ghostpin.app.service.SpoofingCommandDispatcher
import com.ghostpin.app.service.SpoofingStateHolder
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.Application
import io.ktor.server.application.ApplicationCall
import io.ktor.server.application.install
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.contentType
import io.ktor.server.request.header
import io.ktor.server.request.receiveText
import io.ktor.server.response.respondText
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import io.ktor.server.websocket.WebSockets
import io.ktor.server.websocket.webSocket
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

data class ApiServerConfig(
    val requiredToken: String,
    val allowedHosts: Set<String>,
    val requireJsonContentType: Boolean = true
)

/**
 * Embedded Ktor CIO HTTP + WebSocket remote control server.
 *
 * Security hardening:
 * - Mutex-serialized start/stop + cancelled startup job (no leaked zombie servers)
 * - Always requires a non-empty bearer token (auto-generated via SecureRandom if blank)
 * - Constant-time token comparison (MessageDigest.isEqual)
 * - Host header validation (DNS rebinding defense) & Origin validation (CSRF/CSWSH defense)
 * - Enforces Content-Type: application/json on mutating POST routes
 * - Authenticates WebSockets via Authorization header or first-frame {"cmd":"auth","token":"..."}
 * - Builds ALL JSON responses via JSONObject (zero injection)
 * - Validates all REST & WS inputs through SpoofingCommandDispatcher
 * - Supports optional self-signed TLS/HTTPS reverse proxy & mDNS (_ghostpin._tcp) advertisement
 */
class LocalApiServer(
    private val context: Context,
    private val database: GhostPinDatabase
) : KoinComponent {

    private val dispatcher: SpoofingCommandDispatcher by inject()
    private val routesRepository: RoutesRepository by inject()
    private val playlistsRepository: PlaylistsRepository by inject()
    private val profilesRepository: ProfilesRepository by inject()
    private val settingsStore: SettingsStore by inject()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lifecycleMutex = Mutex()
    private var startupJob: Job? = null
    @Volatile
    private var server: EmbeddedServer<*, *>? = null
    private var tlsProxy: TlsReverseProxy? = null
    private val nsdAdvertiser = NsdAdvertiser(context)

    val isRunning: Boolean get() = server != null

    fun start(settings: AppSettings) {
        scope.launch {
            startAsync(settings)
        }
    }

    suspend fun startAsync(settings: AppSettings) {
        lifecycleMutex.withLock {
            stopLocked()

            val token = settings.localApiToken.trim().ifEmpty {
                generateSecureToken().also { generated ->
                    settingsStore.update { it.copy(localApiToken = generated) }
                }
            }
            val listenHost = if (settings.localApiBindAll) "0.0.0.0" else "127.0.0.1"
            val listenPort = settings.localApiPort.coerceIn(1024, 65535)
            val lanIp = if (settings.localApiBindAll) detectLanIp(context) else "127.0.0.1"
            val tlsEnabled = settings.localApiTlsEnabled

            val allowedHosts = buildSet {
                add("127.0.0.1")
                add("localhost")
                add("::1")
                add("[::1]")
                if (settings.localApiBindAll && lanIp.isNotBlank()) add(lanIp.lowercase(Locale.US))
            }
            val apiConfig = ApiServerConfig(
                requiredToken = token,
                allowedHosts = allowedHosts
            )

            // When TLS is enabled, Ktor binds to loopback (ephemeral port) and TlsReverseProxy terminates TLS on listenPort
            val backendHost = if (tlsEnabled) "127.0.0.1" else listenHost
            val backendPort = if (tlsEnabled) findFreeLoopbackPort(listenPort + 1) else listenPort

            startupJob = scope.launch {
                val created = runCatching {
                    val embedded = embeddedServer(CIO, host = backendHost, port = backendPort) {
                        configureGhostPinApi(
                            config = apiConfig,
                            database = database,
                            dispatcher = dispatcher,
                            routesRepository = routesRepository,
                            profilesRepository = profilesRepository,
                            playlistsRepository = playlistsRepository
                        )
                    }.start(wait = false)
                    embedded
                }

                created.onSuccess { embedded ->
                    var cancelled = false
                    var tlsFingerprint = ""
                    lifecycleMutex.withLock {
                        if (!isActive) {
                            cancelled = true
                        } else {
                            if (tlsEnabled) {
                                val tlsMat = runCatching { SelfSignedTlsHelper.loadOrCreateTlsMaterial(context) }
                                    .onFailure {
                                        runCatching { embedded.stop(100, 300) }
                                        SpoofingStateHolder.setLocalServerState(false, "TLS Error: ${it.message}")
                                        return@withLock
                                    }
                                    .getOrNull() ?: return@withLock
                                val proxy = TlsReverseProxy(tlsMat.sslContext, listenHost, listenPort, backendPort)
                                runCatching { proxy.start() }.onFailure {
                                    runCatching { embedded.stop(100, 300) }
                                    SpoofingStateHolder.setLocalServerState(false, "TLS Bind Error: ${it.message}")
                                    return@withLock
                                }
                                tlsProxy = proxy
                                tlsFingerprint = tlsMat.sha256Fingerprint
                            }
                            server = embedded
                            if (settings.localApiBindAll) {
                                nsdAdvertiser.start(listenPort, tlsEnabled)
                            }
                            val scheme = if (tlsEnabled) "https" else "http"
                            val displayHost = if (settings.localApiBindAll) lanIp else "127.0.0.1"
                            SpoofingStateHolder.setLocalServerState(
                                running = true,
                                url = "$scheme://$displayHost:$listenPort",
                                tlsFingerprint = tlsFingerprint,
                                mdnsActive = nsdAdvertiser.isAdvertising
                            )
                        }
                    }
                    if (cancelled) {
                        runCatching { embedded.stop(100, 300) }
                    }
                }.onFailure { err ->
                    lifecycleMutex.withLock {
                        server = null
                        SpoofingStateHolder.setLocalServerState(false, "Error: ${err.message}")
                    }
                }
            }
        }
    }

    fun stop() {
        scope.launch {
            lifecycleMutex.withLock {
                stopLocked()
            }
        }
    }

    suspend fun stopAsync() {
        lifecycleMutex.withLock {
            stopLocked()
        }
    }

    private fun stopLocked() {
        startupJob?.cancel()
        startupJob = null
        nsdAdvertiser.stop()
        runCatching { tlsProxy?.stop() }
        tlsProxy = null
        runCatching { server?.stop(150, 400) }
        server = null
        SpoofingStateHolder.setLocalServerState(false, "", "", false)
    }

    companion object {
        fun generateSecureToken(lengthBytes: Int = 18): String {
            val bytes = ByteArray(lengthBytes)
            SecureRandom().nextBytes(bytes)
            return bytes.joinToString("") { String.format(Locale.US, "%02x", it) }
        }

        private fun findFreeLoopbackPort(preferred: Int): Int {
            return runCatching {
                java.net.ServerSocket(0, 1, java.net.InetAddress.getByName("127.0.0.1")).use { it.localPort }
            }.getOrDefault(preferred.coerceIn(1024, 65535))
        }

        /**
         * Resolves the active Wi-Fi/Ethernet LAN IPv4 address using ConnectivityManager first,
         * then falls back to filtered NetworkInterface iteration (skipping down/virtual/VPN/cellular).
         */
        fun detectLanIp(context: Context): String {
            runCatching {
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val activeNet = cm?.activeNetwork
                val props = activeNet?.let { cm.getLinkProperties(it) }
                val ipv4 = props?.linkAddresses
                    ?.map { it.address }
                    ?.filterIsInstance<Inet4Address>()
                    ?.firstOrNull { !it.isLoopbackAddress && it.isSiteLocalAddress }
                if (ipv4?.hostAddress != null) return ipv4.hostAddress!!
            }

            return runCatching {
                val candidates = mutableListOf<Pair<Int, String>>()
                val ifaces = NetworkInterface.getNetworkInterfaces() ?: return@runCatching "127.0.0.1"
                while (ifaces.hasMoreElements()) {
                    val iface = ifaces.nextElement()
                    if (!iface.isUp || iface.isLoopback || iface.isVirtual || iface.isPointToPoint) continue
                    val name = iface.name.lowercase(Locale.US)
                    if (name.startsWith("tun") || name.startsWith("ppp") || name.startsWith("rmnet") || name.startsWith("ccmni")) {
                        continue
                    }
                    val priority = when {
                        name.startsWith("wlan") || name.startsWith("eth") -> 0
                        else -> 1
                    }
                    val addrs = iface.inetAddresses
                    while (addrs.hasMoreElements()) {
                        val addr = addrs.nextElement()
                        if (addr is Inet4Address && !addr.isLoopbackAddress && addr.isSiteLocalAddress) {
                            addr.hostAddress?.let { candidates.add(priority to it) }
                        }
                    }
                }
                candidates.minByOrNull { it.first }?.second ?: "127.0.0.1"
            }.getOrDefault("127.0.0.1")
        }
    }
}

/**
 * Pure Ktor Application module extracted for direct testing via ktor-server-test-host.
 */
fun Application.configureGhostPinApi(
    config: ApiServerConfig,
    database: GhostPinDatabase,
    dispatcher: SpoofingCommandDispatcher,
    routesRepository: RoutesRepository,
    profilesRepository: ProfilesRepository,
    playlistsRepository: PlaylistsRepository? = null
) {
    install(WebSockets)

    fun extractHostOnly(rawHost: String?): String {
        if (rawHost.isNullOrBlank()) return ""
        val h = rawHost.trim().lowercase(Locale.US)
        return if (h.startsWith("[")) {
            h.substringBefore("]") + "]"
        } else {
            h.substringBefore(":")
        }
    }

    fun isAllowedHost(call: ApplicationCall): Boolean {
        val hostHeader = call.request.header(HttpHeaders.Host) ?: return true
        val hostOnly = extractHostOnly(hostHeader)
        return hostOnly in config.allowedHosts || hostOnly == "localhost"
    }

    fun isAllowedOrigin(call: ApplicationCall): Boolean {
        val origin = call.request.header(HttpHeaders.Origin) ?: return true // Non-browser clients omit Origin
        val originHost = runCatching { java.net.URI(origin).host?.lowercase(Locale.US) }.getOrNull() ?: return false
        return originHost in config.allowedHosts || originHost == "localhost"
    }

    fun isAuthorizedToken(provided: String): Boolean {
        if (config.requiredToken.isEmpty() || provided.isEmpty()) return false
        return MessageDigest.isEqual(
            config.requiredToken.toByteArray(Charsets.UTF_8),
            provided.toByteArray(Charsets.UTF_8)
        )
    }

    fun extractBearer(call: ApplicationCall): String =
        call.request.header(HttpHeaders.Authorization)
            ?.takeIf { it.startsWith("Bearer ", ignoreCase = true) }
            ?.substring(7)
            ?.trim()
            .orEmpty()

    suspend fun respondJsonError(call: ApplicationCall, status: HttpStatusCode, message: String) {
        call.respondText(
            JSONObject().put("ok", false).put("error", message).toString(),
            ContentType.Application.Json,
            status
        )
    }

    suspend fun guardRequest(call: ApplicationCall, requireJsonBody: Boolean): Boolean {
        if (!isAllowedHost(call)) {
            respondJsonError(call, HttpStatusCode.Forbidden, "Invalid Host header")
            return false
        }
        if (!isAllowedOrigin(call)) {
            respondJsonError(call, HttpStatusCode.Forbidden, "Cross-origin request rejected")
            return false
        }
        if (requireJsonBody && config.requireJsonContentType) {
            val ct = call.request.contentType()
            if (!ct.match(ContentType.Application.Json)) {
                respondJsonError(call, HttpStatusCode.UnsupportedMediaType, "Content-Type must be application/json")
                return false
            }
        }
        if (!isAuthorizedToken(extractBearer(call))) {
            respondJsonError(call, HttpStatusCode.Unauthorized, "Unauthorized")
            return false
        }
        return true
    }

    suspend fun parseJsonBody(call: ApplicationCall): JSONObject? {
        val raw = runCatching { call.receiveText() }.getOrNull().orEmpty()
        if (raw.isBlank()) return JSONObject()
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    routing {
        get("/") {
            if (!isAllowedHost(call)) {
                respondJsonError(call, HttpStatusCode.Forbidden, "Invalid Host header")
                return@get
            }
            call.respondText(buildWebRemoteHtml(), ContentType.Text.Html)
        }

        get("/api/status") {
            if (!guardRequest(call, requireJsonBody = false)) return@get
            call.respondText(buildStatusJson().toString(), ContentType.Application.Json)
        }

        post("/api/teleport") {
            if (!guardRequest(call, requireJsonBody = true)) return@post
            val body = parseJsonBody(call) ?: return@post respondJsonError(call, HttpStatusCode.BadRequest, "Invalid JSON")
            val lat = body.optDouble("lat", Double.NaN)
            val lng = body.optDouble("lng", Double.NaN)
            val name = body.optString("name").orEmpty()
            val res = dispatcher.dispatch(SpoofCommand.Teleport(lat, lng, name, "LOCAL_API"))
            val code = if (res.ok) HttpStatusCode.OK else HttpStatusCode.BadRequest
            call.respondText(
                JSONObject().put("ok", res.ok).put("lat", lat).put("lng", lng).put("message", res.message).toString(),
                ContentType.Application.Json,
                code
            )
        }

        post("/api/stop") {
            if (!guardRequest(call, requireJsonBody = true)) return@post
            val res = dispatcher.dispatch(SpoofCommand.Stop)
            call.respondText(JSONObject().put("ok", res.ok).put("message", res.message).toString(), ContentType.Application.Json)
        }

        post("/api/pause") {
            if (!guardRequest(call, requireJsonBody = true)) return@post
            val res = dispatcher.dispatch(SpoofCommand.Pause)
            call.respondText(JSONObject().put("ok", res.ok).put("message", res.message).toString(), ContentType.Application.Json)
        }

        post("/api/resume") {
            if (!guardRequest(call, requireJsonBody = true)) return@post
            val res = dispatcher.dispatch(SpoofCommand.Resume)
            call.respondText(JSONObject().put("ok", res.ok).put("message", res.message).toString(), ContentType.Application.Json)
        }

        post("/api/speed") {
            if (!guardRequest(call, requireJsonBody = true)) return@post
            val body = parseJsonBody(call) ?: return@post respondJsonError(call, HttpStatusCode.BadRequest, "Invalid JSON")
            val kmh = body.optDouble("speed_kmh", Double.NaN)
            val res = dispatcher.dispatch(SpoofCommand.SetSpeed(kmh))
            val code = if (res.ok) HttpStatusCode.OK else HttpStatusCode.BadRequest
            call.respondText(
                JSONObject().put("ok", res.ok).put("speed_kmh", if (kmh.isFinite()) kmh else 0.0).put("message", res.message).toString(),
                ContentType.Application.Json,
                code
            )
        }

        post("/api/move") {
            if (!guardRequest(call, requireJsonBody = true)) return@post
            val body = parseJsonBody(call) ?: return@post respondJsonError(call, HttpStatusCode.BadRequest, "Invalid JSON")
            val bearing = body.optDouble("bearing", Double.NaN)
            val distance = body.optDouble("distance_meters", 15.0)
            val res = dispatcher.dispatch(SpoofCommand.MoveVector(bearing, distance))
            val code = if (res.ok) HttpStatusCode.OK else HttpStatusCode.BadRequest
            call.respondText(
                JSONObject().put("ok", res.ok).put("message", res.message).toString(),
                ContentType.Application.Json,
                code
            )
        }

        post("/api/route/start") {
            if (!guardRequest(call, requireJsonBody = true)) return@post
            val body = parseJsonBody(call) ?: return@post respondJsonError(call, HttpStatusCode.BadRequest, "Invalid JSON")
            val speedOverride = if (body.has("speed_kmh")) body.optDouble("speed_kmh", Double.NaN).takeIf { it.isFinite() && it > 0 } else null
            val loopOverride = body.optString("loop_mode").takeIf { it.isNotBlank() }?.let { raw ->
                runCatching { LoopMode.valueOf(raw.uppercase(Locale.US)) }.getOrNull()
            }
            val pointsArr = body.optJSONArray("points")
            if (pointsArr != null) {
                val points = mutableListOf<RoutePoint>()
                for (i in 0 until pointsArr.length()) {
                    val item = pointsArr.optJSONObject(i) ?: continue
                    val lat = item.optDouble("lat", Double.NaN)
                    val lng = item.optDouble("lng", Double.NaN)
                    if (SpoofingCommandDispatcher.isValidCoord(lat, lng)) {
                        points.add(RoutePoint(lat = lat, lng = lng, alt = item.optDouble("alt", 0.0).takeIf { it.isFinite() } ?: 0.0))
                    }
                }
                if (points.size < 2) {
                    respondJsonError(call, HttpStatusCode.BadRequest, "points requires at least 2 valid coordinates")
                    return@post
                }
                val routeName = body.optString("name", "Web Drawn Route").ifBlank { "Web Drawn Route" }
                val res = dispatcher.dispatch(
                    SpoofCommand.StartRoutePoints(
                        name = routeName,
                        points = points,
                        loopMode = loopOverride ?: LoopMode.STOP,
                        speedKmh = speedOverride
                    )
                )
                val code = if (res.ok) HttpStatusCode.OK else HttpStatusCode.BadRequest
                call.respondText(
                    JSONObject().put("ok", res.ok).put("route", routeName).put("point_count", points.size).put("message", res.message).toString(),
                    ContentType.Application.Json,
                    code
                )
                return@post
            }

            val routeId = body.optLong("route_id", -1L)
            val route = if (routeId > 0L) routesRepository.getById(routeId) else null
            if (route == null) {
                respondJsonError(call, HttpStatusCode.NotFound, "Route not found")
                return@post
            }
            val res = dispatcher.dispatch(SpoofCommand.StartRouteById(routeId, speedOverride, loopOverride, "LOCAL_API"))
            val code = if (res.ok) HttpStatusCode.OK else HttpStatusCode.BadRequest
            call.respondText(
                JSONObject().put("ok", res.ok).put("route", route.name).put("message", res.message).toString(),
                ContentType.Application.Json,
                code
            )
        }

        post("/api/route/stop") {
            if (!guardRequest(call, requireJsonBody = true)) return@post
            val res = dispatcher.dispatch(SpoofCommand.StopRoute)
            call.respondText(JSONObject().put("ok", res.ok).put("message", res.message).toString(), ContentType.Application.Json)
        }

        post("/api/route/scrub") {
            if (!guardRequest(call, requireJsonBody = true)) return@post
            val body = parseJsonBody(call) ?: return@post respondJsonError(call, HttpStatusCode.BadRequest, "Invalid JSON")
            val fraction = body.optDouble("fraction", Double.NaN)
            val res = dispatcher.dispatch(SpoofCommand.ScrubRoute(fraction))
            val code = if (res.ok) HttpStatusCode.OK else HttpStatusCode.BadRequest
            call.respondText(JSONObject().put("ok", res.ok).put("message", res.message).toString(), ContentType.Application.Json, code)
        }

        get("/api/playlists") {
            if (!guardRequest(call, requireJsonBody = false)) return@get
            val pls = playlistsRepository?.getAll().orEmpty()
            val allSteps = playlistsRepository?.getAllSteps().orEmpty().groupBy { it.playlistId }
            val arr = JSONArray()
            pls.forEach { pl ->
                arr.put(
                    JSONObject()
                        .put("id", pl.id)
                        .put("name", pl.name)
                        .put("loop", pl.loopPlaylist)
                        .put("step_count", allSteps[pl.id]?.size ?: 0)
                )
            }
            call.respondText(arr.toString(), ContentType.Application.Json)
        }

        post("/api/playlist/start") {
            if (!guardRequest(call, requireJsonBody = true)) return@post
            val body = parseJsonBody(call) ?: return@post respondJsonError(call, HttpStatusCode.BadRequest, "Invalid JSON")
            val playlistId = body.optLong("playlist_id", -1L)
            if (playlistId <= 0L) {
                return@post respondJsonError(call, HttpStatusCode.BadRequest, "Invalid playlist_id")
            }
            val res = dispatcher.dispatch(SpoofCommand.StartPlaylistById(playlistId, sourceType = "LOCAL_API"))
            val code = if (res.ok) HttpStatusCode.OK else HttpStatusCode.BadRequest
            call.respondText(JSONObject().put("ok", res.ok).put("message", res.message).toString(), ContentType.Application.Json, code)
        }

        post("/api/playlist/stop") {
            if (!guardRequest(call, requireJsonBody = true)) return@post
            val res = dispatcher.dispatch(SpoofCommand.StopPlaylist)
            call.respondText(JSONObject().put("ok", res.ok).put("message", res.message).toString(), ContentType.Application.Json)
        }

        post("/api/patrol/start") {
            if (!guardRequest(call, requireJsonBody = true)) return@post
            val body = parseJsonBody(call) ?: return@post respondJsonError(call, HttpStatusCode.BadRequest, "Invalid JSON")
            val lat = body.optDouble("lat", Double.NaN)
            val lng = body.optDouble("lng", Double.NaN)
            val radius = body.optDouble("radius_meters", 500.0)
            val speed = if (body.has("speed_kmh")) body.optDouble("speed_kmh", Double.NaN).takeIf { it.isFinite() } else null
            val name = body.optString("name", "Geofence Patrol")
            val res = dispatcher.dispatch(SpoofCommand.StartPatrol(lat, lng, radius, speed, name))
            val code = if (res.ok) HttpStatusCode.OK else HttpStatusCode.BadRequest
            call.respondText(JSONObject().put("ok", res.ok).put("message", res.message).toString(), ContentType.Application.Json, code)
        }

        get("/api/favorites") {
            if (!guardRequest(call, requireJsonBody = false)) return@get
            val favs = database.favoriteDao().getAll()
            val arr = JSONArray()
            favs.forEach {
                arr.put(
                    JSONObject()
                        .put("id", it.id)
                        .put("name", it.name)
                        .put("lat", it.lat)
                        .put("lng", it.lng)
                        .put("colorHex", it.colorHex)
                        .put("tags", it.tagsCsv)
                )
            }
            call.respondText(arr.toString(), ContentType.Application.Json)
        }

        get("/api/routes") {
            if (!guardRequest(call, requireJsonBody = false)) return@get
            val routes = routesRepository.getAll()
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

        get("/api/profiles") {
            if (!guardRequest(call, requireJsonBody = false)) return@get
            val profiles = profilesRepository.getAll()
            val arr = JSONArray()
            profiles.forEach {
                arr.put(
                    JSONObject()
                        .put("id", it.id)
                        .put("name", it.name)
                        .put("subtitle", it.subtitle)
                        .put("polling_ms", it.pollingRateMs)
                        .put("speed_kmh", it.defaultSpeedKmh)
                        .put("built_in", it.isBuiltIn)
                )
            }
            call.respondText(arr.toString(), ContentType.Application.Json)
        }

        post("/api/profile/apply") {
            if (!guardRequest(call, requireJsonBody = true)) return@post
            val body = parseJsonBody(call) ?: return@post respondJsonError(call, HttpStatusCode.BadRequest, "Invalid JSON")
            val id = body.optLong("profile_id", -1L)
            val name = body.optString("name").orEmpty()
            val res = when {
                id > 0L -> dispatcher.dispatch(SpoofCommand.ApplyProfileById(id))
                name.isNotBlank() -> dispatcher.dispatch(SpoofCommand.ApplyProfileByName(name))
                else -> return@post respondJsonError(call, HttpStatusCode.BadRequest, "Specify profile_id or name")
            }
            val code = if (res.ok) HttpStatusCode.OK else HttpStatusCode.NotFound
            call.respondText(JSONObject().put("ok", res.ok).put("message", res.message).toString(), ContentType.Application.Json, code)
        }

        webSocket("/ws") {
            if (!isAllowedHost(call) || !isAllowedOrigin(call)) {
                close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Forbidden Host/Origin"))
                return@webSocket
            }

            // Authenticate via Bearer header OR first-frame {"cmd":"auth","token":"..."} (no query-string token!)
            var authenticated = isAuthorizedToken(extractBearer(call))
            if (!authenticated) {
                val authFrame = withTimeoutOrNull(5000L) {
                    incoming.receive() as? Frame.Text
                }
                val authObj = authFrame?.readText()?.let { runCatching { JSONObject(it) }.getOrNull() }
                if (authObj?.optString("cmd") == "auth" && isAuthorizedToken(authObj.optString("token"))) {
                    authenticated = true
                    send(Frame.Text(JSONObject().put("ok", true).put("event", "authenticated").toString()))
                } else {
                    send(Frame.Text(JSONObject().put("ok", false).put("error", "Unauthorized").toString()))
                    close(CloseReason(CloseReason.Codes.VIOLATED_POLICY, "Unauthorized"))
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
                        val ack = handleWsCommand(frame.readText(), dispatcher)
                        send(Frame.Text(ack.toString()))
                    }
                }
            } finally {
                pusher.cancel()
            }
        }
    }
}

private suspend fun handleWsCommand(raw: String, dispatcher: SpoofingCommandDispatcher): JSONObject {
    val obj = runCatching { JSONObject(raw) }.getOrNull()
        ?: return JSONObject().put("ok", false).put("error", "Invalid JSON")
    val cmd = obj.optString("cmd")
    val res = when (cmd) {
        "teleport" -> dispatcher.dispatch(
            SpoofCommand.Teleport(
                lat = obj.optDouble("lat", Double.NaN),
                lng = obj.optDouble("lng", Double.NaN),
                name = obj.optString("name"),
                sourceType = "WEBSOCKET"
            )
        )
        "move" -> dispatcher.dispatch(
            SpoofCommand.MoveVector(
                bearingDegrees = obj.optDouble("bearing", Double.NaN),
                distanceMeters = obj.optDouble("distance_meters", 15.0)
            )
        )
        "speed" -> dispatcher.dispatch(
            SpoofCommand.SetSpeed(obj.optDouble("speed_kmh", Double.NaN))
        )
        "scrub" -> dispatcher.dispatch(
            SpoofCommand.ScrubRoute(obj.optDouble("fraction", Double.NaN))
        )
        "route_start" -> dispatcher.dispatch(
            SpoofCommand.StartRouteById(obj.optLong("route_id", -1L), sourceType = "WEBSOCKET")
        )
        "route_stop" -> dispatcher.dispatch(SpoofCommand.StopRoute)
        "playlist_start" -> dispatcher.dispatch(
            SpoofCommand.StartPlaylistById(obj.optLong("playlist_id", -1L), sourceType = "WEBSOCKET")
        )
        "playlist_stop" -> dispatcher.dispatch(SpoofCommand.StopPlaylist)
        "pause" -> dispatcher.dispatch(SpoofCommand.Pause)
        "resume" -> dispatcher.dispatch(SpoofCommand.Resume)
        "stop" -> dispatcher.dispatch(SpoofCommand.Stop)
        else -> return JSONObject().put("ok", false).put("error", "Unknown command: $cmd")
    }
    return JSONObject().put("ok", res.ok).put("cmd", cmd).put("message", res.message)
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
        put("route_remaining_m", t.routeRemainingMeters)
        put("playlist_name", t.activePlaylistName)
        put("playlist_step_index", t.activePlaylistStepIndex)
        put("playlist_step_count", t.activePlaylistStepCount)
        put("playlist_step_label", t.activePlaylistStepLabel)
        val activePts = SpoofingStateHolder.activeRoutePoints.value
        val routeArr = JSONArray()
        val step = if (activePts.size > 200) (activePts.size / 200).coerceAtLeast(1) else 1
        var idx = 0
        while (idx < activePts.size) {
            val pt = activePts[idx]
            routeArr.put(JSONArray().put(pt.lat).put(pt.lng))
            idx += step
        }
        put("active_route", routeArr)
        put("tick", t.tickCount)
    }
}

private fun buildWebRemoteHtml(): String = """
<!DOCTYPE html>
<html lang="en">
<head>
<meta charset="utf-8"/>
<meta name="viewport" content="width=device-width,initial-scale=1"/>
<title>GhostPin Remote</title>
<style>
  * { box-sizing:border-box; }
  body { margin:0; font-family:system-ui,-apple-system,sans-serif; background:#000; color:#e2e8f0; display:flex; justify-content:center; padding:16px; }
  .wrap { width:100%; max-width:920px; display:grid; grid-template-columns:1fr 1fr; gap:14px; }
  @media (max-width:760px) { .wrap { grid-template-columns:1fr; } }
  .card { background:#0c141d; border:1px solid #1f3344; border-radius:16px; padding:16px; }
  h1 { margin:0 0 4px; font-size:20px; color:#00d4aa; }
  h2 { margin:0 0 8px; font-size:14px; color:#38bdf8; }
  .sub { font-size:12px; color:#94a3b8; margin-bottom:10px; }
  .mono { font-family:ui-monospace,monospace; background:#050a0f; border:1px solid #1b2c3a; padding:10px; border-radius:10px; font-size:12px; white-space:pre-line; }
  label { display:block; font-size:11px; color:#94a3b8; margin-top:10px; }
  input, select { width:100%; background:#071018; border:1px solid #263e52; color:#fff; border-radius:8px; padding:7px 10px; margin-top:4px; }
  .row { display:flex; gap:8px; margin-top:8px; align-items:center; }
  button { flex:1; border:0; border-radius:10px; padding:9px; font-weight:600; cursor:pointer; background:#00d4aa; color:#041214; font-size:12px; }
  button.sec { background:#1e293b; color:#e2e8f0; }
  button.danger { background:#ef4444; color:#fff; }
  .dpad { display:grid; grid-template-columns:repeat(3,1fr); gap:6px; margin-top:10px; }
  canvas { width:100%; height:260px; background:#071018; border:1px solid #263e52; border-radius:12px; cursor:crosshair; }
  #leafletMap { width:100%; height:260px; border:1px solid #263e52; border-radius:12px; background:#071018; }
  .hidden { display:none !important; }
  .list { max-height:150px; overflow:auto; display:flex; flex-direction:column; gap:6px; margin-top:6px; }
  .item { display:flex; justify-content:space-between; align-items:center; background:#071018; border:1px solid #1b2c3a; padding:6px 10px; border-radius:8px; font-size:12px; }
  .item button { flex:0 0 auto; padding:5px 10px; }
  .msg { font-size:11px; color:#fbbf24; margin-top:6px; min-height:14px; }
</style>
<link rel="stylesheet" href="https://unpkg.com/leaflet@1.9.4/dist/leaflet.css" crossorigin="anonymous"/>
</head>
<body>
<div class="wrap">
  <div class="card">
    <h1>GhostPin Remote</h1>
    <div class="sub">Secured HTTP / WebSocket Controller</div>
    <div class="mono" id="status">Enter bearer token & connect...</div>
    <label>Bearer Token (required)</label>
    <div class="row">
      <input id="tok" type="password" placeholder="Paste API token from Auto tab"/>
      <button style="flex:0 0 90px" onclick="connectAll()">Connect</button>
    </div>
    <div class="msg" id="msg"></div>
    <div class="row">
      <input id="lat" placeholder="Latitude (e.g. 35.6762)"/>
      <input id="lng" placeholder="Longitude (e.g. 139.6503)"/>
    </div>
    <div class="row">
      <button onclick="teleportInput()">Teleport</button>
      <button class="sec" onclick="post('/api/pause',{})">Pause</button>
      <button class="sec" onclick="post('/api/resume',{})">Resume</button>
    </div>
    <div class="row">
      <button class="danger" onclick="post('/api/stop',{})">Emergency Kill Stop</button>
    </div>
    <label>Speed: <span id="spdVal">5.0</span> km/h</label>
    <input id="spd" type="range" min="1" max="140" step="0.5" value="5" oninput="spdVal.textContent=this.value" onchange="post('/api/speed',{speed_kmh:parseFloat(this.value)})"/>
    <label>Route Scrubber: <span id="scrVal">0</span>%</label>
    <div class="row">
      <input id="scr" type="range" min="0" max="100" value="0" oninput="scrVal.textContent=this.value" onchange="post('/api/route/scrub',{fraction:parseFloat(this.value)/100})"/>
      <button class="sec" style="flex:0 0 90px" onclick="post('/api/route/stop',{})">Stop Route</button>
    </div>
    <div class="dpad">
      <div></div><button class="sec" onclick="move(0)">▲ N</button><div></div>
      <button class="sec" onclick="move(270)">◀ W</button>
      <button class="sec" onclick="move(180)">▼ S</button>
      <button class="sec" onclick="move(90)">▶ E</button>
    </div>
  </div>
  <div class="card">
    <div class="row" style="margin-top:0;justify-content:space-between">
      <h2 style="margin:0">Interactive Map</h2>
      <div class="row" style="margin-top:0;flex:0 0 auto">
        <button class="sec" id="modeBtn" onclick="toggleMapMode()">Offline Grid</button>
        <button class="sec" id="drawBtn" onclick="toggleDrawMode()">Draw Route</button>
      </div>
    </div>
    <div id="leafletMap"></div>
    <canvas id="mapCanvas" width="420" height="260" class="hidden"></canvas>
    <div id="drawControls" class="row hidden">
      <select id="drawLoop" style="flex:1;margin-top:0">
        <option value="STOP">Stop</option>
        <option value="LOOP">Loop</option>
        <option value="PING_PONG">Ping-Pong</option>
      </select>
      <button class="sec" onclick="undoDraw()">Undo</button>
      <button class="sec" onclick="clearDraw()">Clear</button>
      <button onclick="startDrawnRoute()">Start (<span id="drawCount">0</span>)</button>
    </div>
    <div class="sub" style="margin-top:6px" id="mapHint">Click map to teleport (or switch to Draw Route to sketch multi-point paths).</div>
    <h2 style="margin-top:10px">Favorites</h2>
    <div class="list" id="favs"></div>
    <h2 style="margin-top:10px">Saved Routes</h2>
    <div class="list" id="routes"></div>
    <h2 style="margin-top:10px">Profiles</h2>
    <div class="row">
      <select id="profiles"></select>
      <button style="flex:0 0 90px" onclick="applyProfile()">Apply</button>
    </div>
  </div>
</div>
<script src="https://unpkg.com/leaflet@1.9.4/dist/leaflet.js" crossorigin="anonymous"></script>
<script>
const tokEl = document.getElementById('tok');
tokEl.value = sessionStorage.getItem('gp_tok') || '';
let curLat = 37.7749, curLng = -122.4194, ws = null;
let useLeaflet = typeof L !== 'undefined';
let drawMode = false, drawnPoints = [], activeRouteCoords = [], cachedFavs = [];
let lmap = null, pinMarker = null, activeLine = null, drawLine = null, favLayer = null, drawMarkers = null;
const headers = () => ({'Content-Type':'application/json', 'Authorization':'Bearer ' + tokEl.value.trim()});
const showMsg = (m) => { document.getElementById('msg').textContent = m || ''; };
async function post(url, body) {
  try {
    const r = await fetch(url, {method:'POST', headers:headers(), body:JSON.stringify(body || {})});
    const d = await r.json();
    showMsg(d.ok ? (d.message || 'OK') : ('Error: ' + (d.error || d.message)));
    return d;
  } catch (e) { showMsg('Request error: ' + e.message); }
}
async function getJson(url) {
  const r = await fetch(url, {headers:headers()});
  if (!r.ok) throw new Error('HTTP ' + r.status);
  return r.json();
}
function initLeafletIfAvailable() {
  if (typeof L === 'undefined') { useLeaflet = false; applyMapView(); return; }
  if (lmap) return;
  try {
    lmap = L.map('leafletMap').setView([curLat, curLng], 14);
    L.tileLayer('https://tile.openstreetmap.org/{z}/{x}/{y}.png', {maxZoom:19, attribution:'© OSM'}).addTo(lmap);
    pinMarker = L.circleMarker([curLat, curLng], {radius:8, color:'#041612', fillColor:'#00f5c4', fillOpacity:1, weight:2}).addTo(lmap);
    activeLine = L.polyline([], {color:'#38bdf8', weight:4}).addTo(lmap);
    drawLine = L.polyline([], {color:'#fbbf24', weight:3, dashArray:'6,4'}).addTo(lmap);
    favLayer = L.layerGroup().addTo(lmap);
    drawMarkers = L.layerGroup().addTo(lmap);
    lmap.on('click', (e) => handleMapClick(e.latlng.lat, e.latlng.lng));
  } catch (_) {
    useLeaflet = false;
  }
  applyMapView();
}
function applyMapView() {
  const mapEl = document.getElementById('leafletMap');
  const canvasEl = document.getElementById('mapCanvas');
  const btn = document.getElementById('modeBtn');
  if (useLeaflet && lmap) {
    mapEl.classList.remove('hidden');
    canvasEl.classList.add('hidden');
    btn.textContent = 'Offline Grid';
    setTimeout(() => lmap.invalidateSize(), 50);
  } else {
    mapEl.classList.add('hidden');
    canvasEl.classList.remove('hidden');
    btn.textContent = (typeof L !== 'undefined') ? 'Street Map' : 'Grid (Offline)';
    drawGrid();
  }
}
function toggleMapMode() {
  if (typeof L === 'undefined') { showMsg('Leaflet unavailable offline; using coordinate grid.'); return; }
  useLeaflet = !useLeaflet;
  if (useLeaflet) initLeafletIfAvailable();
  applyMapView();
}
function toggleDrawMode() {
  drawMode = !drawMode;
  document.getElementById('drawBtn').textContent = drawMode ? 'Exit Draw' : 'Draw Route';
  document.getElementById('drawControls').classList.toggle('hidden', !drawMode);
  document.getElementById('mapHint').textContent = drawMode
    ? 'Click map to add route waypoints, then press Start.'
    : 'Click map to teleport (or switch to Draw Route to sketch multi-point paths).';
}
function handleMapClick(lat, lng) {
  if (drawMode) {
    drawnPoints.push({lat, lng});
    syncDrawOverlays();
    return;
  }
  document.getElementById('lat').value = lat.toFixed(6);
  document.getElementById('lng').value = lng.toFixed(6);
  post('/api/teleport', {lat, lng, name:'Web Map Pin'});
}
function syncDrawOverlays() {
  document.getElementById('drawCount').textContent = String(drawnPoints.length);
  if (drawLine && drawMarkers) {
    drawLine.setLatLngs(drawnPoints.map(p => [p.lat, p.lng]));
    drawMarkers.clearLayers();
    drawnPoints.forEach((p, i) => L.circleMarker([p.lat, p.lng], {radius:5, color:'#fff', fillColor:'#fbbf24', fillOpacity:1, weight:1}).bindTooltip(String(i+1)).addTo(drawMarkers));
  }
  drawGrid();
}
function undoDraw() { drawnPoints.pop(); syncDrawOverlays(); }
function clearDraw() { drawnPoints = []; syncDrawOverlays(); }
function startDrawnRoute() {
  if (drawnPoints.length < 2) { showMsg('Add at least 2 points to start a drawn route.'); return; }
  const loop = document.getElementById('drawLoop').value;
  const spd = parseFloat(document.getElementById('spd').value) || 5.0;
  post('/api/route/start', {name:'Web Drawn Route', points:drawnPoints, loop_mode:loop, speed_kmh:spd});
}
function syncLeafletData() {
  if (!lmap) return;
  pinMarker.setLatLng([curLat, curLng]);
  activeLine.setLatLngs(activeRouteCoords);
  favLayer.clearLayers();
  cachedFavs.forEach(f => {
    L.circleMarker([f.lat, f.lng], {radius:6, color:'#fff', fillColor:f.colorHex || '#fbbf24', fillOpacity:0.9, weight:1.5})
      .bindTooltip(f.name)
      .on('click', () => post('/api/teleport', {lat:f.lat, lng:f.lng, name:f.name}))
      .addTo(favLayer);
  });
}
function teleportInput() {
  const lat = parseFloat(document.getElementById('lat').value);
  const lng = parseFloat(document.getElementById('lng').value);
  if (!isNaN(lat) && !isNaN(lng)) post('/api/teleport', {lat, lng, name:'Web Remote'});
}
function move(brg) { post('/api/move', {bearing:brg, distance_meters:25}); }
function applyProfile() {
  const id = parseInt(document.getElementById('profiles').value, 10);
  if (!isNaN(id)) post('/api/profile/apply', {profile_id:id});
}
function drawGrid() {
  const c = document.getElementById('mapCanvas'), ctx = c.getContext('2d');
  ctx.fillStyle = '#071018'; ctx.fillRect(0, 0, c.width, c.height);
  ctx.strokeStyle = '#172b3c'; ctx.lineWidth = 1;
  for (let x = 0; x <= c.width; x += 42) { ctx.beginPath(); ctx.moveTo(x, 0); ctx.lineTo(x, c.height); ctx.stroke(); }
  for (let y = 0; y <= c.height; y += 40) { ctx.beginPath(); ctx.moveTo(0, y); ctx.lineTo(c.width, y); ctx.stroke(); }
  const toXY = (lat, lng) => [((lng - curLng) / 0.02 + 0.5) * c.width, (0.5 - (lat - curLat) / 0.02) * c.height];
  if (activeRouteCoords.length >= 2) {
    ctx.strokeStyle = '#38bdf8'; ctx.lineWidth = 2.5; ctx.beginPath();
    activeRouteCoords.forEach((pt, i) => { const [x,y] = toXY(pt[0], pt[1]); if (i===0) ctx.moveTo(x,y); else ctx.lineTo(x,y); });
    ctx.stroke();
  }
  if (drawnPoints.length >= 2) {
    ctx.strokeStyle = '#fbbf24'; ctx.lineWidth = 2; ctx.beginPath();
    drawnPoints.forEach((p, i) => { const [x,y] = toXY(p.lat, p.lng); if (i===0) ctx.moveTo(x,y); else ctx.lineTo(x,y); });
    ctx.stroke();
  }
  ctx.fillStyle = '#00f5c4'; ctx.beginPath(); ctx.arc(c.width/2, c.height/2, 6, 0, Math.PI*2); ctx.fill();
  ctx.fillStyle = '#94a3b8'; ctx.font = '11px monospace';
  ctx.fillText(curLat.toFixed(5) + ', ' + curLng.toFixed(5), 10, 18);
}
document.getElementById('mapCanvas').addEventListener('click', (ev) => {
  const r = ev.target.getBoundingClientRect();
  const nx = (ev.clientX - r.left) / r.width - 0.5;
  const ny = 0.5 - (ev.clientY - r.top) / r.height;
  handleMapClick(curLat + ny * 0.02, curLng + nx * 0.02);
});
async function loadLists() {
  try {
    const [favs, routes, profiles] = await Promise.all([
      getJson('/api/favorites'), getJson('/api/routes'), getJson('/api/profiles')
    ]);
    cachedFavs = favs;
    syncLeafletData();
    const fe = document.getElementById('favs'); fe.innerHTML = '';
    favs.forEach(f => {
      const div = document.createElement('div'); div.className = 'item';
      const span = document.createElement('span'); span.textContent = f.name;
      const btn = document.createElement('button'); btn.textContent = 'Go';
      btn.onclick = () => post('/api/teleport', {lat:f.lat, lng:f.lng, name:f.name});
      div.append(span, btn); fe.append(div);
    });
    const re = document.getElementById('routes'); re.innerHTML = '';
    routes.forEach(rt => {
      const div = document.createElement('div'); div.className = 'item';
      const span = document.createElement('span'); span.textContent = rt.name + ' (' + Math.round(rt.distance_meters) + 'm)';
      const btn = document.createElement('button'); btn.textContent = 'Play';
      btn.onclick = () => post('/api/route/start', {route_id:rt.id});
      div.append(span, btn); re.append(div);
    });
    const pe = document.getElementById('profiles'); pe.innerHTML = '';
    profiles.forEach(p => {
      const opt = document.createElement('option'); opt.value = p.id; opt.textContent = p.name;
      pe.append(opt);
    });
  } catch (e) { showMsg('Auth failed or server unreachable: ' + e.message); }
}
function connectWs() {
  if (ws) { try { ws.close(); } catch(_){} }
  const proto = location.protocol === 'https:' ? 'wss:' : 'ws:';
  ws = new WebSocket(proto + '//' + location.host + '/ws');
  ws.onopen = () => ws.send(JSON.stringify({cmd:'auth', token:tokEl.value.trim()}));
  ws.onmessage = (e) => {
    const d = JSON.parse(e.data);
    if (d.event === 'authenticated') { showMsg('Connected'); return; }
    if (!d.ok) { showMsg(d.error || 'Auth error'); return; }
    if (d.lat) curLat = Number(d.lat);
    if (d.lng) curLng = Number(d.lng);
    if (Array.isArray(d.active_route)) activeRouteCoords = d.active_route;
    syncLeafletData();
    drawGrid();
    document.getElementById('status').textContent =
      'STATUS: ' + d.status + ' | MOCK: ' + (d.mock_active ? 'ON':'OFF') + '\n' +
      'LAT/LNG: ' + curLat.toFixed(6) + ', ' + curLng.toFixed(6) + '\n' +
      'ALT: ' + Number(d.alt).toFixed(1) + 'm | ACC: ±' + Number(d.accuracy_m).toFixed(1) + 'm\n' +
      'SPD: ' + Number(d.speed_kmh).toFixed(1) + ' km/h | BRG: ' + Math.round(d.bearing_deg) + '°\n' +
      'TICK: #' + d.tick + ' | CD: ' + d.cooldown_remaining_s + 's';
    const pct = Math.round((Number(d.route_progress) || 0) * 100);
    document.getElementById('scr').value = pct;
    document.getElementById('scrVal').textContent = pct;
  };
  ws.onclose = () => {};
}
function connectAll() {
  sessionStorage.setItem('gp_tok', tokEl.value.trim());
  loadLists();
  connectWs();
}
initLeafletIfAvailable();
drawGrid();
if (tokEl.value.trim()) connectAll();
</script>
</body>
</html>
""".trimIndent()
