package com.ghostpin.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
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
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.data.remote.MapsRedirectResolver
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.service.SpoofCommand
import com.ghostpin.app.service.SpoofingCommandDispatcher
import com.ghostpin.app.service.SpoofingStateHolder
import com.ghostpin.app.ui.screens.AutomationScreen
import com.ghostpin.app.ui.screens.BookmarksScreen
import com.ghostpin.app.ui.screens.DiagnosticsScreen
import com.ghostpin.app.ui.screens.MapScreen
import com.ghostpin.app.ui.screens.RoutesScreen
import com.ghostpin.app.ui.screens.SettingsScreen
import com.ghostpin.app.ui.theme.GhostPinTheme
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

private data class NavDestination(val route: String, val label: String, val icon: ImageVector)

class MainActivity : AppCompatActivity() {

    private val settingsStore: SettingsStore by inject()
    private val mapsRedirectResolver: MapsRedirectResolver by inject()
    private val dispatcher: SpoofingCommandDispatcher by inject()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Fix #34: only request missing permissions once on fresh activity creation (not on rotation)
        if (savedInstanceState == null) {
            requestMissingPermissionsOnce()
        }
        handleIncomingIntent(intent)

        setContent {
            val settings by settingsStore.settingsFlow.collectAsState(initial = AppSettings())
            val navController = rememberNavController()
            val navBackStackEntry by navController.currentBackStackEntryAsState()
            val currentRoute = navBackStackEntry?.destination?.route

            val tabs = listOf(
                NavDestination(ROUTE_MAP, stringResource(R.string.nav_map), Icons.Default.Map),
                NavDestination(ROUTE_ROUTES, stringResource(R.string.nav_routes), Icons.AutoMirrored.Filled.AltRoute),
                NavDestination(ROUTE_SAVED, stringResource(R.string.nav_saved), Icons.Default.Bookmarks),
                NavDestination(ROUTE_AUTO, stringResource(R.string.nav_auto), Icons.Default.AutoAwesome),
                NavDestination(ROUTE_SETTINGS, stringResource(R.string.nav_settings), Icons.Default.Settings)
            )

            val navigateToTab: (String) -> Unit = { route ->
                navController.navigate(route) {
                    popUpTo(navController.graph.findStartDestination().id) {
                        saveState = true
                    }
                    launchSingleTop = true
                    restoreState = true
                }
            }

            GhostPinTheme(
                themeMode = settings.themeMode,
                dynamicColor = settings.dynamicColor
            ) {
                Scaffold(
                    bottomBar = {
                        NavigationBar {
                            tabs.forEach { tab ->
                                NavigationBarItem(
                                    selected = currentRoute == tab.route,
                                    onClick = { navigateToTab(tab.route) },
                                    icon = { Icon(tab.icon, contentDescription = tab.label) },
                                    label = { Text(tab.label) }
                                )
                            }
                        }
                    }
                ) { padding ->
                    NavHost(
                        navController = navController,
                        startDestination = ROUTE_MAP,
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(bottom = padding.calculateBottomPadding())
                    ) {
                        composable(ROUTE_MAP) {
                            MapScreen()
                        }
                        composable(ROUTE_ROUTES) {
                            RoutesScreen(onNavigateToMap = { navigateToTab(ROUTE_MAP) })
                        }
                        composable(ROUTE_SAVED) {
                            BookmarksScreen(onNavigateToMap = { navigateToTab(ROUTE_MAP) })
                        }
                        composable(ROUTE_AUTO) {
                            AutomationScreen()
                        }
                        composable(ROUTE_SETTINGS) {
                            SettingsScreen(onOpenDiagnostics = { navController.navigate(ROUTE_DIAGNOSTICS) })
                        }
                        composable(ROUTE_DIAGNOSTICS) {
                            DiagnosticsScreen(onBack = { navController.popBackStack() })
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

        // Handle dynamic launcher shortcuts (#60)
        when (intent.action) {
            ACTION_SHORTCUT_KILL -> {
                lifecycleScope.launch { dispatcher.dispatch(SpoofCommand.Stop) }
                return
            }
            ACTION_SHORTCUT_TELEPORT -> {
                val lat = intent.getDoubleExtra("lat", Double.NaN)
                val lng = intent.getDoubleExtra("lng", Double.NaN)
                val name = intent.getStringExtra("name").orEmpty()
                if (lat.isFinite() && lng.isFinite()) {
                    lifecycleScope.launch {
                        dispatcher.dispatch(SpoofCommand.Teleport(lat, lng, name, "SHORTCUT"))
                    }
                }
                return
            }
        }

        // Handle tap-to-resume fallback notification extras
        val resumeLat = intent.getDoubleExtra("resume_lat", Double.NaN)
        val resumeLng = intent.getDoubleExtra("resume_lng", Double.NaN)
        if (resumeLat.isFinite() && resumeLng.isFinite()) {
            val resumeName = intent.getStringExtra("resume_name").orEmpty()
            lifecycleScope.launch {
                dispatcher.dispatch(SpoofCommand.Teleport(resumeLat, resumeLng, resumeName, "RESUME_NOTIF"))
            }
            return
        }

        val rawText = when (intent.action) {
            Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
            Intent.ACTION_VIEW -> intent.dataString
            else -> null
        } ?: return

        lifecycleScope.launch {
            val resolved = mapsRedirectResolver.resolveAndParse(rawText)
            if (resolved != null) {
                SpoofingStateHolder.postSharedLocation(resolved.point, resolved.label)
            }
        }
    }

    private fun requestMissingPermissionsOnce() {
        val candidates = buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        val missing = candidates.filter {
            ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        }
    }

    companion object {
        const val ROUTE_MAP = "map"
        const val ROUTE_ROUTES = "routes"
        const val ROUTE_SAVED = "saved"
        const val ROUTE_AUTO = "auto"
        const val ROUTE_SETTINGS = "settings"
        const val ROUTE_DIAGNOSTICS = "diagnostics"

        const val ACTION_SHORTCUT_KILL = "com.ghostpin.app.SHORTCUT_KILL"
        const val ACTION_SHORTCUT_TELEPORT = "com.ghostpin.app.SHORTCUT_TELEPORT"
    }
}
