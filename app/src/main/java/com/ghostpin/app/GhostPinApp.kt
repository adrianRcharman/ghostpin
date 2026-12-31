package com.ghostpin.app

import android.app.Application
import com.ghostpin.app.automation.LocalApiServer
import com.ghostpin.app.automation.ScheduleManager
import com.ghostpin.app.data.backup.BackupManager
import com.ghostpin.app.data.db.GhostPinDatabase
import com.ghostpin.app.data.prefs.SettingsRepository
import com.ghostpin.app.data.remote.ElevationClient
import com.ghostpin.app.data.remote.IpLocationChecker
import com.ghostpin.app.data.remote.MapsRedirectResolver
import com.ghostpin.app.data.remote.NominatimClient
import com.ghostpin.app.data.remote.OsrmRoutingClient
import com.ghostpin.app.di.appModules
import com.ghostpin.app.domain.ports.FavoritesRepository
import com.ghostpin.app.engine.OfflineMapManager
import com.ghostpin.app.engine.RealGpsRecorder
import com.ghostpin.app.engine.tiles.LocalTileServer
import com.ghostpin.app.service.NotificationHelper
import com.ghostpin.app.widget.MultiPinWidgetProvider
import com.ghostpin.app.widget.ShortcutSyncManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.core.context.GlobalContext
import org.koin.core.context.startKoin
import org.maplibre.android.MapLibre

class GhostPinApp : Application() {

    val database: GhostPinDatabase get() = get()
    val settingsRepository: SettingsRepository get() = get()
    val backupManager: BackupManager get() = get()
    val nominatimClient: NominatimClient get() = get()
    val mapsRedirectResolver: MapsRedirectResolver get() = get()
    val elevationClient: ElevationClient get() = get()
    val osrmRoutingClient: OsrmRoutingClient get() = get()
    val ipLocationChecker: IpLocationChecker get() = get()
    val offlineMapManager: OfflineMapManager get() = get()
    val gpsRecorder: RealGpsRecorder get() = get()
    val scheduleManager: ScheduleManager get() = get()
    val localApiServer: LocalApiServer get() = get()
    val localTileServer: LocalTileServer get() = get()

    override fun onCreate() {
        super.onCreate()
        if (GlobalContext.getOrNull() == null) {
            startKoin {
                androidContext(this@GhostPinApp)
                modules(appModules)
            }
        }
        // Must be called before any MapView is created
        MapLibre.getInstance(this)
        NotificationHelper.ensureChannels(this)

        // Keep dynamic launcher shortcuts & multi-pin widget synced with favorites
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            runCatching {
                get<FavoritesRepository>().observeAll().collect { favs ->
                    ShortcutSyncManager.syncDynamicShortcuts(this@GhostPinApp, favs)
                    MultiPinWidgetProvider.refreshAll(this@GhostPinApp, favs)
                }
            }
        }
    }

    override fun onTerminate() {
        runCatching { kotlinx.coroutines.runBlocking { localTileServer.stop() } }
        super.onTerminate()
    }
}
