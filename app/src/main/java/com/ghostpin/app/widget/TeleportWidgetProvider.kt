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
import com.ghostpin.app.service.SpoofingStateHolder
import java.util.Locale

data class WidgetTarget(
    val name: String,
    val lat: Double,
    val lng: Double
)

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

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        for (id in appWidgetIds) {
            prefs.remove("name_$id").remove("lat_$id").remove("lng_$id")
        }
        prefs.apply()
    }

    companion object {
        const val PREFS_NAME = "ghostpin_widgets"

        fun saveWidgetTarget(context: Context, appWidgetId: Int, name: String, lat: Double, lng: Double) {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putString("name_$appWidgetId", name)
                .putString("lat_$appWidgetId", lat.toString())
                .putString("lng_$appWidgetId", lng.toString())
                .apply()
        }

        fun loadWidgetTarget(context: Context, appWidgetId: Int): WidgetTarget? {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val lat = prefs.getString("lat_$appWidgetId", null)?.toDoubleOrNull() ?: return null
            val lng = prefs.getString("lng_$appWidgetId", null)?.toDoubleOrNull() ?: return null
            if (!lat.isFinite() || !lng.isFinite() || lat !in -90.0..90.0 || lng !in -180.0..180.0) return null
            val name = prefs.getString("name_$appWidgetId", "GhostPin") ?: "GhostPin"
            return WidgetTarget(name, lat, lng)
        }

        fun updateWidget(context: Context, manager: AppWidgetManager, widgetId: Int) {
            val target = loadWidgetTarget(context, widgetId)
            val name = target?.name ?: context.getString(R.string.app_name)
            val lat = target?.lat
            val lng = target?.lng

            val telemetry = SpoofingStateHolder.telemetry.value
            val isHere = lat != null && lng != null &&
                telemetry.status != SpoofStatus.IDLE &&
                telemetry.targetPin != null &&
                GeoMath.haversineDistanceMeters(telemetry.targetPin.lat, telemetry.targetPin.lng, lat, lng) < 50.0

            val views = RemoteViews(context.packageName, R.layout.widget_teleport).apply {
                setTextViewText(R.id.widget_title, name)
                setTextViewText(
                    R.id.widget_subtitle,
                    when {
                        isHere -> "ACTIVE • Tap to Stop"
                        lat != null && lng != null -> String.format(Locale.US, "%.4f, %.4f", lat, lng)
                        else -> "Tap to configure"
                    }
                )
                setInt(
                    R.id.widget_icon,
                    "setColorFilter",
                    Color.parseColor(if (isHere) "#00F5C4" else "#94A3B8")
                )

                // Only pass widgetId (never untrusted coordinates) to internal exported="false" receiver
                val clickIntent = Intent(context, WidgetActionReceiver::class.java).apply {
                    action = WidgetActionReceiver.ACTION_TELEPORT_WIDGET
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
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
