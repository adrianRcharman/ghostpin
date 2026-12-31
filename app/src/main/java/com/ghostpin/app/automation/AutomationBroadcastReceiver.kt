package com.ghostpin.app.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ghostpin.app.GhostPinApp
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.service.SpoofingForegroundService
import com.ghostpin.app.service.SpoofingStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.json.JSONObject

/**
 * Tasker / MacroDroid & ADB Broadcast Intents API.
 *
 * Example ADB commands:
 *   adb shell am broadcast -a com.ghostpin.app.ACTION_TELEPORT --ef lat 35.6762 --ef lng 139.6503 --es name "Tokyo"
 *   adb shell am broadcast -a com.ghostpin.app.ACTION_SET_SPEED --ef speed_kmh 12.5
 *   adb shell am broadcast -a com.ghostpin.app.ACTION_STOP_MOCK
 *   adb shell am broadcast -a com.ghostpin.app.ACTION_QUERY_STATUS
 */
class AutomationBroadcastReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as GhostPinApp
                val settings = app.settingsRepository.current()
                if (!settings.automationBroadcastEnabled) {
                    setResultData("""{"ok":false,"error":"Broadcast API disabled in settings"}""")
                    return@launch
                }

                if (settings.automationApiKey.isNotBlank()) {
                    val provided = intent.getStringExtra("api_key").orEmpty()
                    if (provided != settings.automationApiKey) {
                        setResultData("""{"ok":false,"error":"Invalid api_key"}""")
                        return@launch
                    }
                }

                when (action) {
                    ACTION_START_MOCK, ACTION_TELEPORT -> {
                        val lat = getDoubleOrFloat(intent, "lat", settings.lastLat)
                        val lng = getDoubleOrFloat(intent, "lng", settings.lastLng)
                        val name = intent.getStringExtra("name").orEmpty()
                        if (lat in -90.0..90.0 && lng in -180.0..180.0) {
                            SpoofingForegroundService.sendTeleport(context, lat, lng, name, "AUTOMATION")
                            setResultData("""{"ok":true,"action":"teleport","lat":$lat,"lng":$lng}""")
                        } else {
                            setResultData("""{"ok":false,"error":"Coordinates out of range"}""")
                        }
                    }
                    ACTION_STOP_MOCK -> {
                        SpoofingForegroundService.sendAction(context, SpoofingForegroundService.ACTION_KILL_SWITCH)
                        setResultData("""{"ok":true,"action":"stop"}""")
                    }
                    ACTION_PAUSE_MOCK -> {
                        SpoofingForegroundService.sendAction(context, SpoofingForegroundService.ACTION_PAUSE)
                        setResultData("""{"ok":true,"action":"pause"}""")
                    }
                    ACTION_RESUME_MOCK -> {
                        SpoofingForegroundService.sendAction(context, SpoofingForegroundService.ACTION_RESUME)
                        setResultData("""{"ok":true,"action":"resume"}""")
                    }
                    ACTION_SET_SPEED -> {
                        val speed = getDoubleOrFloat(intent, "speed_kmh", settings.defaultSpeedKmh)
                        SpoofingForegroundService.sendSetSpeed(context, speed)
                        setResultData("""{"ok":true,"action":"set_speed","speed_kmh":$speed}""")
                    }
                    ACTION_MOVE_VECTOR -> {
                        val bearing = getDoubleOrFloat(intent, "bearing", 0.0).toFloat()
                        val distance = getDoubleOrFloat(intent, "distance_meters", 15.0)
                        val svc = Intent(context, SpoofingForegroundService::class.java).apply {
                            this.action = SpoofingForegroundService.ACTION_MOVE_VECTOR
                            putExtra(SpoofingForegroundService.EXTRA_BEARING, bearing)
                            putExtra(SpoofingForegroundService.EXTRA_DISTANCE_METERS, distance)
                        }
                        context.startService(svc)
                        setResultData("""{"ok":true,"action":"move_vector","bearing":$bearing,"distance":$distance}""")
                    }
                    ACTION_START_ROUTE -> {
                        val routeName = intent.getStringExtra("route_name").orEmpty()
                        val routeId = intent.getLongExtra("route_id", -1L)
                        val route = when {
                            routeId > 0L -> app.database.savedRouteDao().getById(routeId)
                            routeName.isNotBlank() -> app.database.savedRouteDao().getAll()
                                .firstOrNull { it.name.equals(routeName, ignoreCase = true) }
                            else -> null
                        }
                        if (route != null) {
                            val pts = runCatching {
                                Json.decodeFromString(
                                    ListSerializer(GeoPoint.serializer()),
                                    route.snappedPointsJson.ifBlank { route.waypointsJson }
                                )
                            }.getOrDefault(emptyList())
                            val mode = runCatching { LoopMode.valueOf(route.loopMode) }.getOrDefault(LoopMode.STOP)
                            if (pts.size >= 2) {
                                SpoofingForegroundService.sendStartRoute(context, route.name, pts, mode, route.defaultSpeedKmh)
                                setResultData("""{"ok":true,"action":"start_route","route":"${route.name}"}""")
                            } else {
                                setResultData("""{"ok":false,"error":"Route has fewer than 2 points"}""")
                            }
                        } else {
                            setResultData("""{"ok":false,"error":"Route not found"}""")
                        }
                    }
                    ACTION_QUERY_STATUS -> {
                        val t = SpoofingStateHolder.telemetry.value
                        val json = JSONObject().apply {
                            put("ok", true)
                            put("status", t.status.name)
                            put("mock_active", t.isMockFlagActive)
                            put("lat", t.actualEmitted?.lat ?: t.targetPin?.lat ?: 0.0)
                            put("lng", t.actualEmitted?.lng ?: t.targetPin?.lng ?: 0.0)
                            put("alt", t.actualEmitted?.alt ?: 0.0)
                            put("speed_kmh", t.speedMps * 3.6)
                            put("bearing", t.bearingDegrees)
                            put("accuracy", t.accuracyMeters)
                            put("cooldown_remaining_s", t.cooldownRemainingSeconds)
                        }.toString()
                        setResultData(json)
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }

    private fun getDoubleOrFloat(intent: Intent, key: String, fallback: Double): Double {
        val extras = intent.extras ?: return fallback
        if (!extras.containsKey(key)) return fallback
        return when (val v = extras.get(key)) {
            is Double -> v
            is Float -> v.toDouble()
            is Int -> v.toDouble()
            is Long -> v.toDouble()
            is String -> v.toDoubleOrNull() ?: fallback
            else -> fallback
        }
    }

    companion object {
        const val ACTION_START_MOCK = "com.ghostpin.app.ACTION_START_MOCK"
        const val ACTION_TELEPORT = "com.ghostpin.app.ACTION_TELEPORT"
        const val ACTION_STOP_MOCK = "com.ghostpin.app.ACTION_STOP_MOCK"
        const val ACTION_PAUSE_MOCK = "com.ghostpin.app.ACTION_PAUSE_MOCK"
        const val ACTION_RESUME_MOCK = "com.ghostpin.app.ACTION_RESUME_MOCK"
        const val ACTION_START_ROUTE = "com.ghostpin.app.ACTION_START_ROUTE"
        const val ACTION_SET_SPEED = "com.ghostpin.app.ACTION_SET_SPEED"
        const val ACTION_MOVE_VECTOR = "com.ghostpin.app.ACTION_MOVE_VECTOR"
        const val ACTION_QUERY_STATUS = "com.ghostpin.app.ACTION_QUERY_STATUS"
    }
}
