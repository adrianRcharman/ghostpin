package com.ghostpin.app.engine

import com.ghostpin.app.data.db.HistoryEntity
import com.ghostpin.app.data.db.PlaylistEntity
import com.ghostpin.app.data.db.PlaylistStepEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.CooldownState
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.model.TelemetrySnapshot
import com.ghostpin.app.domain.ports.ElevationProvider
import com.ghostpin.app.domain.ports.HistoryRepository
import com.ghostpin.app.domain.ports.IpGeoProvider
import com.ghostpin.app.domain.ports.LocationInjector
import com.ghostpin.app.domain.ports.RoutesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.domain.realism.RealismConfig
import com.ghostpin.app.domain.realism.RealismEngine
import com.ghostpin.app.domain.safety.CooldownCalculator
import java.util.Locale

/**
 * Pure coroutine simulation coordinator decoupled from Android Service lifecycle.
 * Testable directly on JVM with fakes and TestDispatcher.
 */
class SpoofingSessionCoordinator(
    private val locationInjector: LocationInjector,
    private val realismEngine: RealismEngine,
    private val settingsStore: SettingsStore,
    private val historyRepository: HistoryRepository? = null,
    private val elevationProvider: ElevationProvider? = null,
    private val ipGeoProvider: IpGeoProvider? = null,
    private val routeEngine: RouteSimulationEngine = RouteSimulationEngine(),
    private val compassAzimuthProvider: () -> Double = { 0.0 },
    private val nowMs: () -> Long = { System.currentTimeMillis() },
    private val sessionRecorder: SpoofSessionRecorder? = null,
    private val routesRepository: RoutesRepository? = null
) {
    private val staticSource = StaticPinMotionSource()
    private val joystickSource = JoystickMotionSource(compassAzimuthProvider)
    private val routeSource = RouteMotionSource(routeEngine)
    private var patrolSource: GeofencePatrolMotionSource? = null
    private val playlistRunner = PlaylistRunner()

    var settings: AppSettings = AppSettings()
        private set
    var status: SpoofStatus = SpoofStatus.IDLE
        private set
    var currentBasePin: GeoPoint? = null
        private set
    var currentPinName: String = ""
        private set
    var lastBearing: Float = 0f
        private set
    var lastSpeedMps: Float = 0f
        private set
    var activeSpeedKmh: Double = 5.0
        private set
    var currentTerrainAltitude: Double = 15.0
        private set
    var tickCount: Long = 0L
        private set
    var lastJumpDistanceMeters: Double = 0.0
        private set
    var lastError: String? = null
        private set
    var lastElevationFetchPin: GeoPoint? = null
        private set
    var sessionStartedAtMs: Long = 0L
        private set
    var sessionDistanceMeters: Double = 0.0
        private set
    var resolvedPlaceName: String = ""
        private set

    fun updateResolvedPlaceName(place: String) {
        resolvedPlaceName = place
    }

    data class SettingsChangeResult(
        val wakeLockChanged: Boolean,
        val compassChanged: Boolean,
        val discreetChanged: Boolean
    )

    /**
     * Applies updated settings without clobbering active route speed on unrelated DataStore writes.
     */
    fun onSettingsUpdated(newSettings: AppSettings): SettingsChangeResult {
        val prev = settings
        settings = newSettings
        if (newSettings.defaultSpeedKmh != prev.defaultSpeedKmh) {
            activeSpeedKmh = newSettings.defaultSpeedKmh
        }
        return SettingsChangeResult(
            wakeLockChanged = newSettings.wakeLockEnabled != prev.wakeLockEnabled,
            compassChanged = newSettings.compassModeEnabled != prev.compassModeEnabled,
            discreetChanged = newSettings.discreetNotification != prev.discreetNotification
        )
    }

    fun setActiveSpeedOverride(kmh: Double) {
        if (kmh.isFinite() && kmh > 0.0) {
            activeSpeedKmh = kmh.coerceIn(0.5, 250.0)
        }
    }

    fun loadPersistedCooldown(s: AppSettings): CooldownState? {
        if (s.cooldownExpiresAtEpochMs > nowMs()) {
            return CooldownState(
                distanceMeters = s.cooldownDistanceMeters,
                recommendedTotalSeconds = s.cooldownRecommendedTotalSeconds,
                expiresAtEpochMs = s.cooldownExpiresAtEpochMs
            )
        }
        return null
    }

    data class StartOutcome(
        val started: Boolean,
        val error: String? = null,
        val snapshot: TelemetrySnapshot,
        val newCooldown: CooldownState? = null
    )

    suspend fun startOrTeleport(pin: GeoPoint, name: String, sourceType: String): StartOutcome {
        val startRes = locationInjector.startProviders()
        if (startRes.isFailure) {
            val msg = startRes.exceptionOrNull()?.message ?: "Failed to start mock location provider"
            lastError = msg
            return StartOutcome(
                started = false,
                error = msg,
                snapshot = buildSnapshot(isMockActive = false)
            )
        }

        val prev = currentBasePin
        val jumpDist = if (prev != null) GeoMath.haversineDistanceMeters(prev, pin) else 0.0
        lastJumpDistanceMeters = jumpDist

        if (routeEngine.isRunning) routeEngine.stop()
        patrolSource = null
        if (sourceType != "PLAYLIST") playlistRunner.stop()

        if (status == SpoofStatus.IDLE) {
            sessionStartedAtMs = nowMs()
            sessionDistanceMeters = 0.0
            resolvedPlaceName = ""
        }
        currentBasePin = pin
        currentPinName = name.ifBlank { String.format(Locale.US, "%.4f, %.4f", pin.lat, pin.lng) }
        status = SpoofStatus.ACTIVE
        lastError = null

        val newCooldown = if (jumpDist > 50.0 && settings.cooldownEnabled) {
            CooldownCalculator.createCooldownState(jumpDist)
        } else null

        settingsStore.update {
            it.copy(
                lastLat = pin.lat,
                lastLng = pin.lng,
                lastName = currentPinName,
                wasActiveBeforeShutdown = true,
                cooldownExpiresAtEpochMs = newCooldown?.expiresAtEpochMs ?: it.cooldownExpiresAtEpochMs,
                cooldownDistanceMeters = newCooldown?.distanceMeters ?: it.cooldownDistanceMeters,
                cooldownRecommendedTotalSeconds = newCooldown?.recommendedTotalSeconds ?: it.cooldownRecommendedTotalSeconds
            )
        }
        historyRepository?.insert(
            HistoryEntity(
                name = currentPinName,
                lat = pin.lat,
                lng = pin.lng,
                type = sourceType,
                distanceJumpedMeters = jumpDist,
                timestamp = nowMs()
            )
        )

        val snap = pushSingleFix(pin, 0f, lastBearing, cooldownRemainingSeconds = newCooldown?.remainingSeconds(nowMs()) ?: 0L)
        return StartOutcome(started = true, snapshot = snap, newCooldown = newCooldown)
    }

    suspend fun startRoute(
        name: String,
        points: List<RoutePoint>,
        mode: LoopMode,
        speedKmh: Double,
        originalTimingReplay: Boolean = settings.gpxOriginalTimingReplay
    ): StartOutcome {
        if (!routeEngine.loadAndStartRoutePoints(name, points, mode, originalTimingReplay)) {
            val msg = "Route requires at least 2 distinct valid points."
            lastError = msg
            return StartOutcome(started = false, error = msg, snapshot = buildSnapshot(false))
        }
        val startRes = locationInjector.startProviders()
        if (startRes.isFailure) {
            routeEngine.stop()
            val msg = startRes.exceptionOrNull()?.message ?: "Failed to start mock location provider"
            lastError = msg
            return StartOutcome(started = false, error = msg, snapshot = buildSnapshot(false))
        }

        patrolSource = null
        activeSpeedKmh = speedKmh.coerceIn(0.5, 250.0)
        val first = points.first().toGeoPoint()
        if (status == SpoofStatus.IDLE) {
            sessionStartedAtMs = nowMs()
            sessionDistanceMeters = 0.0
            resolvedPlaceName = ""
        }
        currentBasePin = first
        currentPinName = name.ifBlank { "Route" }
        status = SpoofStatus.ROUTE_PLAYING
        lastError = null

        settingsStore.update {
            it.copy(lastLat = first.lat, lastLng = first.lng, lastName = currentPinName, wasActiveBeforeShutdown = true)
        }
        historyRepository?.insert(
            HistoryEntity(
                name = "Route: $currentPinName",
                lat = first.lat,
                lng = first.lng,
                type = "ROUTE",
                distanceJumpedMeters = routeEngine.totalDistanceMeters,
                timestamp = nowMs()
            )
        )
        val snap = pushSingleFix(first, 0f, lastBearing)
        return StartOutcome(started = true, snapshot = snap)
    }

    suspend fun startPatrol(center: GeoPoint, radiusMeters: Double, speedKmh: Double, name: String): StartOutcome {
        val startRes = locationInjector.startProviders()
        if (startRes.isFailure) {
            val msg = startRes.exceptionOrNull()?.message ?: "Failed to start mock location provider"
            lastError = msg
            return StartOutcome(started = false, error = msg, snapshot = buildSnapshot(false))
        }
        if (routeEngine.isRunning) routeEngine.stop()
        patrolSource = GeofencePatrolMotionSource(center, radiusMeters.coerceAtLeast(25.0))
        activeSpeedKmh = speedKmh.coerceIn(0.5, 250.0)
        if (status == SpoofStatus.IDLE) {
            sessionStartedAtMs = nowMs()
            sessionDistanceMeters = 0.0
            resolvedPlaceName = ""
        }
        currentBasePin = center
        currentPinName = name.ifBlank { "Geofence Patrol" }
        status = SpoofStatus.ACTIVE
        lastError = null

        settingsStore.update {
            it.copy(lastLat = center.lat, lastLng = center.lng, lastName = currentPinName, wasActiveBeforeShutdown = true)
        }
        historyRepository?.insert(
            HistoryEntity(
                name = "Patrol: $currentPinName",
                lat = center.lat,
                lng = center.lng,
                type = "PATROL",
                distanceJumpedMeters = 0.0,
                timestamp = nowMs()
            )
        )
        val snap = pushSingleFix(center, 0f, lastBearing)
        return StartOutcome(started = true, snapshot = snap)
    }

    fun pause(): TelemetrySnapshot {
        when (status) {
            SpoofStatus.ACTIVE -> status = SpoofStatus.PAUSED
            SpoofStatus.ROUTE_PLAYING -> {
                routeEngine.pause()
                status = SpoofStatus.ROUTE_PAUSED
            }
            else -> Unit
        }
        return buildSnapshot(isMockActive = locationInjector.isProviderActive)
    }

    fun resume(): TelemetrySnapshot {
        when (status) {
            SpoofStatus.PAUSED -> status = SpoofStatus.ACTIVE
            SpoofStatus.ROUTE_PAUSED -> {
                routeEngine.resume()
                status = SpoofStatus.ROUTE_PLAYING
            }
            else -> Unit
        }
        return buildSnapshot(isMockActive = locationInjector.isProviderActive)
    }

    fun stopRoute(): TelemetrySnapshot {
        routeEngine.stop()
        patrolSource = null
        playlistRunner.stop()
        if (currentBasePin != null && status != SpoofStatus.IDLE) {
            status = SpoofStatus.ACTIVE
        }
        lastSpeedMps = 0f
        return buildSnapshot(isMockActive = locationInjector.isProviderActive)
    }

    suspend fun startPlaylist(playlist: PlaylistEntity, steps: List<PlaylistStepEntity>): StartOutcome {
        val firstStep = playlistRunner.start(playlist, steps)
            ?: return StartOutcome(false, "Playlist has no steps", buildSnapshot(false))
        return executePlaylistStep(firstStep, maxRedirects = steps.size)
    }

    fun stopPlaylist(): TelemetrySnapshot {
        playlistRunner.stop()
        return buildSnapshot(isMockActive = locationInjector.isProviderActive)
    }

    private suspend fun executePlaylistStep(step: PlaylistStepEntity, maxRedirects: Int = 1): StartOutcome {
        val fallback = currentBasePin ?: GeoPoint(settings.lastLat, settings.lastLng, settings.manualAltitudeMeters)
        return when (step.stepType) {
            PlaylistRunner.STEP_TELEPORT -> {
                val target = playlistRunner.targetPointOrNull(step, fallback)
                val outcome = startOrTeleport(target, step.label.ifBlank { playlistRunner.playlistName }, "PLAYLIST")
                if (outcome.started && step.durationSeconds <= 0L && maxRedirects > 0) {
                    val adv = playlistRunner.advanceToNextStep()
                    if (adv is PlaylistRunner.StepAdvanceResult.StartStep) {
                        return executePlaylistStep(adv.step, maxRedirects - 1)
                    }
                }
                outcome
            }
            PlaylistRunner.STEP_PATROL -> {
                val center = playlistRunner.targetPointOrNull(step, fallback)
                startPatrol(
                    center = center,
                    radiusMeters = step.radiusMeters.coerceAtLeast(25.0),
                    speedKmh = step.speedKmh.takeIf { it > 0.0 } ?: settings.defaultSpeedKmh,
                    name = step.label.ifBlank { playlistRunner.playlistName }
                )
            }
            PlaylistRunner.STEP_ROUTE -> {
                val route = step.routeId?.let { routesRepository?.getById(it) }
                val pts = route?.let { routesRepository?.decodeRoutePoints(it) }.orEmpty()
                if (pts.size < 2) {
                    if (maxRedirects > 0) {
                        val adv = playlistRunner.advanceToNextStep()
                        if (adv is PlaylistRunner.StepAdvanceResult.StartStep) {
                            return executePlaylistStep(adv.step, maxRedirects - 1)
                        }
                    }
                    playlistRunner.stop()
                    StartOutcome(false, "Playlist route step missing or invalid", buildSnapshot(false))
                } else {
                    startRoute(
                        name = step.label.ifBlank { route!!.name },
                        points = pts,
                        mode = LoopMode.STOP,
                        speedKmh = step.speedKmh.takeIf { it > 0.0 } ?: route!!.defaultSpeedKmh
                    )
                }
            }
            else -> {
                // WAIT step: hold current pin (or step coords if specified) for durationSeconds
                val holdPt = playlistRunner.targetPointOrNull(step, fallback)
                startOrTeleport(holdPt, step.label.ifBlank { "Wait" }, "PLAYLIST")
            }
        }
    }

    suspend fun advancePlaylistIfNeeded(deltaTimeMs: Long, routeCompleted: Boolean): StartOutcome? {
        if (!playlistRunner.isActive) return null
        val isPaused = status == SpoofStatus.PAUSED || status == SpoofStatus.ROUTE_PAUSED
        return when (val res = playlistRunner.onTick(deltaTimeMs, isPaused, routeCompleted)) {
            is PlaylistRunner.StepAdvanceResult.StartStep -> executePlaylistStep(res.step, maxRedirects = playlistRunner.steps.size)
            PlaylistRunner.StepAdvanceResult.Completed -> {
                patrolSource = null
                lastSpeedMps = 0f
                if (status != SpoofStatus.IDLE) status = SpoofStatus.ACTIVE
                null
            }
            else -> null
        }
    }

    val isPlaylistActive: Boolean get() = playlistRunner.isActive

    fun scrubRoute(fraction: Double): TelemetrySnapshot? {
        val sample = routeEngine.scrubTo(fraction) ?: return null
        currentBasePin = sample.point
        lastBearing = sample.bearingDegrees.toFloat()
        return pushSingleFix(sample.point, 0f, lastBearing)
    }

    fun moveVector(bearingDeg: Float, distanceMeters: Double): TelemetrySnapshot? {
        val curr = currentBasePin ?: return null
        val next = GeoMath.offsetPoint(curr, distanceMeters, bearingDeg.toDouble())
        currentBasePin = next
        lastBearing = bearingDeg
        return pushSingleFix(next, (activeSpeedKmh / 3.6).toFloat(), bearingDeg)
    }

    /**
     * Advances simulation by [deltaTimeMs] and pushes a fresh mock fix in ALL non-IDLE states
     * (including PAUSED and ROUTE_PAUSED to prevent stale fix expiry & real GPS bleed-through!).
     */
    fun stepTick(deltaTimeMs: Long, cooldownRemainingSeconds: Long = 0L): TelemetrySnapshot? {
        val basePin = currentBasePin ?: return null
        if (status == SpoofStatus.IDLE) return null

        val source: MotionSource = when (status) {
            SpoofStatus.ROUTE_PLAYING -> routeSource
            SpoofStatus.ACTIVE -> patrolSource ?: joystickSource
            SpoofStatus.PAUSED, SpoofStatus.ROUTE_PAUSED -> staticSource
            SpoofStatus.IDLE -> return null
        }

        val frame = source.nextFrame(
            currentPin = basePin,
            currentBearingDeg = lastBearing,
            deltaTimeMs = deltaTimeMs,
            activeSpeedKmh = activeSpeedKmh,
            settings = settings
        )
        val stepDist = GeoMath.haversineDistanceMeters(basePin, frame.point)
        if (stepDist.isFinite() && stepDist > 0.0) {
            sessionDistanceMeters += stepDist
        }
        currentBasePin = frame.point
        lastBearing = frame.bearingDegrees
        lastSpeedMps = frame.speedMps

        val snap = pushSingleFix(frame.point, frame.speedMps, frame.bearingDegrees, cooldownRemainingSeconds)
        if (frame.completed) {
            status = SpoofStatus.ACTIVE
            lastSpeedMps = 0f
            return snap.copy(status = status, speedMps = 0f)
        }
        return snap
    }

    suspend fun stopAll(): TelemetrySnapshot {
        routeEngine.stop()
        patrolSource = null
        playlistRunner.stop()
        JoystickVectorSource.reset()
        locationInjector.safeStopAndRestoreRealGps()
        status = SpoofStatus.IDLE
        lastSpeedMps = 0f
        lastError = null
        sessionStartedAtMs = 0L
        sessionDistanceMeters = 0.0
        resolvedPlaceName = ""
        settingsStore.update { it.copy(wasActiveBeforeShutdown = false) }
        return TelemetrySnapshot(
            status = SpoofStatus.IDLE,
            targetPin = currentBasePin,
            pinName = currentPinName,
            pollingRateMs = settings.pollingRateMs,
            isMockFlagActive = false,
            timestampMs = nowMs()
        )
    }

    fun shouldRefreshElevation(pin: GeoPoint): Boolean {
        if (!settings.autoAltitudeEnabled) return false
        val prev = lastElevationFetchPin ?: return true
        return GeoMath.haversineDistanceMeters(prev, pin) > 150.0
    }

    suspend fun refreshElevation(pin: GeoPoint, force: Boolean = false) {
        if (!settings.autoAltitudeEnabled && !force) return
        val provider = elevationProvider ?: return
        lastElevationFetchPin = pin
        currentTerrainAltitude = provider.getElevationMeters(
            lat = pin.lat,
            lng = pin.lng,
            fallback = settings.manualAltitudeMeters,
            customBaseUrl = settings.customElevationUrl
        )
    }

    suspend fun checkVpnMismatch(pin: GeoPoint) = ipGeoProvider?.checkMismatch(pin.lat, pin.lng)

    fun activeRoutePoints(): List<GeoPoint> = routeEngine.getCurrentRoutePoints()

    private fun pushSingleFix(
        basePin: GeoPoint,
        speedMps: Float,
        bearingDeg: Float,
        cooldownRemainingSeconds: Long = 0L
    ): TelemetrySnapshot {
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
        val res = locationInjector.pushLocation(fix)
        lastError = if (res.isFailure) res.exceptionOrNull()?.message else null
        tickCount += 1L
        val fixTimestampMs = nowMs()
        if (res.isSuccess) {
            sessionRecorder?.record(fix, fixTimestampMs)
        }

        val joy = JoystickVectorSource.vector.value
        return TelemetrySnapshot(
            status = status,
            targetPin = basePin,
            actualEmitted = fix.point,
            pinName = currentPinName,
            accuracyMeters = fix.accuracyMeters,
            speedMps = fix.speedMps,
            bearingDegrees = fix.bearingDegrees,
            pollingRateMs = settings.pollingRateMs,
            isMockFlagActive = res.isSuccess && locationInjector.isProviderActive,
            isSprinting = joy.isSprinting,
            isAutoWalkLocked = joy.isAutoWalkLocked,
            routeProgressFraction = routeEngine.progressFraction,
            routeDistanceMeters = routeEngine.totalDistanceMeters,
            routeRemainingMeters = routeEngine.remainingMeters,
            routePausedAtIntersection = routeEngine.isPausedAtIntersection,
            cooldownRemainingSeconds = cooldownRemainingSeconds,
            lastJumpDistanceMeters = lastJumpDistanceMeters,
            lastError = lastError,
            tickCount = tickCount,
            timestampMs = fixTimestampMs,
            activePlaylistName = playlistRunner.playlistName,
            activePlaylistStepIndex = if (playlistRunner.isActive) playlistRunner.currentStepIndex + 1 else 0,
            activePlaylistStepCount = if (playlistRunner.isActive) playlistRunner.steps.size else 0,
            activePlaylistStepLabel = playlistRunner.displayLabel(),
            sessionDistanceMeters = sessionDistanceMeters,
            sessionElapsedSeconds = if (sessionStartedAtMs > 0L) ((fixTimestampMs - sessionStartedAtMs) / 1000L).coerceAtLeast(0L) else 0L,
            resolvedPlaceName = resolvedPlaceName
        )
    }

    private fun buildSnapshot(isMockActive: Boolean): TelemetrySnapshot {
        val now = nowMs()
        return TelemetrySnapshot(
            status = status,
            targetPin = currentBasePin,
            pinName = currentPinName,
            speedMps = lastSpeedMps,
            bearingDegrees = lastBearing,
            pollingRateMs = settings.pollingRateMs,
            isMockFlagActive = isMockActive,
            routeProgressFraction = routeEngine.progressFraction,
            routeDistanceMeters = routeEngine.totalDistanceMeters,
            routeRemainingMeters = routeEngine.remainingMeters,
            routePausedAtIntersection = routeEngine.isPausedAtIntersection,
            lastJumpDistanceMeters = lastJumpDistanceMeters,
            lastError = lastError,
            tickCount = tickCount,
            timestampMs = now,
            activePlaylistName = playlistRunner.playlistName,
            activePlaylistStepIndex = if (playlistRunner.isActive) playlistRunner.currentStepIndex + 1 else 0,
            activePlaylistStepCount = if (playlistRunner.isActive) playlistRunner.steps.size else 0,
            activePlaylistStepLabel = playlistRunner.displayLabel(),
            sessionDistanceMeters = sessionDistanceMeters,
            sessionElapsedSeconds = if (sessionStartedAtMs > 0L) ((now - sessionStartedAtMs) / 1000L).coerceAtLeast(0L) else 0L,
            resolvedPlaceName = resolvedPlaceName
        )
    }
}
