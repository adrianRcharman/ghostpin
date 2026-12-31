package com.ghostpin.app.widget

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.domain.math.CoordinateParser
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.ports.FavoritesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.ui.theme.GhostPinTheme
import org.koin.android.ext.android.inject

class TeleportWidgetConfigActivity : ComponentActivity() {

    private val settingsStore: SettingsStore by inject()
    private val favoritesRepository: FavoritesRepository by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setResult(Activity.RESULT_CANCELED)

        val widgetId = intent?.extras?.getInt(
            AppWidgetManager.EXTRA_APPWIDGET_ID,
            AppWidgetManager.INVALID_APPWIDGET_ID
        ) ?: AppWidgetManager.INVALID_APPWIDGET_ID

        if (widgetId == AppWidgetManager.INVALID_APPWIDGET_ID) {
            finish()
            return
        }

        setContent {
            // Wait for real DataStore emission (null = loading) so we never bind stale SF default (#38)
            val loadedSettings by settingsStore.settingsFlow.collectAsState(initial = null)
            val favorites by favoritesRepository.observeAll().collectAsState(initial = emptyList())
            val settings = loadedSettings ?: AppSettings()

            GhostPinTheme(themeMode = settings.themeMode, dynamicColor = settings.dynamicColor) {
                Scaffold { padding ->
                    if (loadedSettings == null) {
                        Box(modifier = Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(padding)
                                .padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Text(
                                "Select 1-Tap Teleport Spot",
                                style = MaterialTheme.typography.headlineSmall
                            )
                            Card(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        finishWithTarget(widgetId, settings.lastName, settings.lastLat, settings.lastLng)
                                    }
                            ) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text("Last Active Pin (${settings.lastName})", style = MaterialTheme.typography.titleMedium)
                                    Text(
                                        CoordinateParser.formatDecimal(GeoPoint(settings.lastLat, settings.lastLng), 5),
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }

                            if (favorites.isEmpty()) {
                                Text(
                                    "Save favorites in GhostPin to bind them to individual widgets.",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    items(favorites, key = { it.id }) { fav ->
                                        Card(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    finishWithTarget(widgetId, fav.name, fav.lat, fav.lng)
                                                }
                                        ) {
                                            Column(modifier = Modifier.padding(16.dp)) {
                                                Text(fav.name, style = MaterialTheme.typography.titleMedium)
                                                Text(
                                                    CoordinateParser.formatDecimal(GeoPoint(fav.lat, fav.lng), 5),
                                                    style = MaterialTheme.typography.bodySmall
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun finishWithTarget(widgetId: Int, name: String, lat: Double, lng: Double) {
        TeleportWidgetProvider.saveWidgetTarget(this, widgetId, name, lat, lng)
        TeleportWidgetProvider.updateWidget(this, AppWidgetManager.getInstance(this), widgetId)
        val result = Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        setResult(Activity.RESULT_OK, result)
        finish()
    }
}
