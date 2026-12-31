package com.ghostpin.app

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.AltRoute
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmarks
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.lifecycle.lifecycleScope
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.service.SpoofingStateHolder
import com.ghostpin.app.ui.screens.AutomationScreen
import com.ghostpin.app.ui.screens.BookmarksScreen
import com.ghostpin.app.ui.screens.MapScreen
import com.ghostpin.app.ui.screens.RoutesScreen
import com.ghostpin.app.ui.screens.SettingsScreen
import com.ghostpin.app.ui.theme.GhostPinTheme
import kotlinx.coroutines.launch

private data class NavTab(val label: String, val icon: ImageVector)

class MainActivity : ComponentActivity() {

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestInitialPermissions()
        handleIncomingIntent(intent)

        val app = application as GhostPinApp

        setContent {
            val settings by app.settingsRepository.settingsFlow.collectAsState(initial = AppSettings())
            var selectedTab by rememberSaveable { mutableIntStateOf(0) }

            val tabs = listOf(
                NavTab("Map", Icons.Default.Map),
                NavTab("Routes", Icons.AutoMirrored.Filled.AltRoute),
                NavTab("Saved", Icons.Default.Bookmarks),
                NavTab("Auto", Icons.Default.AutoAwesome),
                NavTab("Settings", Icons.Default.Settings)
            )

            GhostPinTheme(
                themeMode = settings.themeMode,
                dynamicColor = settings.dynamicColor
            ) {
                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            tabs.forEachIndexed { index, tab ->
                                NavigationBarItem(
                                    selected = selectedTab == index,
                                    onClick = { selectedTab = index },
                                    icon = { Icon(tab.icon, contentDescription = tab.label) },
                                    label = { Text(tab.label) }
                                )
                            }
                        }
                    }
                ) { padding ->
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(padding)
                    ) {
                        when (selectedTab) {
                            0 -> MapScreen(app = app, settings = settings)
                            1 -> RoutesScreen(app = app, settings = settings, onNavigateToMap = { selectedTab = 0 })
                            2 -> BookmarksScreen(app = app, onNavigateToMap = { selectedTab = 0 })
                            3 -> AutomationScreen(app = app, settings = settings)
                            4 -> SettingsScreen(app = app, settings = settings)
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val rawText = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return

        val app = application as GhostPinApp
        lifecycleScope.launch {
            val resolved = app.mapsRedirectResolver.resolveAndParse(rawText)
            if (resolved != null) {
                SpoofingStateHolder.postSharedLocation(resolved.point, resolved.label)
            }
        }
    }

    private fun requestInitialPermissions() {
        val perms = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        permissionLauncher.launch(perms.toTypedArray())
    }
}
