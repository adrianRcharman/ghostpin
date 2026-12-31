package com.ghostpin.app.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.widget.RemoteViews
import com.ghostpin.app.R
import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.service.SpoofingForegroundService
import com.ghostpin.app.service.SpoofingStateHolder

class TeleportWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (widgetId in appWidgetIds) {
            updateWidget(context, appWidgetManager, widgetId)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_WIDGET_TELEPORT) {
            val lat = intent.getDoubleExtra(EXTRA_LAT, 37.7749)
            val lng = intent.getDoubleExtra(EXTRA_LNG, -122.4194)
            val name = intent.getStringExtra(EXTRA_NAME).orEmpty()
            val telemetry = SpoofingStateHolder.telemetry.value

            // If already active within 50m of this favorite, clicking stops spoofing cleanly
            val alreadyHere = telemetry.status != SpoofStatus.IDLE &&
                telemetry.targetPin != null &&
                GeoMath.haversineDistanceMeters(
                    telemetry.targetPin.lat,
                    telemetry.targetPin.lng,
                    lat,
                    lng
                ) < 50.0

            if (alreadyHere) {
                SpoofingForegroundService.sendAction(context, SpoofingForegroundService.ACTION_KILL_SWITCH)
            } else {
                SpoofingForegroundService.sendTeleport(context, lat, lng, name, "WIDGET")
            }
            refreshAll(context)
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        for (id in appWidgetIds) {
            prefs.remove("name_$id").remove("lat_$id").remove("lng_$id")
        }
        prefs.apply()
    }

    companion object {
        const val ACTION_WIDGET_TELEPORT = "com.ghostpin.app.WIDGET_TELEPORT"
        const val PREFS_NAME = "ghostpin_widgets"
        const val EXTRA_LAT = "lat"
        const val EXTRA_LNG = "lng"
        const val EXTRA_NAME = "name"

        fun saveWidgetTarget(context: Context, appWidgetId: Int, name: String, lat: Double, lng: Double) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString("name_$appWidgetId", name)
                .putString("lat_$appWidgetId", lat.toString())
                .putString("lng_$appWidgetId", lng.toString())
                .apply()
        }

        fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val name = prefs.getString("name_$widgetId", "GhostPin") ?: "GhostPin"
            val lat = prefs.getString("lat_$widgetId", "37.7749")?.toDoubleOrNull() ?: 37.7749
            val lng = prefs.getString("lng_$widgetId", "-122.4194")?.toDoubleOrNull() ?: -122.4194

            val telemetry = SpoofingStateHolder.telemetry.value
            val isHere = telemetry.status != SpoofStatus.IDLE &&
                telemetry.targetPin != null &&
                GeoMath.haversineDistanceMeters(telemetry.targetPin.lat, telemetry.targetPin.lng, lat, lng) < 50.0

            val views = RemoteViews(context.packageName, R.layout.widget_teleport).apply {
                setTextViewText(R.id.widget_title, name)
                setTextViewText(
                    R.id.widget_subtitle,
                    if (isHere) "ACTIVE • Tap to Stop" else String.format(java.util.Locale.US, "%.4f, %.4f", lat, lng)
                )
                setInt(
                    R.id.widget_icon,
                    "setColorFilter",
                    Color.parseColor(if (isHere) "#00F5C4" else "#94A3B8")
                )

                val clickIntent = Intent(context, TeleportWidgetProvider::class.java).apply {
                    action = ACTION_WIDGET_TELEPORT
                    putExtra(EXTRA_LAT, lat)
                    putExtra(EXTRA_LNG, lng)
                    putExtra(EXTRA_NAME, name)
                }
                val pi = PendingIntent.getBroadcast(
                    context,
                    widgetId,
                    clickIntent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                setOnClickPendingIntent(R.id.widget_root, pi)
            }
            manager.updateAppWidget(widgetId, views)
        }

        fun refreshAll(context: Context) {
            val mgr = AppWidgetManager.getInstance(context)
            val ids = mgr.getAppWidgetIds(ComponentName(context, TeleportWidgetProvider::class.java))
            for (id in ids) {
                updateWidget(context, mgr, id)
            }
        }
    }
}
