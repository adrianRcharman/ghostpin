package com.ghostpin.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import com.ghostpin.app.R
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.ports.FavoritesRepository
import com.ghostpin.app.service.SpoofingStateHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * Resizable Multi-Pin & Live Status Home Screen widget (#60).
 * Shows active status, Emergency Kill Stop, and up to 4 top favorites dispatched
 * securely through the internal (exported="false") WidgetActionReceiver.
 */
class MultiPinWidgetProvider : AppWidgetProvider(), KoinComponent {

    private val favoritesRepository: FavoritesRepository by inject()

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                val topFavs = favoritesRepository.getAll().take(4)
                appWidgetIds.forEach { id ->
                    updateWidget(context, appWidgetManager, id, topFavs)
                }
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private val SLOT_IDS = intArrayOf(
            R.id.mp_fav_1,
            R.id.mp_fav_2,
            R.id.mp_fav_3,
            R.id.mp_fav_4
        )

        fun updateWidget(
            context: Context,
            manager: AppWidgetManager,
            widgetId: Int,
            favorites: List<com.ghostpin.app.data.db.FavoriteEntity>
        ) {
            val telemetry = SpoofingStateHolder.telemetry.value
            val isActive = telemetry.status != SpoofStatus.IDLE

            val views = RemoteViews(context.packageName, R.layout.widget_multi_pin).apply {
                setTextViewText(
                    R.id.mp_status,
                    if (isActive) "${context.getString(R.string.status_active)} • ${telemetry.pinName.ifBlank { "Pin" }}"
                    else context.getString(R.string.status_off)
                )

                val stopIntent = Intent(context, WidgetActionReceiver::class.java).apply {
                    action = WidgetActionReceiver.ACTION_KILL_SWITCH
                }
                val stopPi = PendingIntent.getBroadcast(
                    context,
                    widgetId * 10 + 9,
                    stopIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                setOnClickPendingIntent(R.id.mp_stop_btn, stopPi)

                SLOT_IDS.forEachIndexed { idx, viewId ->
                    val fav = favorites.getOrNull(idx)
                    if (fav == null) {
                        setViewVisibility(viewId, View.GONE)
                    } else {
                        setViewVisibility(viewId, View.VISIBLE)
                        setTextViewText(viewId, fav.name)
                        val favIntent = Intent(context, WidgetActionReceiver::class.java).apply {
                            action = WidgetActionReceiver.ACTION_TELEPORT_FAVORITE
                            putExtra(WidgetActionReceiver.EXTRA_FAVORITE_ID, fav.id)
                        }
                        val favPi = PendingIntent.getBroadcast(
                            context,
                            widgetId * 10 + idx + 1,
                            favIntent,
                            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                        )
                        setOnClickPendingIntent(viewId, favPi)
                    }
                }
            }
            manager.updateAppWidget(widgetId, views)
        }

        fun refreshAll(context: Context, favorites: List<com.ghostpin.app.data.db.FavoriteEntity>) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, MultiPinWidgetProvider::class.java))
            for (id in ids) updateWidget(context, mgr, id, favorites)
        }
    }
}
