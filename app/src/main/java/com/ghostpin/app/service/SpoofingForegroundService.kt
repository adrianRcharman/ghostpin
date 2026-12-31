package com.ghostpin.app.service

import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.ghostpin.app.GhostPinApp
import com.ghostpin.app.data.db.HistoryEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.SpeedPreset
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.model.TelemetrySnapshot
import com.ghostpin.app.domain.realism.RealismConfig
import com.ghostpin.app.domain.realism.RealismEngine
import com.ghostpin.app.domain.safety.CooldownCalculator
import com.ghostpin.app.engine.CompassHeadingProvider
import com.ghostpin.app.engine.JoystickVectorSource
import com.ghostpin.app.engine.MockLocationChecker
import com.ghostpin.app.engine.MockLocationEngine
import com.ghostpin.app.engine.RouteSimulationEngine
import com.ghostpin.app.overlay.JoystickOverlayController
import com.ghostpin.app.overlay.TelemetryHudController
import com.ghostpin.app.widget.TeleportWidgetProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

class SpoofingForegroundService : LifecycleService() {

    private lateinit var app: GhostPinApp
    private lateinit var mockEngine: MockLocationEngine
    private lateinit var realismEngine: RealismEngine
    private lateinit var routeEngine: RouteSimulationEngine
    private lateinit var compassProvider: CompassHeadingProvider
    private lateinit var joystickOverlay: JoystickOverlayController
    private lateinit var hudOverlay: TelemetryHudController

    private var wakeLock: PowerManager.WakeLock? = null
    private var tickJob: Job? = null
    private var settings: AppSettings = AppSettings()

    private var status: SpoofStatus = SpoofStatus.IDLE
    private var currentBasePin: GeoPoint? = null
    private var currentPinName: String = ""
    private var lastBearing: Float = 0f
    private var lastSpeedMps: Float = 0f
    private var currentTerrainAltitude: Double = 15.0
    private var tickCount: Long = 0L
    private var activeSpeedKmh: Double = 5.0
    private var lastElevationFetchPin: GeoPoint? = null
    private var lastJumpDistanceMeters: Double = 0.0
    private var lastError: String? = null
    private var currentSpeedPresetIndex = 0
    private val presetsOrder = listOf(SpeedPreset.WALK, SpeedPreset.JOG, SpeedPreset.BIKE, SpeedPreset.DRIVE)

    override fun onCreate() {
        super.onCreate()
        app = application as GhostPinApp
        mockEngine = MockLocationEngine(this)
        realismEngine = RealismEngine()
        routeEngine = RouteSimulationEngine()
        compassProvider = CompassHeadingProvider(this)
        NotificationHelper.ensureChannels(this)

        joystickOverlay = JoystickOverlayController(
            context = this,
            onCycleSpeedPreset = {
                currentSpeedPresetIndex = (currentSpeedPresetIndex + 1) % presetsOrder.size
                val preset = presetsOrder[currentSpeedPresetIndex]
                activeSpeedKmh = preset.kmh
                lifecycleScope.launch {
                    app.settingsRepository.update { it.copy(defaultSpeedKmh = preset.kmh) }
                }
                pushOverlayConfigs()
            },
            onToggleCompass = { enabled ->
                lifecycleScope.launch {
                    app.settingsRepository.update { it.copy(compassModeEnabled = enabled) }
                }
            },
            onToggleMode = { mode ->
                lifecycleScope.launch {
                    app.settingsRepository.update { it.copy(joystickMode = mode) }
                }
            },
            onEmergencyStop = {
                performKillSwitch()
            },
            onClose = {
                SpoofingStateHolder.setJoystickVisible(false)
            }
        )

        hudOverlay = TelemetryHudController(this)

        lifecycleScope.launch {
            app.settingsRepository.settingsFlow.collect { s ->
                val wasDiscreet = settings.discreetNotification
                val wasCompass = settings.compassModeEnabled
                settings = s
                activeSpeedKmh = s.defaultSpeedKmh
                if (s.compassModeEnabled && !wasCompass && status != SpoofStatus.IDLE) {
                    compassProvider.start()
                } else if (!s.compassModeEnabled && wasCompass) {
                    compassProvider.stop()
                }
                if (s.discreetNotification != wasDiscreet && status != SpoofStatus.IDLE) {
                    updateNotification()
                }
                pushOverlayConfigs()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val action = intent?.action ?: return START_STICKY

        when (action) {
            ACTION_START, ACTION_TELEPORT -> {
                val lat = intent.getDoubleExtra(EXTRA_LAT, settings.lastLat)
                val lng = intent.getDoubleExtra(EXTRA_LNG, settings.lastLng)
                val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
                val sourceType = intent.getStringExtra(EXTRA_SOURCE_TYPE) ?: "TELEPORT"
                startOrTeleport(GeoPoint(lat, lng, settings.manualAltitudeMeters), name, sourceType)
            }
            ACTION_PAUSE -> {
                when (status) {
                    SpoofStatus.ACTIVE -> status = SpoofStatus.PAUSED
                    SpoofStatus.ROUTE_PLAYING -> {
                        routeEngine.pause()
                        status = SpoofStatus.ROUTE_PAUSED
                    }
                    else -> Unit
                }
                updateSnapshotAndNotification(0f, lastBearing)
            }
            ACTION_RESUME -> {
                when (status) {
                    SpoofStatus.PAUSED -> status = SpoofStatus.ACTIVE
                    SpoofStatus.ROUTE_PAUSED -> {
                        routeEngine.resume()
                        status = SpoofStatus.ROUTE_PLAYING
                    }
                    else -> Unit
                }
                updateSnapshotAndNotification(lastSpeedMps, lastBearing)
            }
            ACTION_KILL_SWITCH, ACTION_STOP -> {
                performKillSwitch()
            }
            ACTION_START_ROUTE -> {
                val routeName = intent.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { "Route" }
                val pointsJson = intent.getStringExtra(EXTRA_ROUTE_POINTS_JSON).orEmpty()
                val loopModeStr = intent.getStringExtra(EXTRA_LOOP_MODE) ?: LoopMode.STOP.name
                val speedKmh = intent.getDoubleExtra(EXTRA_SPEED_KMH, settings.defaultSpeedKmh)
                val loopMode = runCatching { LoopMode.valueOf(loopModeStr) }.getOrDefault(LoopMode.STOP)
                val points = runCatching {
                    Json.decodeFromString(ListSerializer(GeoPoint.serializer()), pointsJson)
                }.getOrDefault(emptyList())
                if (points.size >= 2) {
                    activeSpeedKmh = speedKmh
                    startRoute(routeName, points, loopMode)
                }
            }
            ACTION_SCRUB_ROUTE -> {
                val fraction = intent.getDoubleExtra(EXTRA_ROUTE_FRACTION, 0.0)
                val sample = routeEngine.scrubTo(fraction)
                if (sample != null) {
                    currentBasePin = sample.point
                    lastBearing = sample.bearingDegrees.toFloat()
                    updateSnapshotAndNotification(lastSpeedMps, lastBearing)
                }
            }
            ACTION_STOP_ROUTE -> {
                routeEngine.stop()
                SpoofingStateHolder.updateActiveRoutePoints(emptyList())
                if (currentBasePin != null && status != SpoofStatus.IDLE) {
                    status = SpoofStatus.ACTIVE
                    updateSnapshotAndNotification(0f, lastBearing)
                }
            }
            ACTION_SET_SPEED -> {
                val kmh = intent.getDoubleExtra(EXTRA_SPEED_KMH, settings.defaultSpeedKmh).coerceIn(0.5, 250.0)
                activeSpeedKmh = kmh
                lifecycleScope.launch {
                    app.settingsRepository.update { it.copy(defaultSpeedKmh = kmh) }
                }
            }
            ACTION_MOVE_VECTOR -> {
                val bearing = intent.getFloatExtra(EXTRA_BEARING, 0f)
                val distance = intent.getDoubleExtra(EXTRA_DISTANCE_METERS, 10.0)
                currentBasePin?.let { curr ->
                    val next = GeoMath.offsetPoint(curr, distance, bearing.toDouble())
                    currentBasePin = next
                    lastBearing = bearing
                    pushSingleFix(next, (activeSpeedKmh / 3.6).toFloat(), bearing)
                }
            }
            ACTION_TOGGLE_JOYSTICK -> {
                val show = intent.getBooleanExtra(EXTRA_SHOW, !joystickOverlay.isShowing)
                if (show) {
                    if (MockLocationChecker.hasOverlayPermission(this)) {
                        joystickOverlay.show()
                        SpoofingStateHolder.setJoystickVisible(true)
                        pushOverlayConfigs()
                    }
                } else {
                    joystickOverlay.hide()
                    SpoofingStateHolder.setJoystickVisible(false)
                }
            }
            ACTION_TOGGLE_HUD -> {
                val show = intent.getBooleanExtra(EXTRA_SHOW, !hudOverlay.isShowing)
                if (show) {
                    if (MockLocationChecker.hasOverlayPermission(this)) {
                        hudOverlay.show()
                        SpoofingStateHolder.setHudVisible(true)
                        hudOverlay.update(SpoofingStateHolder.telemetry.value, settings.speedUnit)
                    }
                } else {
                    hudOverlay.hide()
                    SpoofingStateHolder.setHudVisible(false)
                }
            }
            ACTION_START_LOCAL_API -> {
                app.localApiServer.start(settings)
            }
            ACTION_STOP_LOCAL_API -> {
                app.localApiServer.stop()
            }
        }
        return START_STICKY
    }

    private fun startOrTeleport(pin: GeoPoint, name: String, sourceType: String) {
        val prev = currentBasePin
        val jumpDist = if (prev != null) GeoMath.haversineDistanceMeters(prev, pin) else 0.0
        lastJumpDistanceMeters = jumpDist

        // Stop any running route on manual teleport
        if (routeEngine.isRunning) {
            routeEngine.stop()
            SpoofingStateHolder.updateActiveRoutePoints(emptyList())
        }

        currentBasePin = pin
        currentPinName = name.ifBlank { String.format("%.4f, %.4f", pin.lat, pin.lng) }
        status = SpoofStatus.ACTIVE
        lastError = null

        promoteToForeground()
        acquireWakeLockIfEnabled()

        if (settings.compassModeEnabled) compassProvider.start()

        val startRes = mockEngine.startProviders()
        if (startRes.isFailure) {
            lastError = startRes.exceptionOrNull()?.message ?: "Failed to start mock location provider"
        }

        // Update cooldown & travel time estimates
        if (jumpDist > 50.0) {
            val est = CooldownCalculator.estimateTravelTimes(jumpDist)
            SpoofingStateHolder.updateTravelEstimate(est)
            if (settings.cooldownEnabled) {
                SpoofingStateHolder.updateCooldown(CooldownCalculator.createCooldownState(jumpDist))
            }
        }

        // Persist last active pin & log history
        lifecycleScope.launch {
            app.settingsRepository.update {
                it.copy(
                    lastLat = pin.lat,
                    lastLng = pin.lng,
                    lastName = currentPinName,
                    wasActiveBeforeShutdown = true
                )
            }
            app.database.historyDao().insert(
                HistoryEntity(
                    name = currentPinName,
                    lat = pin.lat,
                    lng = pin.lng,
                    type = sourceType,
                    distanceJumpedMeters = jumpDist
                )
            )
            // Fetch ground elevation + VPN mismatch check in background
            fetchElevationIfNeeded(pin, force = true)
            if (settings.vpnMismatchCheckEnabled) {
                val mismatch = app.ipLocationChecker.checkMismatch(pin.lat, pin.lng)
                SpoofingStateHolder.updateVpnMismatch(mismatch)
            }
        }

        // Emit immediate fix & start ticker loop
        pushSingleFix(pin, 0f, lastBearing)
        ensureTickerLoop()
        SpoofTileService.requestTileUpdate(this)
        TeleportWidgetProvider.refreshAll(this)
    }

    private fun startRoute(name: String, points: List<GeoPoint>, mode: LoopMode) {
        if (!routeEngine.loadAndStart(name, points, mode)) return
        SpoofingStateHolder.updateActiveRoutePoints(points)
        val first = points.first()
        currentBasePin = first
        currentPinName = name
        status = SpoofStatus.ROUTE_PLAYING
        lastError = null

        promoteToForeground()
        acquireWakeLockIfEnabled()

        val startRes = mockEngine.startProviders()
        if (startRes.isFailure) {
            lastError = startRes.exceptionOrNull()?.message
        }

        lifecycleScope.launch {
            app.settingsRepository.update {
                it.copy(lastLat = first.lat, lastLng = first.lng, lastName = name, wasActiveBeforeShutdown = true)
            }
            app.database.historyDao().insert(
                HistoryEntity(
                    name = "Route: $name",
                    lat = first.lat,
                    lng = first.lng,
                    type = "ROUTE",
                    distanceJumpedMeters = routeEngine.totalDistanceMeters
                )
            )
            fetchElevationIfNeeded(first, force = true)
        }

        ensureTickerLoop()
        SpoofTileService.requestTileUpdate(this)
        TeleportWidgetProvider.refreshAll(this)
    }

    private fun ensureTickerLoop() {
        if (tickJob?.isActive == true) return
        tickJob = lifecycleScope.launch {
            var lastTickMs = System.currentTimeMillis()
            while (isActive && status != SpoofStatus.IDLE) {
                val now = System.currentTimeMillis()
                val dtMs = (now - lastTickMs).coerceIn(50L, 5000L)
                lastTickMs = now

                val basePin = currentBasePin
                if (basePin != null) {
                    when (status) {
                        SpoofStatus.ROUTE_PLAYING -> {
                            val res = routeEngine.tick(
                                deltaTimeMs = dtMs,
                                baseSpeedMps = activeSpeedKmh / 3.6,
                                turnSlowdownsEnabled = settings.turnSlowdownsEnabled,
                                stopPausesEnabled = settings.stopPausesEnabled,
                                intersectionPauseSeconds = settings.intersectionPauseSeconds
                            )
                            if (res != null) {
                                currentBasePin = res.sample.point
                                lastBearing = res.sample.bearingDegrees.toFloat()
                                lastSpeedMps = res.speedMps
                                pushSingleFix(res.sample.point, res.speedMps, lastBearing)
                                if (res.completed) {
                                    status = SpoofStatus.ACTIVE
                                    updateSnapshotAndNotification(0f, lastBearing)
                                }
                            }
                        }
                        SpoofStatus.ACTIVE -> {
                            val joy = JoystickVectorSource.vector.value
                            if (joy.isMoving) {
                                val headingOffset = if (settings.compassModeEnabled) {
                                    compassProvider.azimuthDegrees.value.toDouble()
                                } else {
                                    0.0
                                }
                                val worldBearing = GeoMath.normalizeAngle(joy.screenAngleDegrees + headingOffset)
                                val sprintMult = if (joy.isSprinting) 2.0 else 1.0
                                val speedMps = (activeSpeedKmh / 3.6) * joy.magnitude * sprintMult
                                val stepMeters = speedMps * (dtMs / 1000.0)
                                val next = GeoMath.offsetPoint(basePin, stepMeters, worldBearing)
                                currentBasePin = next
                                lastBearing = worldBearing.toFloat()
                                lastSpeedMps = speedMps.toFloat()
                                pushSingleFix(next, speedMps.toFloat(), lastBearing)
                            } else {
                                lastSpeedMps = 0f
                                pushSingleFix(basePin, 0f, lastBearing)
                            }
                        }
                        SpoofStatus.PAUSED, SpoofStatus.ROUTE_PAUSED -> {
                            // Keep alive without emitting movement
                            updateSnapshotAndNotification(0f, lastBearing)
                        }
                        SpoofStatus.IDLE -> break
                    }

                    // Periodically refresh terrain elevation after >150m displacement
                    currentBasePin?.let { p ->
                        val prevElev = lastElevationFetchPin
                        if (prevElev == null || GeoMath.haversineDistanceMeters(prevElev, p) > 150.0) {
                            launch { fetchElevationIfNeeded(p, force = false) }
                        }
                    }
                }

                delay(settings.pollingRateMs.coerceIn(100L, 5000L))
            }
        }
    }

    private fun pushSingleFix(basePin: GeoPoint, speedMps: Float, bearingDeg: Float) {
        val fix = realismEngine.apply(
            basePoint = basePin,
            baseSpeedMps = speedMps,
            baseBearingDegrees = bearingDeg,
            config = RealismConfig(
                jitterEnabled = settings.jitterEnabled,
                jitterMaxMeters = settings.jitterMaxMeters,
                autoAltitudeEnabled = settings.autoAltitudeEnabled,
                terrainAltitudeMeters = currentTerrainAltitude,
                manualAltitudeMeters = settings.manualAltitudeMeters,
                altitudeVarianceMeters = settings.altitudeVarianceMeters,
                accuracyFluctuationEnabled = settings.accuracyFluctuationEnabled,
                accuracyMinMeters = settings.accuracyMinMeters,
                accuracyMaxMeters = settings.accuracyMaxMeters
            )
        )
        val res = mockEngine.pushLocation(fix)
        if (res.isFailure) {
            lastError = res.exceptionOrNull()?.message
        } else {
            lastError = null
        }
        tickCount += 1L

        val joy = JoystickVectorSource.vector.value
        val cdRemaining = SpoofingStateHolder.cooldown.value?.remainingSeconds() ?: 0L
        val snapshot = TelemetrySnapshot(
            status = status,
            targetPin = basePin,
            actualEmitted = fix.point,
            pinName = currentPinName,
            accuracyMeters = fix.accuracyMeters,
            speedMps = fix.speedMps,
            bearingDegrees = fix.bearingDegrees,
            pollingRateMs = settings.pollingRateMs,
            isMockFlagActive = res.isSuccess && mockEngine.isProviderActive,
            isSprinting = joy.isSprinting,
            isAutoWalkLocked = joy.isAutoWalkLocked,
            routeProgressFraction = routeEngine.progressFraction,
            routeDistanceMeters = routeEngine.totalDistanceMeters,
            routeRemainingMeters = routeEngine.remainingMeters,
            routePausedAtIntersection = routeEngine.isPausedAtIntersection,
            cooldownRemainingSeconds = cdRemaining,
            lastJumpDistanceMeters = lastJumpDistanceMeters,
            lastError = lastError,
            tickCount = tickCount,
            timestampMs = System.currentTimeMillis()
        )
        SpoofingStateHolder.updateTelemetry(snapshot)
        updateNotification(snapshot)
        if (hudOverlay.isShowing) {
            hudOverlay.update(snapshot, settings.speedUnit)
        }
    }

    private fun updateSnapshotAndNotification(speedMps: Float, bearingDeg: Float) {
        val cdRemaining = SpoofingStateHolder.cooldown.value?.remainingSeconds() ?: 0L
        val snapshot = SpoofingStateHolder.telemetry.value.copy(
            status = status,
            targetPin = currentBasePin,
            pinName = currentPinName,
            speedMps = speedMps,
            bearingDegrees = bearingDeg,
            routeProgressFraction = routeEngine.progressFraction,
            routeDistanceMeters = routeEngine.totalDistanceMeters,
            routeRemainingMeters = routeEngine.remainingMeters,
            routePausedAtIntersection = routeEngine.isPausedAtIntersection,
            cooldownRemainingSeconds = cdRemaining,
            lastError = lastError,
            timestampMs = System.currentTimeMillis()
        )
        SpoofingStateHolder.updateTelemetry(snapshot)
        updateNotification(snapshot)
        if (hudOverlay.isShowing) hudOverlay.update(snapshot, settings.speedUnit)
    }

    private fun performKillSwitch() {
        tickJob?.cancel()
        tickJob = null
        routeEngine.stop()
        SpoofingStateHolder.updateActiveRoutePoints(emptyList())
        JoystickVectorSource.reset()
        compassProvider.stop()
        mockEngine.safeStopAndRestoreRealGps()
        status = SpoofStatus.IDLE
        lastSpeedMps = 0f
        lastError = null
        releaseWakeLock()

        lifecycleScope.launch {
            app.settingsRepository.update { it.copy(wasActiveBeforeShutdown = false) }
        }

        val idleSnapshot = TelemetrySnapshot(
            status = SpoofStatus.IDLE,
            targetPin = currentBasePin,
            pinName = currentPinName,
            pollingRateMs = settings.pollingRateMs,
            isMockFlagActive = false,
            timestampMs = System.currentTimeMillis()
        )
        SpoofingStateHolder.updateTelemetry(idleSnapshot)
        if (hudOverlay.isShowing) hudOverlay.update(idleSnapshot, settings.speedUnit)
        SpoofTileService.requestTileUpdate(this)
        TeleportWidgetProvider.refreshAll(this)

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private suspend fun fetchElevationIfNeeded(pin: GeoPoint, force: Boolean) {
        if (!settings.autoAltitudeEnabled && !force) return
        lastElevationFetchPin = pin
        currentTerrainAltitude = app.elevationClient.getElevationMeters(
            lat = pin.lat,
            lng = pin.lng,
            fallback = settings.manualAltitudeMeters
        )
    }

    private fun pushOverlayConfigs() {
        val nearestPreset = presetsOrder.minByOrNull { kotlin.math.abs(it.kmh - activeSpeedKmh) } ?: SpeedPreset.WALK
        if (joystickOverlay.isShowing) {
            joystickOverlay.updateConfig(
                sizeDp = settings.joystickSizeDp,
                activeOpacity = settings.joystickActiveOpacity,
                idleOpacity = settings.joystickIdleOpacity,
                mode = settings.joystickMode,
                compassEnabled = settings.compassModeEnabled,
                speedPreset = nearestPreset
            )
        }
    }

    private fun promoteToForeground() {
        val notif = NotificationHelper.buildSpoofNotification(
            this,
            SpoofingStateHolder.telemetry.value.copy(
                status = status,
                targetPin = currentBasePin,
                pinName = currentPinName
            ),
            settings.discreetNotification
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ServiceCompat.startForeground(
                this,
                NotificationHelper.NOTIFICATION_ID_SPOOF,
                notif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
            )
        } else {
            startForeground(NotificationHelper.NOTIFICATION_ID_SPOOF, notif)
        }
    }

    private fun updateNotification(snapshot: TelemetrySnapshot = SpoofingStateHolder.telemetry.value) {
        if (status == SpoofStatus.IDLE) return
        val nm = getSystemService(NOTIFICATION_SERVICE) as android.app.NotificationManager
        nm.notify(
            NotificationHelper.NOTIFICATION_ID_SPOOF,
            NotificationHelper.buildSpoofNotification(this, snapshot, settings.discreetNotification)
        )
    }

    private fun acquireWakeLockIfEnabled() {
        if (!settings.wakeLockEnabled) return
        if (wakeLock?.isHeld == true) return
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GhostPin::SpoofLock").apply {
            setReferenceCounted(false)
            acquire(12 * 60 * 60 * 1000L) // up to 12h safety timeout
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
    }

    override fun onDestroy() {
        tickJob?.cancel()
        compassProvider.stop()
        joystickOverlay.hide()
        hudOverlay.hide()
        releaseWakeLock()
        if (status != SpoofStatus.IDLE) {
            mockEngine.safeStopAndRestoreRealGps()
        }
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.ghostpin.app.service.START"
        const val ACTION_TELEPORT = "com.ghostpin.app.service.TELEPORT"
        const val ACTION_PAUSE = "com.ghostpin.app.service.PAUSE"
        const val ACTION_RESUME = "com.ghostpin.app.service.RESUME"
        const val ACTION_STOP = "com.ghostpin.app.service.STOP"
        const val ACTION_KILL_SWITCH = "com.ghostpin.app.service.KILL_SWITCH"
        const val ACTION_START_ROUTE = "com.ghostpin.app.service.START_ROUTE"
        const val ACTION_SCRUB_ROUTE = "com.ghostpin.app.service.SCRUB_ROUTE"
        const val ACTION_STOP_ROUTE = "com.ghostpin.app.service.STOP_ROUTE"
        const val ACTION_SET_SPEED = "com.ghostpin.app.service.SET_SPEED"
        const val ACTION_MOVE_VECTOR = "com.ghostpin.app.service.MOVE_VECTOR"
        const val ACTION_TOGGLE_JOYSTICK = "com.ghostpin.app.service.TOGGLE_JOYSTICK"
        const val ACTION_TOGGLE_HUD = "com.ghostpin.app.service.TOGGLE_HUD"
        const val ACTION_START_LOCAL_API = "com.ghostpin.app.service.START_LOCAL_API"
        const val ACTION_STOP_LOCAL_API = "com.ghostpin.app.service.STOP_LOCAL_API"

        const val EXTRA_LAT = "lat"
        const val EXTRA_LNG = "lng"
        const val EXTRA_NAME = "name"
        const val EXTRA_SOURCE_TYPE = "source_type"
        const val EXTRA_ROUTE_POINTS_JSON = "route_points_json"
        const val EXTRA_LOOP_MODE = "loop_mode"
        const val EXTRA_SPEED_KMH = "speed_kmh"
        const val EXTRA_ROUTE_FRACTION = "route_fraction"
        const val EXTRA_BEARING = "bearing"
        const val EXTRA_DISTANCE_METERS = "distance_meters"
        const val EXTRA_SHOW = "show"

        fun sendTeleport(context: Context, lat: Double, lng: Double, name: String = "", sourceType: String = "TELEPORT") {
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                action = ACTION_TELEPORT
                putExtra(EXTRA_LAT, lat)
                putExtra(EXTRA_LNG, lng)
                putExtra(EXTRA_NAME, name)
                putExtra(EXTRA_SOURCE_TYPE, sourceType)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun sendAction(context: Context, action: String) {
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                this.action = action
            }
            context.startService(intent)
        }

        fun sendStartRoute(
            context: Context,
            name: String,
            points: List<GeoPoint>,
            loopMode: LoopMode,
            speedKmh: Double
        ) {
            val json = Json.encodeToString(ListSerializer(GeoPoint.serializer()), points)
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                action = ACTION_START_ROUTE
                putExtra(EXTRA_NAME, name)
                putExtra(EXTRA_ROUTE_POINTS_JSON, json)
                putExtra(EXTRA_LOOP_MODE, loopMode.name)
                putExtra(EXTRA_SPEED_KMH, speedKmh)
            }
            ContextCompat.startForegroundService(context, intent)
        }

        fun sendScrubRoute(context: Context, fraction: Double) {
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                action = ACTION_SCRUB_ROUTE
                putExtra(EXTRA_ROUTE_FRACTION, fraction)
            }
            context.startService(intent)
        }

        fun sendSetSpeed(context: Context, kmh: Double) {
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                action = ACTION_SET_SPEED
                putExtra(EXTRA_SPEED_KMH, kmh)
            }
            context.startService(intent)
        }

        fun sendToggleJoystick(context: Context, show: Boolean) {
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                action = ACTION_TOGGLE_JOYSTICK
                putExtra(EXTRA_SHOW, show)
            }
            context.startService(intent)
        }

        fun sendToggleHud(context: Context, show: Boolean) {
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                action = ACTION_TOGGLE_HUD
                putExtra(EXTRA_SHOW, show)
            }
            context.startService(intent)
        }
    }
}
