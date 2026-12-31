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
import com.ghostpin.app.engine.OfflineMapManager
import com.ghostpin.app.engine.RealGpsRecorder
import com.ghostpin.app.service.NotificationHelper
import org.maplibre.android.MapLibre

class GhostPinApp : Application() {

    lateinit var database: GhostPinDatabase
        private set
    lateinit var settingsRepository: SettingsRepository
        private set
    lateinit var backupManager: BackupManager
        private set
    lateinit var nominatimClient: NominatimClient
        private set
    lateinit var mapsRedirectResolver: MapsRedirectResolver
        private set
    lateinit var elevationClient: ElevationClient
        private set
    lateinit var osrmRoutingClient: OsrmRoutingClient
        private set
    lateinit var ipLocationChecker: IpLocationChecker
        private set
    lateinit var offlineMapManager: OfflineMapManager
        private set
    lateinit var gpsRecorder: RealGpsRecorder
        private set
    lateinit var scheduleManager: ScheduleManager
        private set
    lateinit var localApiServer: LocalApiServer
        private set

    override fun onCreate() {
        super.onCreate()
        // Must be called before any MapView is created
        MapLibre.getInstance(this)
        NotificationHelper.ensureChannels(this)

        database = GhostPinDatabase.getInstance(this)
        settingsRepository = SettingsRepository(this)
        backupManager = BackupManager(database, settingsRepository)
        nominatimClient = NominatimClient()
        mapsRedirectResolver = MapsRedirectResolver()
        elevationClient = ElevationClient()
        osrmRoutingClient = OsrmRoutingClient()
        ipLocationChecker = IpLocationChecker(nominatimClient)
        offlineMapManager = OfflineMapManager(this)
        gpsRecorder = RealGpsRecorder(this)
        scheduleManager = ScheduleManager(this)
        localApiServer = LocalApiServer(this, database)
    }
}
