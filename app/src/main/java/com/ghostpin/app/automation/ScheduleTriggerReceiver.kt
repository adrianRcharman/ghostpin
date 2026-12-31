package com.ghostpin.app.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.ports.SchedulesRepository
import com.ghostpin.app.service.SpoofCommand
import com.ghostpin.app.service.SpoofingCommandDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Fires scheduled spoofing actions safely via SpoofingCommandDispatcher
 * and always re-arms the next occurrence inside a finally block using
 * maxOf(now, scheduledTriggerMs) + 60s to prevent early-delivery double-fires.
 */
class ScheduleTriggerReceiver : BroadcastReceiver(), KoinComponent {

    private val schedulesRepository: SchedulesRepository by inject()
    private val scheduleManager: ScheduleManager by inject()
    private val dispatcher: SpoofingCommandDispatcher by inject()

    override fun onReceive(context: Context, intent: Intent?) {
        val scheduleId = intent?.getLongExtra(ScheduleManager.EXTRA_SCHEDULE_ID, -1L) ?: -1L
        if (scheduleId <= 0L) return
        val scheduledTriggerMs = intent?.getLongExtra(ScheduleManager.EXTRA_SCHEDULED_TRIGGER_MS, 0L) ?: 0L

        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            var loadedSchedule: com.ghostpin.app.data.db.ScheduleEntity? = null
            try {
                val schedule = schedulesRepository.getById(scheduleId) ?: return@launch
                loadedSchedule = schedule
                if (!schedule.enabled) return@launch

                when (schedule.actionType) {
                    "STOP" -> dispatcher.dispatch(SpoofCommand.Stop)
                    "START_PLAYLIST" -> {
                        val playlistId = schedule.playlistId ?: return@launch
                        dispatcher.dispatch(
                            SpoofCommand.StartPlaylistById(
                                playlistId = playlistId,
                                sourceType = "SCHEDULE"
                            )
                        )
                    }
                    "START_ROUTE" -> {
                        val routeId = schedule.routeId ?: return@launch
                        dispatcher.dispatch(
                            SpoofCommand.StartRouteById(
                                routeId = routeId,
                                loopModeOverride = null, // Use route's configured loopMode (STOP if invalid)
                                sourceType = "SCHEDULE"
                            )
                        )
                    }
                    else -> {
                        dispatcher.dispatch(
                            SpoofCommand.Teleport(
                                lat = schedule.targetLat,
                                lng = schedule.targetLng,
                                name = schedule.targetName.ifBlank { schedule.name },
                                sourceType = "SCHEDULE"
                            )
                        )
                    }
                }
            } finally {
                // Always re-arm future occurrence even if execution throws or background start is blocked
                loadedSchedule?.takeIf { it.enabled }?.let { sched ->
                    val nextBaseMs = maxOf(System.currentTimeMillis(), scheduledTriggerMs) + 60_000L
                    scheduleManager.schedule(sched, afterEpochMs = nextBaseMs)
                }
                pendingResult.finish()
            }
        }
    }
}
