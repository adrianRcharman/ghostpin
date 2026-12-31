package com.ghostpin.app.wear

import com.ghostpin.app.domain.model.SpeedPreset
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.ports.FavoritesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.service.SpoofCommand
import com.ghostpin.app.service.SpoofingCommandDispatcher
import com.ghostpin.app.service.SpoofingStateHolder
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import kotlin.math.abs

/**
 * Receives companion commands sent from the Wear OS app / Tile and routes them through
 * [SpoofingCommandDispatcher], then pushes an updated telemetry snapshot back to the watch.
 */
class WearCommandListenerService : WearableListenerService() {

    private val dispatcher: SpoofingCommandDispatcher by inject()
    private val favoritesRepository: FavoritesRepository by inject()
    private val settingsStore: SettingsStore by inject()
    private val wearTelemetryBridge: WearTelemetryBridge by inject()

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onMessageReceived(messageEvent: MessageEvent) {
        val path = messageEvent.path
        val data = messageEvent.data
        serviceScope.launch {
            when (path) {
                WearProtocol.PATH_CMD_KILL -> dispatcher.dispatch(SpoofCommand.Stop)
                WearProtocol.PATH_CMD_TOGGLE_PAUSE -> {
                    val status = SpoofingStateHolder.telemetry.value.status
                    val cmd = when (status) {
                        SpoofStatus.PAUSED, SpoofStatus.ROUTE_PAUSED -> SpoofCommand.Resume
                        SpoofStatus.ACTIVE, SpoofStatus.ROUTE_PLAYING -> SpoofCommand.Pause
                        SpoofStatus.IDLE -> null
                    }
                    if (cmd != null) dispatcher.dispatch(cmd)
                }
                WearProtocol.PATH_CMD_CYCLE_SPEED -> {
                    val presets = listOf(SpeedPreset.WALK, SpeedPreset.JOG, SpeedPreset.BIKE, SpeedPreset.DRIVE)
                    val cur = settingsStore.current().defaultSpeedKmh
                    val curIdx = presets.indices.minByOrNull { abs(presets[it].kmh - cur) } ?: 0
                    val next = presets[(curIdx + 1) % presets.size]
                    dispatcher.dispatch(SpoofCommand.SetSpeed(next.kmh))
                }
                WearProtocol.PATH_CMD_TELEPORT_FAV -> {
                    val favId = WearProtocol.decodeFavoriteCommand(data) ?: return@launch
                    val fav = favoritesRepository.getById(favId) ?: return@launch
                    dispatcher.dispatch(SpoofCommand.Teleport(fav.lat, fav.lng, fav.name, "WEAR_OS"))
                }
                WearProtocol.PATH_CMD_REQUEST_SYNC -> Unit
                else -> return@launch
            }
            wearTelemetryBridge.pushCurrentState(force = true)
        }
    }

    override fun onDestroy() {
        serviceScope.cancel()
        super.onDestroy()
    }
}
