package com.ghostpin.app.widget

import android.appwidget.AppWidgetManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.ports.FavoritesRepository
import com.ghostpin.app.service.SpoofCommand
import com.ghostpin.app.service.SpoofingCommandDispatcher
import com.ghostpin.app.service.SpoofingStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Internal (exported="false") widget click receiver.
 * Never trusts coordinates passed via Intent extras — always resolves trusted
 * coordinates from internal SharedPreferences (by widgetId) or Room (by favoriteId).
 */
class WidgetActionReceiver : BroadcastReceiver(), KoinComponent {

    private val dispatcher: SpoofingCommandDispatcher by inject()
    private val favoritesRepository: FavoritesRepository by inject()

    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                when (action) {
                    ACTION_TELEPORT_WIDGET -> {
                        val widgetId = intent.getIntExtra(
                            AppWidgetManager.EXTRA_APPWIDGET_ID,
                            AppWidgetManager.INVALID_APPWIDGET_ID
                        )
                        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) return@launch
                        val target = TeleportWidgetProvider.loadWidgetTarget(context, widgetId) ?: return@launch
                        toggleOrTeleport(target.name, target.lat, target.lng)
                        TeleportWidgetProvider.refreshAll(context)
                    }
                    ACTION_TELEPORT_FAVORITE -> {
                        val favId = intent.getLongExtra(EXTRA_FAVORITE_ID, -1L)
                        if (favId <= 0L) return@launch
                        val fav = favoritesRepository.getById(favId) ?: return@launch
                        toggleOrTeleport(fav.name, fav.lat, fav.lng)
                        TeleportWidgetProvider.refreshAll(context)
                    }
                    ACTION_KILL_SWITCH -> {
                        dispatcher.dispatch(SpoofCommand.Stop)
                        TeleportWidgetProvider.refreshAll(context)
                    }
                }
            } finally {
                pending.finish()
            }
        }
    }

    private suspend fun toggleOrTeleport(name: String, lat: Double, lng: Double) {
        val telemetry = SpoofingStateHolder.telemetry.value
        val alreadyHere = telemetry.status != SpoofStatus.IDLE &&
            telemetry.targetPin != null &&
            GeoMath.haversineDistanceMeters(telemetry.targetPin.lat, telemetry.targetPin.lng, lat, lng) < 50.0
        if (alreadyHere) {
            dispatcher.dispatch(SpoofCommand.Stop)
        } else {
            dispatcher.dispatch(SpoofCommand.Teleport(lat = lat, lng = lng, name = name, sourceType = "WIDGET"))
        }
    }

    companion object {
        const val ACTION_TELEPORT_WIDGET = "com.ghostpin.app.internal.WIDGET_TELEPORT"
        const val ACTION_TELEPORT_FAVORITE = "com.ghostpin.app.internal.WIDGET_TELEPORT_FAV"
        const val ACTION_KILL_SWITCH = "com.ghostpin.app.internal.WIDGET_KILL"
        const val EXTRA_FAVORITE_ID = "favorite_id"
    }
}
