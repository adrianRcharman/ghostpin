package com.ghostpin.app.automation.tasker

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.service.SpoofCommand
import com.ghostpin.app.service.SpoofingCommandDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Fires native Tasker / MacroDroid plugin actions through [SpoofingCommandDispatcher].
 * Respects the user's explicit opt-in security toggle (`automationBroadcastEnabled`).
 */
class TaskerFireReceiver : BroadcastReceiver(), KoinComponent {

    private val settingsStore: SettingsStore by inject()
    private val dispatcher: SpoofingCommandDispatcher by inject()

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != TaskerPluginContract.ACTION_FIRE_SETTING) return
        val spec = TaskerPluginContract.decodeAction(intent.getBundleExtra(TaskerPluginContract.EXTRA_BUNDLE))
            ?: return

        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (!settingsStore.current().automationBroadcastEnabled) {
                    return@launch
                }
                val cmd = toSpoofCommand(spec) ?: return@launch
                dispatcher.dispatch(cmd)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        fun toSpoofCommand(spec: TaskerActionSpec): SpoofCommand? = when (spec.type) {
            TaskerActionType.TELEPORT -> SpoofCommand.Teleport(spec.lat, spec.lng, spec.name, "TASKER_PLUGIN")
            TaskerActionType.START_ROUTE -> when {
                spec.routeId > 0L -> SpoofCommand.StartRouteById(
                    routeId = spec.routeId,
                    speedKmhOverride = spec.speedKmh,
                    loopModeOverride = spec.loopMode,
                    sourceType = "TASKER_PLUGIN"
                )
                spec.routeName.isNotBlank() -> SpoofCommand.StartRouteByName(spec.routeName, "TASKER_PLUGIN")
                else -> null
            }
            TaskerActionType.START_PATROL -> SpoofCommand.StartPatrol(
                centerLat = spec.lat,
                centerLng = spec.lng,
                radiusMeters = spec.radiusMeters,
                speedKmh = spec.speedKmh,
                name = spec.name.ifBlank { "Tasker Patrol" }
            )
            TaskerActionType.APPLY_PROFILE -> when {
                spec.profileId > 0L -> SpoofCommand.ApplyProfileById(spec.profileId)
                spec.profileName.isNotBlank() -> SpoofCommand.ApplyProfileByName(spec.profileName)
                else -> null
            }
            TaskerActionType.PAUSE -> SpoofCommand.Pause
            TaskerActionType.RESUME -> SpoofCommand.Resume
            TaskerActionType.STOP -> SpoofCommand.Stop
        }
    }
}
