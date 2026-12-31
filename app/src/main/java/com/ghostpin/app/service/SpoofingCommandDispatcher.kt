package com.ghostpin.app.service

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.ports.PlaylistsRepository
import com.ghostpin.app.domain.ports.ProfilesRepository
import com.ghostpin.app.domain.ports.RoutesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.domain.route.RoutePhysics
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

sealed class SpoofCommand {
    data class Teleport(
        val lat: Double,
        val lng: Double,
        val name: String = "",
        val sourceType: String = "TELEPORT"
    ) : SpoofCommand()

    data class StartRouteById(
        val routeId: Long,
        val speedKmhOverride: Double? = null,
        val loopModeOverride: LoopMode? = null,
        val sourceType: String = "ROUTE"
    ) : SpoofCommand()

    data class StartRouteByName(
        val routeName: String,
        val sourceType: String = "ROUTE"
    ) : SpoofCommand()

    data class StartRoutePoints(
        val name: String,
        val points: List<RoutePoint>,
        val loopMode: LoopMode = LoopMode.STOP,
        val speedKmh: Double? = null,
        val originalTimingReplay: Boolean = false
    ) : SpoofCommand()

    data class StartPatrol(
        val centerLat: Double,
        val centerLng: Double,
        val radiusMeters: Double,
        val speedKmh: Double? = null,
        val name: String = "Geofence Patrol"
    ) : SpoofCommand()

    data object Pause : SpoofCommand()
    data object Resume : SpoofCommand()
    data object Stop : SpoofCommand()
    data object StopRoute : SpoofCommand()
    data class StartPlaylistById(
        val playlistId: Long,
        val sourceType: String = "PLAYLIST"
    ) : SpoofCommand()
    data object StopPlaylist : SpoofCommand()

    data class SetSpeed(val speedKmh: Double) : SpoofCommand()

    data class MoveVector(
        val bearingDegrees: Double,
        val distanceMeters: Double
    ) : SpoofCommand()

    data class ScrubRoute(val fraction: Double) : SpoofCommand()
    data class ToggleJoystick(val show: Boolean) : SpoofCommand()
    data class ToggleHud(val show: Boolean) : SpoofCommand()

    data class ApplyProfileById(val profileId: Long) : SpoofCommand()
    data class ApplyProfileByName(val profileName: String) : SpoofCommand()
}

data class CommandResult(
    val ok: Boolean,
    val message: String = "",
    val deferredToNotification: Boolean = false
)

/**
 * Single centralized command entry point for UI ViewModels, BroadcastReceiver,
 * LocalApiServer (REST + WebSocket), ScheduleTriggerReceiver, BootCompletedReceiver,
 * Quick Settings Tile, and Home Screen Widgets.
 *
 * Performs consistent validation, avoids Android 8+ background startService crashes
 * when IDLE, and catches Android 14/15 ForegroundServiceStartNotAllowedException
 * with a tap-to-resume notification fallback.
 */
class SpoofingCommandDispatcher(
    private val context: Context,
    private val routesRepository: RoutesRepository,
    private val profilesRepository: ProfilesRepository,
    private val settingsStore: SettingsStore,
    private val playlistsRepository: PlaylistsRepository? = null
) {
    private val json = Json { encodeDefaults = true; ignoreUnknownKeys = true }

    suspend fun dispatch(command: SpoofCommand): CommandResult {
        return when (command) {
            is SpoofCommand.Teleport -> dispatchTeleport(command)
            is SpoofCommand.StartRouteById -> dispatchStartRouteById(command)
            is SpoofCommand.StartRouteByName -> dispatchStartRouteByName(command)
            is SpoofCommand.StartRoutePoints -> dispatchStartRoutePoints(command)
            is SpoofCommand.StartPatrol -> dispatchStartPatrol(command)
            SpoofCommand.Pause -> dispatchControlIfActive(SpoofingForegroundService.ACTION_PAUSE, "paused")
            SpoofCommand.Resume -> dispatchControlIfActive(SpoofingForegroundService.ACTION_RESUME, "resumed")
            SpoofCommand.Stop -> {
                if (SpoofingStateHolder.telemetry.value.status == SpoofStatus.IDLE) {
                    CommandResult(true, "Already idle")
                } else {
                    dispatchControlIfActive(SpoofingForegroundService.ACTION_KILL_SWITCH, "stopped")
                }
            }
            SpoofCommand.StopRoute -> dispatchControlIfActive(SpoofingForegroundService.ACTION_STOP_ROUTE, "route_stopped")
            is SpoofCommand.StartPlaylistById -> dispatchStartPlaylistById(command)
            SpoofCommand.StopPlaylist -> dispatchControlIfActive(SpoofingForegroundService.ACTION_STOP_PLAYLIST, "playlist_stopped")
            is SpoofCommand.SetSpeed -> dispatchSetSpeed(command.speedKmh)
            is SpoofCommand.MoveVector -> dispatchMoveVector(command)
            is SpoofCommand.ScrubRoute -> dispatchScrubRoute(command.fraction)
            is SpoofCommand.ToggleJoystick -> dispatchOverlayToggle(SpoofingForegroundService.ACTION_TOGGLE_JOYSTICK, command.show)
            is SpoofCommand.ToggleHud -> dispatchOverlayToggle(SpoofingForegroundService.ACTION_TOGGLE_HUD, command.show)
            is SpoofCommand.ApplyProfileById -> {
                val profile = profilesRepository.getById(command.profileId)
                    ?: return CommandResult(false, "Profile not found")
                settingsStore.applyProfile(profile)
                CommandResult(true, "Applied profile ${profile.name}")
            }
            is SpoofCommand.ApplyProfileByName -> {
                val profile = profilesRepository.getByName(command.profileName)
                    ?: return CommandResult(false, "Profile not found")
                settingsStore.applyProfile(profile)
                CommandResult(true, "Applied profile ${profile.name}")
            }
        }
    }

    private fun dispatchTeleport(cmd: SpoofCommand.Teleport): CommandResult {
        if (!isValidCoord(cmd.lat, cmd.lng)) {
            return CommandResult(false, "Coordinates out of range or non-finite")
        }
        val intent = Intent(context, SpoofingForegroundService::class.java).apply {
            action = SpoofingForegroundService.ACTION_TELEPORT
            putExtra(SpoofingForegroundService.EXTRA_LAT, cmd.lat)
            putExtra(SpoofingForegroundService.EXTRA_LNG, cmd.lng)
            putExtra(SpoofingForegroundService.EXTRA_NAME, cmd.name)
            putExtra(SpoofingForegroundService.EXTRA_SOURCE_TYPE, cmd.sourceType)
        }
        return startForegroundSafe(intent, cmd.name.ifBlank { "Teleport" }, cmd.lat, cmd.lng)
    }

    private suspend fun dispatchStartRouteById(cmd: SpoofCommand.StartRouteById): CommandResult {
        if (cmd.routeId <= 0L) return CommandResult(false, "Invalid route_id")
        val route = routesRepository.getById(cmd.routeId)
            ?: return CommandResult(false, "Route not found")
        val pts = routesRepository.decodeRoutePoints(route)
        val mode = cmd.loopModeOverride
            ?: runCatching { LoopMode.valueOf(route.loopMode) }.getOrDefault(LoopMode.STOP)
        val speed = cmd.speedKmhOverride ?: route.defaultSpeedKmh
        val settings = settingsStore.current()
        return dispatchStartRoutePoints(
            SpoofCommand.StartRoutePoints(
                name = route.name,
                points = pts,
                loopMode = mode,
                speedKmh = speed,
                originalTimingReplay = settings.gpxOriginalTimingReplay
            )
        )
    }

    private suspend fun dispatchStartRouteByName(cmd: SpoofCommand.StartRouteByName): CommandResult {
        if (cmd.routeName.isBlank()) return CommandResult(false, "Empty route_name")
        val route = routesRepository.getAll()
            .firstOrNull { it.name.equals(cmd.routeName.trim(), ignoreCase = true) }
            ?: return CommandResult(false, "Route not found")
        return dispatchStartRouteById(SpoofCommand.StartRouteById(route.id, sourceType = cmd.sourceType))
    }

    private suspend fun dispatchStartRoutePoints(cmd: SpoofCommand.StartRoutePoints): CommandResult {
        val validPts = cmd.points.filter { isValidCoord(it.lat, it.lng) }
        if (validPts.size < 2) {
            return CommandResult(false, "Route requires at least 2 valid points")
        }
        val totalDist = RoutePhysics(validPts.map { it.toGeoPoint() }).totalDistanceMeters
        if (totalDist <= 0.0) {
            return CommandResult(false, "Route total distance must be greater than 0m")
        }
        val speed = (cmd.speedKmh ?: settingsStore.current().defaultSpeedKmh)
        if (!speed.isFinite() || speed <= 0.0) {
            return CommandResult(false, "Invalid speed")
        }
        val serialized = json.encodeToString(ListSerializer(RoutePoint.serializer()), validPts)
        val intent = Intent(context, SpoofingForegroundService::class.java).apply {
            action = SpoofingForegroundService.ACTION_START_ROUTE
            putExtra(SpoofingForegroundService.EXTRA_NAME, cmd.name.ifBlank { "Route" })
            putExtra(SpoofingForegroundService.EXTRA_ROUTE_POINTS_JSON, serialized)
            putExtra(SpoofingForegroundService.EXTRA_LOOP_MODE, cmd.loopMode.name)
            putExtra(SpoofingForegroundService.EXTRA_SPEED_KMH, speed.coerceIn(0.5, 250.0))
        }
        val first = validPts.first()
        return startForegroundSafe(intent, cmd.name.ifBlank { "Route" }, first.lat, first.lng)
    }

    private suspend fun dispatchStartPlaylistById(cmd: SpoofCommand.StartPlaylistById): CommandResult {
        if (cmd.playlistId <= 0L) return CommandResult(false, "Invalid playlist_id")
        val repo = playlistsRepository ?: return CommandResult(false, "Playlists not configured")
        val data = repo.getWithSteps(cmd.playlistId) ?: return CommandResult(false, "Playlist not found")
        if (data.steps.isEmpty()) return CommandResult(false, "Playlist has no steps")
        val first = data.steps.first()
        val settings = settingsStore.current()
        val fallbackLat = if (first.lat.isFinite() && first.lat != 0.0) first.lat else settings.lastLat
        val fallbackLng = if (first.lng.isFinite() && first.lng != 0.0) first.lng else settings.lastLng
        val intent = Intent(context, SpoofingForegroundService::class.java).apply {
            action = SpoofingForegroundService.ACTION_START_PLAYLIST
            putExtra(SpoofingForegroundService.EXTRA_PLAYLIST_ID, cmd.playlistId)
            putExtra(SpoofingForegroundService.EXTRA_NAME, data.playlist.name)
        }
        return startForegroundSafe(intent, data.playlist.name, fallbackLat, fallbackLng)
    }

    private suspend fun dispatchStartPatrol(cmd: SpoofCommand.StartPatrol): CommandResult {
        if (!isValidCoord(cmd.centerLat, cmd.centerLng)) {
            return CommandResult(false, "Invalid patrol center coordinates")
        }
        if (!cmd.radiusMeters.isFinite() || cmd.radiusMeters < 20.0) {
            return CommandResult(false, "Patrol radius must be at least 20m")
        }
        val speed = cmd.speedKmh ?: settingsStore.current().defaultSpeedKmh
        if (!speed.isFinite() || speed <= 0.0) {
            return CommandResult(false, "Invalid patrol speed")
        }
        val intent = Intent(context, SpoofingForegroundService::class.java).apply {
            action = SpoofingForegroundService.ACTION_START_PATROL
            putExtra(SpoofingForegroundService.EXTRA_LAT, cmd.centerLat)
            putExtra(SpoofingForegroundService.EXTRA_LNG, cmd.centerLng)
            putExtra(SpoofingForegroundService.EXTRA_RADIUS_METERS, cmd.radiusMeters.coerceAtLeast(20.0))
            putExtra(SpoofingForegroundService.EXTRA_SPEED_KMH, speed.coerceIn(0.5, 250.0))
            putExtra(SpoofingForegroundService.EXTRA_NAME, cmd.name.ifBlank { "Geofence Patrol" })
        }
        return startForegroundSafe(intent, cmd.name.ifBlank { "Geofence Patrol" }, cmd.centerLat, cmd.centerLng)
    }

    private suspend fun dispatchSetSpeed(speedKmh: Double): CommandResult {
        if (!speedKmh.isFinite() || speedKmh <= 0.0) {
            return CommandResult(false, "speed_kmh must be a positive finite number")
        }
        val clamped = speedKmh.coerceIn(0.5, 250.0)
        settingsStore.update { it.copy(defaultSpeedKmh = clamped) }
        if (SpoofingStateHolder.telemetry.value.status != SpoofStatus.IDLE) {
            val intent = Intent(context, SpoofingForegroundService::class.java).apply {
                action = SpoofingForegroundService.ACTION_SET_SPEED
                putExtra(SpoofingForegroundService.EXTRA_SPEED_KMH, clamped)
            }
            sendServiceSafe(intent)
        }
        return CommandResult(true, "Speed set to $clamped km/h")
    }

    private fun dispatchMoveVector(cmd: SpoofCommand.MoveVector): CommandResult {
        if (!cmd.bearingDegrees.isFinite() || !cmd.distanceMeters.isFinite() || cmd.distanceMeters <= 0.0) {
            return CommandResult(false, "Invalid bearing or distance")
        }
        if (SpoofingStateHolder.telemetry.value.status == SpoofStatus.IDLE) {
            return CommandResult(false, "Spoofing is not active")
        }
        val intent = Intent(context, SpoofingForegroundService::class.java).apply {
            action = SpoofingForegroundService.ACTION_MOVE_VECTOR
            putExtra(SpoofingForegroundService.EXTRA_BEARING, cmd.bearingDegrees.toFloat())
            putExtra(SpoofingForegroundService.EXTRA_DISTANCE_METERS, cmd.distanceMeters.coerceAtMost(50_000.0))
        }
        return sendServiceSafe(intent)
    }

    private fun dispatchScrubRoute(fraction: Double): CommandResult {
        if (!fraction.isFinite()) return CommandResult(false, "Invalid route fraction")
        if (SpoofingStateHolder.telemetry.value.status == SpoofStatus.IDLE) {
            return CommandResult(false, "Spoofing is not active")
        }
        val intent = Intent(context, SpoofingForegroundService::class.java).apply {
            action = SpoofingForegroundService.ACTION_SCRUB_ROUTE
            putExtra(SpoofingForegroundService.EXTRA_ROUTE_FRACTION, fraction.coerceIn(0.0, 1.0))
        }
        return sendServiceSafe(intent)
    }

    private fun dispatchOverlayToggle(action: String, show: Boolean): CommandResult {
        if (SpoofingStateHolder.telemetry.value.status == SpoofStatus.IDLE) {
            return CommandResult(false, "Start spoofing before showing overlays")
        }
        val intent = Intent(context, SpoofingForegroundService::class.java).apply {
            this.action = action
            putExtra(SpoofingForegroundService.EXTRA_SHOW, show)
        }
        return sendServiceSafe(intent)
    }

    private fun dispatchControlIfActive(action: String, label: String): CommandResult {
        if (SpoofingStateHolder.telemetry.value.status == SpoofStatus.IDLE) {
            return CommandResult(true, "Already idle ($label no-op)")
        }
        val intent = Intent(context, SpoofingForegroundService::class.java).apply {
            this.action = action
        }
        return sendServiceSafe(intent)
    }

    private fun sendServiceSafe(intent: Intent): CommandResult {
        return try {
            context.startService(intent)
            CommandResult(true, "Dispatched")
        } catch (e: IllegalStateException) {
            CommandResult(false, "Service unavailable in background: ${e.message}")
        } catch (e: SecurityException) {
            CommandResult(false, "Permission denied: ${e.message}")
        }
    }

    private fun startForegroundSafe(intent: Intent, label: String, lat: Double, lng: Double): CommandResult {
        return try {
            ContextCompat.startForegroundService(context, intent)
            CommandResult(true, "Started $label")
        } catch (_: IllegalStateException) {
            // Covers both IllegalStateException and ForegroundServiceStartNotAllowedException (API 31+).
            NotificationHelper.showResumeFallbackNotification(context, label, lat, lng)
            CommandResult(
                ok = false,
                message = "Android blocked background location start; tap notification to resume.",
                deferredToNotification = true
            )
        } catch (_: SecurityException) {
            NotificationHelper.showResumeFallbackNotification(context, label, lat, lng)
            CommandResult(
                ok = false,
                message = "Android blocked background location start; tap notification to resume.",
                deferredToNotification = true
            )
        } catch (e: RuntimeException) {
            CommandResult(false, e.message ?: "Failed to start spoofing service")
        }
    }

    companion object {
        fun isValidCoord(lat: Double, lng: Double): Boolean =
            lat.isFinite() && lng.isFinite() && lat in -90.0..90.0 && lng in -180.0..180.0
    }
}
