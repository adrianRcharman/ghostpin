package com.ghostpin.app.service

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.SpeedPreset
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.model.TelemetrySnapshot
import com.ghostpin.app.domain.ports.ElevationProvider
import com.ghostpin.app.domain.ports.GeocodingProvider
import com.ghostpin.app.domain.ports.HistoryRepository
import com.ghostpin.app.domain.ports.IpGeoProvider
import com.ghostpin.app.domain.ports.LocationInjector
import com.ghostpin.app.domain.ports.RoutesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.domain.realism.RealismEngine
import com.ghostpin.app.domain.safety.CooldownCalculator
import com.ghostpin.app.engine.CompassHeadingProvider
import com.ghostpin.app.engine.MockLocationChecker
import com.ghostpin.app.engine.SpoofSessionRecorder
import com.ghostpin.app.engine.SpoofingSessionCoordinator
import com.ghostpin.app.overlay.HudReverseGeocoder
import com.ghostpin.app.overlay.JoystickOverlayController
import com.ghostpin.app.overlay.TelemetryHudController
import com.ghostpin.app.widget.TeleportWidgetProvider
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.koin.android.ext.android.inject
import kotlin.math.abs

/**
 * Thin Android Foreground Service host for GhostPin's mock location session.
 * All simulation state, realism ticks, route physics, and cooldown math live inside
 * [SpoofingSessionCoordinator].
 */
class SpoofingForegroundService : LifecycleService() {

    private val locationInjector: LocationInjector by inject()
    private val realismEngine: RealismEngine by inject()
    private val settingsStore: SettingsStore by inject()
    private val historyRepository: HistoryRepository by inject()
    private val routesRepository: RoutesRepository by inject()
    private val playlistsRepository: com.ghostpin.app.domain.ports.PlaylistsRepository by inject()
    private val favoritesRepository: com.ghostpin.app.domain.ports.FavoritesRepository by inject()
    private val elevationProvider: ElevationProvider by inject()
    private val geocodingProvider: GeocodingProvider by inject()
    private val ipGeoProvider: IpGeoProvider by inject()
    private val sessionRecorder: SpoofSessionRecorder by inject()
    private val wearTelemetryBridge: com.ghostpin.app.wear.WearTelemetryBridge by inject()

    private lateinit var coordinator: SpoofingSessionCoordinator
    private lateinit var hudReverseGeocoder: HudReverseGeocoder
    private lateinit var compassProvider: CompassHeadingProvider
    private lateinit var joystickOverlay: JoystickOverlayController
    private lateinit var hudOverlay: TelemetryHudController

    private var wakeLock: PowerManager.WakeLock? = null
    private var lastWakeLockRenewMs: Long = 0L
    private var tickJob: Job? = null
    private var lastNotificationPostMs: Long = 0L
    private var lastNotifiedStatus: SpoofStatus = SpoofStatus.IDLE
    private var lastWidgetStatus: SpoofStatus = SpoofStatus.IDLE

    private var currentSpeedPresetIndex = 0
    private val presetsOrder = listOf(SpeedPreset.WALK, SpeedPreset.JOG, SpeedPreset.BIKE, SpeedPreset.DRIVE)

    override fun onCreate() {
        super.onCreate()
        NotificationHelper.ensureChannels(this)
        compassProvider = CompassHeadingProvider(this)

        hudReverseGeocoder = HudReverseGeocoder(geocodingProvider)
        coordinator = SpoofingSessionCoordinator(
            locationInjector = locationInjector,
            realismEngine = realismEngine,
            settingsStore = settingsStore,
            historyRepository = historyRepository,
            elevationProvider = elevationProvider,
            ipGeoProvider = ipGeoProvider,
            compassAzimuthProvider = { compassProvider.azimuthDegrees.value.toDouble() },
            sessionRecorder = sessionRecorder,
            routesRepository = routesRepository
        )

        joystickOverlay = JoystickOverlayController(
            context = this,
            onCycleSpeedPreset = {
                currentSpeedPresetIndex = (currentSpeedPresetIndex + 1) % presetsOrder.size
                val preset = presetsOrder[currentSpeedPresetIndex]
                coordinator.setActiveSpeedOverride(preset.kmh)
                lifecycleScope.launch {
                    settingsStore.update { it.copy(defaultSpeedKmh = preset.kmh) }
                }
                pushOverlayConfigs()
            },
            onToggleCompass = { enabled ->
                lifecycleScope.launch {
                    settingsStore.update { it.copy(compassModeEnabled = enabled) }
                }
            },
            onToggleMode = { mode ->
                lifecycleScope.launch {
                    settingsStore.update { it.copy(joystickMode = mode) }
                }
            },
            onEmergencyStop = {
                performKillSwitch()
            },
            onClose = {
                SpoofingStateHolder.setJoystickVisible(false)
            },
            onQuickFavoriteSelected = { fav ->
                val pin = GeoPoint(fav.lat, fav.lng, fav.alt)
                lifecycleScope.launch {
                    handleStartOutcome(coordinator.startOrTeleport(pin, fav.name, "JOYSTICK_FAV"), pin, isRoute = false)
                }
            },
            onPositionChanged = { isLandscape, xFrac, yFrac ->
                lifecycleScope.launch {
                    settingsStore.update {
                        if (isLandscape) it.copy(joystickLandscapeX = xFrac, joystickLandscapeY = yFrac)
                        else it.copy(joystickPortraitX = xFrac, joystickPortraitY = yFrac)
                    }
                }
            },
            initialPositionProvider = { isLandscape ->
                val s = coordinator.settings
                if (isLandscape) s.joystickLandscapeX to s.joystickLandscapeY
                else s.joystickPortraitX to s.joystickPortraitY
            }
        )

        lifecycleScope.launch {
            favoritesRepository.observeAll().collect { favs ->
                joystickOverlay.setFavorites(favs)
            }
        }

        hudOverlay = TelemetryHudController(
            context = this,
            onPositionChanged = { isLandscape, xFrac, yFrac ->
                lifecycleScope.launch {
                    settingsStore.update {
                        if (isLandscape) it.copy(hudLandscapeX = xFrac, hudLandscapeY = yFrac)
                        else it.copy(hudPortraitX = xFrac, hudPortraitY = yFrac)
                    }
                }
            },
            initialPositionProvider = { isLandscape ->
                val s = coordinator.settings
                if (isLandscape) s.hudLandscapeX to s.hudLandscapeY
                else s.hudPortraitX to s.hudPortraitY
            }
        )

        // Mirror provider diagnostics into process-wide state holder for DiagnosticsScreen
        lifecycleScope.launch {
            locationInjector.diagnostics.collect { diag ->
                SpoofingStateHolder.updateProviderDiagnostics(diag)
            }
        }

        // Observe settings changes safely without clobbering active route speed
        lifecycleScope.launch {
            var initializedCooldown = false
            settingsStore.settingsFlow.collect { s ->
                val changes = coordinator.onSettingsUpdated(s)
                if (!initializedCooldown) {
                    initializedCooldown = true
                    coordinator.loadPersistedCooldown(s)?.let {
                        SpoofingStateHolder.updateCooldown(it)
                    }
                }
                if (changes.compassChanged) {
                    if (s.compassModeEnabled && coordinator.status != SpoofStatus.IDLE) {
                        compassProvider.start()
                    } else {
                        compassProvider.stop()
                    }
                }
                if (changes.wakeLockChanged && coordinator.status != SpoofStatus.IDLE) {
                    if (s.wakeLockEnabled) acquireWakeLockIfEnabled(forceRenew = true) else releaseWakeLock()
                }
                if (changes.discreetChanged && coordinator.status != SpoofStatus.IDLE) {
                    updateNotification(force = true)
                }
                pushOverlayConfigs()
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        val action = intent?.action

        // Guard START_STICKY null restarts so Android doesn't crash or spin zombie services
        if (action == null) {
            if (coordinator.status == SpoofStatus.IDLE) {
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
            return START_STICKY
        }

        val requiresForeground = action == ACTION_START ||
            action == ACTION_TELEPORT ||
            action == ACTION_START_ROUTE ||
            action == ACTION_START_PATROL ||
            action == ACTION_START_PLAYLIST

        if (requiresForeground) {
            if (!promoteToForeground()) {
                stopForegroundAndSelf()
                return START_NOT_STICKY
            }
        }

        when (action) {
            ACTION_START, ACTION_TELEPORT -> {
                val lat = intent.getDoubleExtra(EXTRA_LAT, coordinator.settings.lastLat)
                val lng = intent.getDoubleExtra(EXTRA_LNG, coordinator.settings.lastLng)
                if (!SpoofingCommandDispatcher.isValidCoord(lat, lng)) {
                    if (coordinator.status == SpoofStatus.IDLE) stopForegroundAndSelf()
                    return START_NOT_STICKY
                }
                val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
                val sourceType = intent.getStringExtra(EXTRA_SOURCE_TYPE) ?: "TELEPORT"
                val pin = GeoPoint(lat, lng, coordinator.settings.manualAltitudeMeters)
                lifecycleScope.launch {
                    handleStartOutcome(coordinator.startOrTeleport(pin, name, sourceType), pin, isRoute = false)
                }
            }
            ACTION_START_ROUTE -> {
                val routeName = intent.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { "Route" }
                val pointsJson = intent.getStringExtra(EXTRA_ROUTE_POINTS_JSON).orEmpty()
                val loopModeStr = intent.getStringExtra(EXTRA_LOOP_MODE) ?: LoopMode.STOP.name
                val speedKmh = intent.getDoubleExtra(EXTRA_SPEED_KMH, coordinator.settings.defaultSpeedKmh)
                val loopMode = runCatching { LoopMode.valueOf(loopModeStr) }.getOrDefault(LoopMode.STOP)
                val points = routesRepository.decodeRawPoints(pointsJson)
                if (points.size < 2 || !speedKmh.isFinite() || speedKmh <= 0.0) {
                    if (coordinator.status == SpoofStatus.IDLE) stopForegroundAndSelf()
                    return START_NOT_STICKY
                }
                lifecycleScope.launch {
                    val outcome = coordinator.startRoute(routeName, points, loopMode, speedKmh)
                    if (outcome.started) {
                        SpoofingStateHolder.updateActiveRoutePoints(coordinator.activeRoutePoints())
                    }
                    handleStartOutcome(outcome, points.first().toGeoPoint(), isRoute = true)
                }
            }
            ACTION_START_PLAYLIST -> {
                val playlistId = intent.getLongExtra(EXTRA_PLAYLIST_ID, -1L)
                if (playlistId <= 0L) {
                    if (coordinator.status == SpoofStatus.IDLE) stopForegroundAndSelf()
                    return START_NOT_STICKY
                }
                lifecycleScope.launch {
                    val data = playlistsRepository.getWithSteps(playlistId)
                    if (data == null || data.steps.isEmpty()) {
                        if (coordinator.status == SpoofStatus.IDLE) stopForegroundAndSelf()
                        return@launch
                    }
                    val outcome = coordinator.startPlaylist(data.playlist, data.steps)
                    val target = outcome.snapshot.targetPin ?: GeoPoint(coordinator.settings.lastLat, coordinator.settings.lastLng)
                    handleStartOutcome(outcome, target, isRoute = coordinator.status == SpoofStatus.ROUTE_PLAYING)
                }
            }
            ACTION_STOP_PLAYLIST -> {
                SpoofingStateHolder.updateActiveRoutePoints(emptyList())
                publishSnapshot(coordinator.stopPlaylist(), forceNotif = true)
            }
            ACTION_START_PATROL -> {
                val lat = intent.getDoubleExtra(EXTRA_LAT, coordinator.settings.lastLat)
                val lng = intent.getDoubleExtra(EXTRA_LNG, coordinator.settings.lastLng)
                val radius = intent.getDoubleExtra(EXTRA_RADIUS_METERS, coordinator.settings.geofenceRadiusMeters)
                val speedKmh = intent.getDoubleExtra(EXTRA_SPEED_KMH, coordinator.settings.defaultSpeedKmh)
                val name = intent.getStringExtra(EXTRA_NAME).orEmpty().ifBlank { "Geofence Patrol" }
                if (!SpoofingCommandDispatcher.isValidCoord(lat, lng) || !radius.isFinite() || radius < 20.0) {
                    if (coordinator.status == SpoofStatus.IDLE) stopForegroundAndSelf()
                    return START_NOT_STICKY
                }
                val center = GeoPoint(lat, lng, coordinator.settings.manualAltitudeMeters)
                lifecycleScope.launch {
                    handleStartOutcome(coordinator.startPatrol(center, radius, speedKmh, name), center, isRoute = false)
                }
            }
            ACTION_PAUSE -> publishSnapshot(coordinator.pause(), forceNotif = true)
            ACTION_RESUME -> publishSnapshot(coordinator.resume(), forceNotif = true)
            ACTION_KILL_SWITCH, ACTION_STOP -> performKillSwitch()
            ACTION_STOP_ROUTE -> {
                SpoofingStateHolder.updateActiveRoutePoints(emptyList())
                publishSnapshot(coordinator.stopRoute(), forceNotif = true)
            }
            ACTION_SCRUB_ROUTE -> {
                val fraction = intent.getDoubleExtra(EXTRA_ROUTE_FRACTION, 0.0)
                if (fraction.isFinite()) {
                    coordinator.scrubRoute(fraction)?.let { publishSnapshot(it, forceNotif = false) }
                }
            }
            ACTION_SET_SPEED -> {
                val kmh = intent.getDoubleExtra(EXTRA_SPEED_KMH, coordinator.settings.defaultSpeedKmh)
                if (kmh.isFinite() && kmh > 0.0) {
                    val clamped = kmh.coerceIn(0.5, 250.0)
                    coordinator.setActiveSpeedOverride(clamped)
                    lifecycleScope.launch {
                        settingsStore.update { it.copy(defaultSpeedKmh = clamped) }
                    }
                }
            }
            ACTION_MOVE_VECTOR -> {
                val bearing = intent.getFloatExtra(EXTRA_BEARING, 0f)
                val distance = intent.getDoubleExtra(EXTRA_DISTANCE_METERS, 10.0)
                if (bearing.isFinite() && distance.isFinite() && distance > 0.0) {
                    coordinator.moveVector(bearing, distance)?.let { publishSnapshot(it, forceNotif = false) }
                }
            }
            ACTION_TOGGLE_JOYSTICK -> {
                val show = intent.getBooleanExtra(EXTRA_SHOW, !joystickOverlay.isShowing)
                if (show && MockLocationChecker.hasOverlayPermission(this)) {
                    joystickOverlay.show()
                    SpoofingStateHolder.setJoystickVisible(true)
                    pushOverlayConfigs()
                } else {
                    joystickOverlay.hide()
                    SpoofingStateHolder.setJoystickVisible(false)
                }
            }
            ACTION_TOGGLE_HUD -> {
                val show = intent.getBooleanExtra(EXTRA_SHOW, !hudOverlay.isShowing)
                if (show && MockLocationChecker.hasOverlayPermission(this)) {
                    hudOverlay.show()
                    SpoofingStateHolder.setHudVisible(true)
                    hudOverlay.update(
                        SpoofingStateHolder.telemetry.value,
                        coordinator.settings.speedUnit,
                        coordinator.settings.hudShowPlaceName,
                        coordinator.settings.hudShowSessionStats
                    )
                } else {
                    hudOverlay.hide()
                    SpoofingStateHolder.setHudVisible(false)
                }
            }
        }
        return START_STICKY
    }

    private fun handleStartOutcome(
        outcome: SpoofingSessionCoordinator.StartOutcome,
        pin: GeoPoint,
        isRoute: Boolean
    ) {
        if (!outcome.started) {
            SpoofingStateHolder.updateTelemetry(outcome.snapshot)
            stopForegroundAndSelf()
            return
        }
        if (!isRoute) {
            SpoofingStateHolder.updateActiveRoutePoints(emptyList())
        }
        outcome.newCooldown?.let { cd ->
            SpoofingStateHolder.updateCooldown(cd)
        }
        if (outcome.snapshot.lastJumpDistanceMeters > 50.0) {
            SpoofingStateHolder.updateTravelEstimate(
                CooldownCalculator.estimateTravelTimes(outcome.snapshot.lastJumpDistanceMeters)
            )
        }
        acquireWakeLockIfEnabled(forceRenew = false)
        if (coordinator.settings.compassModeEnabled) compassProvider.start()

        publishSnapshot(outcome.snapshot, forceNotif = true)
        ensureTickerLoop()

        lifecycleScope.launch {
            coordinator.refreshElevation(pin, force = true)
            if (!isRoute && coordinator.settings.vpnMismatchCheckEnabled) {
                coordinator.checkVpnMismatch(pin)?.let { SpoofingStateHolder.updateVpnMismatch(it) }
            }
        }
        SpoofTileService.requestTileUpdate(this)
        TeleportWidgetProvider.refreshAll(this)
    }

    private fun ensureTickerLoop() {
        if (tickJob?.isActive == true) return
        tickJob = lifecycleScope.launch {
            var lastTickMs = System.currentTimeMillis()
            while (isActive && coordinator.status != SpoofStatus.IDLE) {
                val now = System.currentTimeMillis()
                val dtMs = (now - lastTickMs).coerceIn(50L, 5000L)
                lastTickMs = now

                val cdRemaining = SpoofingStateHolder.cooldown.value?.remainingSeconds(now) ?: 0L
                val wasRoutePlaying = coordinator.status == SpoofStatus.ROUTE_PLAYING
                val snap = coordinator.stepTick(dtMs, cdRemaining)
                if (snap != null) {
                    val routeJustCompleted = wasRoutePlaying && snap.status == SpoofStatus.ACTIVE
                    val nextPlaylistOutcome = coordinator.advancePlaylistIfNeeded(dtMs, routeJustCompleted)
                    if (nextPlaylistOutcome != null && nextPlaylistOutcome.started) {
                        SpoofingStateHolder.updateActiveRoutePoints(coordinator.activeRoutePoints())
                        publishSnapshot(nextPlaylistOutcome.snapshot, forceNotif = true)
                    } else {
                        publishSnapshot(snap, forceNotif = false)
                    }
                    snap.targetPin?.let { p ->
                        if (coordinator.shouldRefreshElevation(p)) {
                            launch { coordinator.refreshElevation(p, force = false) }
                        }
                        if (hudOverlay.isShowing && coordinator.settings.hudShowPlaceName && hudReverseGeocoder.shouldQuery(p)) {
                            launch {
                                val place = hudReverseGeocoder.resolveIfMoved(
                                    p,
                                    coordinator.settings.customGeocoderUrl,
                                    coordinator.settings.usePhotonGeocoder
                                )
                                coordinator.updateResolvedPlaceName(place)
                            }
                        }
                    }
                }

                // Periodically renew WakeLock so sessions > 12h never enter Doze
                if (coordinator.settings.wakeLockEnabled && (now - lastWakeLockRenewMs) > WAKE_LOCK_RENEW_INTERVAL_MS) {
                    acquireWakeLockIfEnabled(forceRenew = true)
                }

                delay(coordinator.settings.pollingRateMs.coerceIn(100L, 5000L))
            }
        }
    }

    private fun publishSnapshot(snapshot: TelemetrySnapshot, forceNotif: Boolean) {
        SpoofingStateHolder.updateTelemetry(snapshot)
        val statusChanged = snapshot.status != lastNotifiedStatus
        if (forceNotif || statusChanged) {
            updateNotification(snapshot, force = true)
        } else {
            updateNotification(snapshot, force = false)
        }
        if (hudOverlay.isShowing) {
            hudOverlay.update(
                snapshot,
                coordinator.settings.speedUnit,
                coordinator.settings.hudShowPlaceName,
                coordinator.settings.hudShowSessionStats
            )
        }
        if (snapshot.status != lastWidgetStatus) {
            lastWidgetStatus = snapshot.status
            SpoofTileService.requestTileUpdate(this)
            TeleportWidgetProvider.refreshAll(this)
            com.ghostpin.app.automation.tasker.TaskerPluginContract.notifyConditionChanged(this)
            lifecycleScope.launch { wearTelemetryBridge.pushCurrentState(force = true) }
        } else {
            lifecycleScope.launch { wearTelemetryBridge.pushCurrentState(force = false) }
        }
    }

    private fun performKillSwitch() {
        tickJob?.cancel()
        tickJob = null
        compassProvider.stop()
        hideAndResetOverlays()
        hudReverseGeocoder.reset()
        releaseWakeLock()
        SpoofingStateHolder.updateActiveRoutePoints(emptyList())

        lifecycleScope.launch {
            val idleSnapshot = coordinator.stopAll()
            SpoofingStateHolder.updateTelemetry(idleSnapshot)
            lastNotifiedStatus = SpoofStatus.IDLE
            lastWidgetStatus = SpoofStatus.IDLE
            SpoofTileService.requestTileUpdate(this@SpoofingForegroundService)
            TeleportWidgetProvider.refreshAll(this@SpoofingForegroundService)
            stopForegroundAndSelf()
        }
    }

    private fun hideAndResetOverlays() {
        joystickOverlay.hide()
        hudOverlay.hide()
        SpoofingStateHolder.setJoystickVisible(false)
        SpoofingStateHolder.setHudVisible(false)
    }

    private fun stopForegroundAndSelf() {
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun pushOverlayConfigs() {
        val activeKmh = coordinator.activeSpeedKmh
        val nearestPreset = presetsOrder.minByOrNull { abs(it.kmh - activeKmh) } ?: SpeedPreset.WALK
        if (joystickOverlay.isShowing) {
            val s: AppSettings = coordinator.settings
            joystickOverlay.updateConfig(
                sizeDp = s.joystickSizeDp,
                activeOpacity = s.joystickActiveOpacity,
                idleOpacity = s.joystickIdleOpacity,
                mode = s.joystickMode,
                compassEnabled = s.compassModeEnabled,
                speedPreset = nearestPreset,
                hapticsEnabled = s.joystickHapticsEnabled
            )
        }
    }

    private fun promoteToForeground(): Boolean {
        val notif = NotificationHelper.buildSpoofNotification(
            this,
            SpoofingStateHolder.telemetry.value.copy(
                status = coordinator.status,
                targetPin = coordinator.currentBasePin,
                pinName = coordinator.currentPinName
            ),
            coordinator.settings.discreetNotification,
            coordinator.settings.speedUnit
        )
        return try {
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
            lastNotificationPostMs = System.currentTimeMillis()
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun updateNotification(
        snapshot: TelemetrySnapshot = SpoofingStateHolder.telemetry.value,
        force: Boolean = false
    ) {
        if (coordinator.status == SpoofStatus.IDLE) return
        val now = System.currentTimeMillis()
        if (!force && (now - lastNotificationPostMs) < NOTIFICATION_THROTTLE_MS) return
        lastNotificationPostMs = now
        lastNotifiedStatus = snapshot.status
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        runCatching {
            nm.notify(
                NotificationHelper.NOTIFICATION_ID_SPOOF,
                NotificationHelper.buildSpoofNotification(
                    this,
                    snapshot,
                    coordinator.settings.discreetNotification,
                    coordinator.settings.speedUnit
                )
            )
        }
    }

    private fun acquireWakeLockIfEnabled(forceRenew: Boolean) {
        if (!coordinator.settings.wakeLockEnabled) return
        if (wakeLock?.isHeld == true && !forceRenew) return
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val lock = wakeLock ?: pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "GhostPin::SpoofLock").apply {
            setReferenceCounted(false)
        }.also { wakeLock = it }
        runCatching {
            lock.acquire(WAKE_LOCK_TIMEOUT_MS)
            lastWakeLockRenewMs = System.currentTimeMillis()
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
        tickJob = null
        compassProvider.stop()
        hideAndResetOverlays()
        hudReverseGeocoder.reset()
        releaseWakeLock()
        if (coordinator.status != SpoofStatus.IDLE) {
            locationInjector.safeStopAndRestoreRealGps()
        }
        super.onDestroy()
    }

    companion object {
        private const val NOTIFICATION_THROTTLE_MS = 1500L
        private const val WAKE_LOCK_TIMEOUT_MS = 2 * 60 * 60 * 1000L // 2h rolling lease
        private const val WAKE_LOCK_RENEW_INTERVAL_MS = 60 * 60 * 1000L // renew hourly

        const val ACTION_START = "com.ghostpin.app.service.START"
        const val ACTION_TELEPORT = "com.ghostpin.app.service.TELEPORT"
        const val ACTION_PAUSE = "com.ghostpin.app.service.PAUSE"
        const val ACTION_RESUME = "com.ghostpin.app.service.RESUME"
        const val ACTION_STOP = "com.ghostpin.app.service.STOP"
        const val ACTION_KILL_SWITCH = "com.ghostpin.app.service.KILL_SWITCH"
        const val ACTION_START_ROUTE = "com.ghostpin.app.service.START_ROUTE"
        const val ACTION_START_PATROL = "com.ghostpin.app.service.START_PATROL"
        const val ACTION_START_PLAYLIST = "com.ghostpin.app.service.START_PLAYLIST"
        const val ACTION_STOP_PLAYLIST = "com.ghostpin.app.service.STOP_PLAYLIST"
        const val ACTION_SCRUB_ROUTE = "com.ghostpin.app.service.SCRUB_ROUTE"
        const val ACTION_STOP_ROUTE = "com.ghostpin.app.service.STOP_ROUTE"
        const val ACTION_SET_SPEED = "com.ghostpin.app.service.SET_SPEED"
        const val ACTION_MOVE_VECTOR = "com.ghostpin.app.service.MOVE_VECTOR"
        const val ACTION_TOGGLE_JOYSTICK = "com.ghostpin.app.service.TOGGLE_JOYSTICK"
        const val ACTION_TOGGLE_HUD = "com.ghostpin.app.service.TOGGLE_HUD"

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
        const val EXTRA_RADIUS_METERS = "radius_meters"
        const val EXTRA_PLAYLIST_ID = "playlist_id"
        const val EXTRA_SHOW = "show"

        fun sendTeleport(context: Context, lat: Double, lng: Double, name: String = "", sourceType: String = "TELEPORT") {
            if (!SpoofingCommandDispatcher.isValidCoord(lat, lng)) return
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                action = ACTION_TELEPORT
                putExtra(EXTRA_LAT, lat)
                putExtra(EXTRA_LNG, lng)
                putExtra(EXTRA_NAME, name)
                putExtra(EXTRA_SOURCE_TYPE, sourceType)
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { NotificationHelper.showResumeFallbackNotification(context, name.ifBlank { "Teleport" }, lat, lng) }
        }

        fun sendAction(context: Context, action: String) {
            if (SpoofingStateHolder.telemetry.value.status == SpoofStatus.IDLE &&
                (action == ACTION_KILL_SWITCH || action == ACTION_STOP || action == ACTION_PAUSE || action == ACTION_RESUME || action == ACTION_STOP_ROUTE)
            ) {
                return
            }
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                this.action = action
            }
            runCatching { context.startService(intent) }
        }

        fun sendStartRoute(
            context: Context,
            name: String,
            points: List<GeoPoint>,
            loopMode: LoopMode,
            speedKmh: Double
        ) {
            val routePts = points.map { RoutePoint(it.lat, it.lng, it.alt) }
            sendStartRoutePoints(context, name, routePts, loopMode, speedKmh)
        }

        fun sendStartRoutePoints(
            context: Context,
            name: String,
            points: List<RoutePoint>,
            loopMode: LoopMode,
            speedKmh: Double
        ) {
            if (points.size < 2) return
            val json = Json.encodeToString(ListSerializer(RoutePoint.serializer()), points)
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                action = ACTION_START_ROUTE
                putExtra(EXTRA_NAME, name)
                putExtra(EXTRA_ROUTE_POINTS_JSON, json)
                putExtra(EXTRA_LOOP_MODE, loopMode.name)
                putExtra(EXTRA_SPEED_KMH, speedKmh)
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure {
                    val f = points.first()
                    NotificationHelper.showResumeFallbackNotification(context, name, f.lat, f.lng)
                }
        }

        fun sendStartPatrol(context: Context, center: GeoPoint, radiusMeters: Double, speedKmh: Double, name: String = "Geofence Patrol") {
            if (!SpoofingCommandDispatcher.isValidCoord(center.lat, center.lng)) return
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                action = ACTION_START_PATROL
                putExtra(EXTRA_LAT, center.lat)
                putExtra(EXTRA_LNG, center.lng)
                putExtra(EXTRA_RADIUS_METERS, radiusMeters.coerceAtLeast(25.0))
                putExtra(EXTRA_SPEED_KMH, speedKmh.coerceIn(0.5, 250.0))
                putExtra(EXTRA_NAME, name)
            }
            runCatching { ContextCompat.startForegroundService(context, intent) }
                .onFailure { NotificationHelper.showResumeFallbackNotification(context, name, center.lat, center.lng) }
        }

        fun sendScrubRoute(context: Context, fraction: Double) {
            if (SpoofingStateHolder.telemetry.value.status == SpoofStatus.IDLE) return
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                action = ACTION_SCRUB_ROUTE
                putExtra(EXTRA_ROUTE_FRACTION, fraction.coerceIn(0.0, 1.0))
            }
            runCatching { context.startService(intent) }
        }

        fun sendSetSpeed(context: Context, kmh: Double) {
            if (SpoofingStateHolder.telemetry.value.status == SpoofStatus.IDLE) return
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                action = ACTION_SET_SPEED
                putExtra(EXTRA_SPEED_KMH, kmh.coerceIn(0.5, 250.0))
            }
            runCatching { context.startService(intent) }
        }

        fun sendToggleJoystick(context: Context, show: Boolean) {
            if (SpoofingStateHolder.telemetry.value.status == SpoofStatus.IDLE) return
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                action = ACTION_TOGGLE_JOYSTICK
                putExtra(EXTRA_SHOW, show)
            }
            runCatching { context.startService(intent) }
        }

        fun sendToggleHud(context: Context, show: Boolean) {
            if (SpoofingStateHolder.telemetry.value.status == SpoofStatus.IDLE) return
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                action = ACTION_TOGGLE_HUD
                putExtra(EXTRA_SHOW, show)
            }
            runCatching { context.startService(intent) }
        }
    }
}
