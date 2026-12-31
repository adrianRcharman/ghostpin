package com.ghostpin.app.service

import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.ghostpin.app.R
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.model.TelemetrySnapshot
import com.ghostpin.app.domain.ports.SettingsStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Android Quick Settings pull-down tile for 1-tap GhostPin On/Off toggling.
 * Collects live telemetry between onStartListening() and onStopListening() so
 * tile state never desynchronizes or sticks optimistically.
 */
class SpoofTileService : TileService(), KoinComponent {

    private val settingsStore: SettingsStore by inject()
    private val dispatcher: SpoofingCommandDispatcher by inject()

    private var tileScope: CoroutineScope? = null
    private var telemetryJob: Job? = null

    override fun onStartListening() {
        super.onStartListening()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        tileScope = scope
        telemetryJob?.cancel()
        telemetryJob = scope.launch {
            SpoofingStateHolder.telemetry.collect { snapshot ->
                renderTile(snapshot)
            }
        }
    }

    override fun onStopListening() {
        telemetryJob?.cancel()
        telemetryJob = null
        tileScope?.cancel()
        tileScope = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        val scope = tileScope ?: CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val status = SpoofingStateHolder.telemetry.value.status
        scope.launch(Dispatchers.IO) {
            if (status != SpoofStatus.IDLE) {
                dispatcher.dispatch(SpoofCommand.Stop)
            } else {
                val s = settingsStore.current()
                dispatcher.dispatch(
                    SpoofCommand.Teleport(
                        lat = s.lastLat,
                        lng = s.lastLng,
                        name = s.lastName,
                        sourceType = "QS_TILE"
                    )
                )
            }
        }
    }

    private fun renderTile(telemetry: TelemetrySnapshot) {
        val tile = qsTile ?: return
        val active = telemetry.status != SpoofStatus.IDLE
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.qs_tile_label)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) {
                telemetry.pinName.ifBlank { getString(R.string.status_active) }
            } else {
                getString(R.string.status_off)
            }
        }
        tile.updateTile()
    }

    companion object {
        fun requestTileUpdate(context: Context) {
            runCatching {
                requestListeningState(
                    context,
                    ComponentName(context, SpoofTileService::class.java)
                )
            }
        }
    }
}
