package com.ghostpin.app.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ghostpin.app.GhostPinApp
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.service.SpoofingForegroundService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json

class ScheduleTriggerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val scheduleId = intent?.getLongExtra(ScheduleManager.EXTRA_SCHEDULE_ID, -1L) ?: -1L
        if (scheduleId <= 0L) return

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val app = context.applicationContext as GhostPinApp
                val schedule = app.database.scheduleDao().getById(scheduleId) ?: return@launch
                if (!schedule.enabled) return@launch

                when (schedule.actionType) {
                    "STOP" -> {
                        SpoofingForegroundService.sendAction(context, SpoofingForegroundService.ACTION_KILL_SWITCH)
                    }
                    "START_ROUTE" -> {
                        val routeId = schedule.routeId
                        val route = if (routeId != null) app.database.savedRouteDao().getById(routeId) else null
                        if (route != null) {
                            val pts = runCatching {
                                Json.decodeFromString(
                                    ListSerializer(GeoPoint.serializer()),
                                    route.snappedPointsJson.ifBlank { route.waypointsJson }
                                )
                            }.getOrDefault(emptyList())
                            val mode = runCatching { LoopMode.valueOf(route.loopMode) }.getOrDefault(LoopMode.LOOP)
                            if (pts.size >= 2) {
                                SpoofingForegroundService.sendStartRoute(
                                    context,
                                    route.name,
                                    pts,
                                    mode,
                                    route.defaultSpeedKmh
                                )
                            }
                        }
                    }
                    else -> {
                        SpoofingForegroundService.sendTeleport(
                            context = context,
                            lat = schedule.targetLat,
                            lng = schedule.targetLng,
                            name = schedule.targetName.ifBlank { schedule.name },
                            sourceType = "SCHEDULE"
                        )
                    }
                }

                // Re-arm for next scheduled occurrence
                app.scheduleManager.schedule(schedule)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
