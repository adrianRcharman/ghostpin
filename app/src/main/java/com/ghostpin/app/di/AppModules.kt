package com.ghostpin.app.di

import com.ghostpin.app.automation.LocalApiServer
import com.ghostpin.app.automation.ScheduleManager
import com.ghostpin.app.data.backup.BackupManager
import com.ghostpin.app.data.db.GhostPinDatabase
import com.ghostpin.app.data.prefs.SettingsRepository
import com.ghostpin.app.data.remote.ElevationClient
import com.ghostpin.app.data.remote.EndpointTester
import com.ghostpin.app.data.remote.IpLocationChecker
import com.ghostpin.app.data.remote.MapsRedirectResolver
import com.ghostpin.app.data.remote.NominatimClient
import com.ghostpin.app.data.remote.OsrmRoutingClient
import com.ghostpin.app.data.repository.RoomFavoritesRepository
import com.ghostpin.app.data.repository.RoomFoldersRepository
import com.ghostpin.app.data.repository.RoomHistoryRepository
import com.ghostpin.app.data.repository.RoomPlaylistsRepository
import com.ghostpin.app.data.repository.RoomProfilesRepository
import com.ghostpin.app.data.repository.RoomRoutesRepository
import com.ghostpin.app.data.repository.RoomSchedulesRepository
import com.ghostpin.app.domain.ports.ElevationProvider
import com.ghostpin.app.domain.ports.FavoritesRepository
import com.ghostpin.app.domain.ports.FoldersRepository
import com.ghostpin.app.domain.ports.GeocodingProvider
import com.ghostpin.app.domain.ports.HistoryRepository
import com.ghostpin.app.domain.ports.IpGeoProvider
import com.ghostpin.app.domain.ports.LocationInjector
import com.ghostpin.app.domain.ports.PlaylistsRepository
import com.ghostpin.app.domain.ports.ProfilesRepository
import com.ghostpin.app.domain.ports.RoutesRepository
import com.ghostpin.app.domain.ports.RoutingProvider
import com.ghostpin.app.domain.ports.SchedulesRepository
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.domain.realism.RealismEngine
import com.ghostpin.app.engine.MockLocationEngine
import com.ghostpin.app.engine.OfflineMapManager
import com.ghostpin.app.engine.RealGpsRecorder
import com.ghostpin.app.engine.SpoofSessionRecorder
import com.ghostpin.app.engine.tiles.LocalTileServer
import com.ghostpin.app.service.SpoofingCommandDispatcher
import com.ghostpin.app.wear.WearTelemetryBridge
import com.ghostpin.app.ui.viewmodel.AutomationViewModel
import com.ghostpin.app.ui.viewmodel.BookmarksViewModel
import com.ghostpin.app.ui.viewmodel.DiagnosticsViewModel
import com.ghostpin.app.ui.viewmodel.MapViewModel
import com.ghostpin.app.ui.viewmodel.RoutesViewModel
import com.ghostpin.app.ui.viewmodel.SettingsViewModel
import okhttp3.OkHttpClient
import org.koin.android.ext.koin.androidContext
import org.koin.core.module.dsl.viewModel
import org.koin.dsl.module
import java.util.concurrent.TimeUnit

val databaseModule = module {
    single { GhostPinDatabase.getInstance(androidContext()) }
    single { get<GhostPinDatabase>().folderDao() }
    single { get<GhostPinDatabase>().favoriteDao() }
    single { get<GhostPinDatabase>().historyDao() }
    single { get<GhostPinDatabase>().savedRouteDao() }
    single { get<GhostPinDatabase>().scheduleDao() }
    single { get<GhostPinDatabase>().profileDao() }
    single { get<GhostPinDatabase>().playlistDao() }

    single { SettingsRepository(androidContext()) }
    single<SettingsStore> { get<SettingsRepository>() }

    single<FoldersRepository> { RoomFoldersRepository(get()) }
    single<FavoritesRepository> { RoomFavoritesRepository(get()) }
    single<RoutesRepository> { RoomRoutesRepository(get()) }
    single<SchedulesRepository> { RoomSchedulesRepository(get()) }
    single<HistoryRepository> { RoomHistoryRepository(get()) }
    single<ProfilesRepository> { RoomProfilesRepository(get()) }
    single<PlaylistsRepository> { RoomPlaylistsRepository(get()) }

    single { BackupManager(get(), get(), get()) }
}

val networkModule = module {
    single {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                val req = chain.request().newBuilder()
                    .header("User-Agent", "GhostPin-Android/1.0 (+https://github.com/adrianRcharman/ghostpin)")
                    .build()
                chain.proceed(req)
            }
            .build()
    }

    single { NominatimClient(get()) }
    single<GeocodingProvider> { get<NominatimClient>() }

    single { ElevationClient(get()) }
    single<ElevationProvider> { get<ElevationClient>() }

    single { OsrmRoutingClient(get()) }
    single<RoutingProvider> { get<OsrmRoutingClient>() }

    single { IpLocationChecker(get(), get()) }
    single<IpGeoProvider> { get<IpLocationChecker>() }

    single { MapsRedirectResolver() }
    single { EndpointTester(get()) }
}

val engineModule = module {
    single { RealismEngine() }
    single { MockLocationEngine(androidContext()) }
    single<LocationInjector> { get<MockLocationEngine>() }
    single { OfflineMapManager(androidContext()) }
    single { LocalTileServer() }
    single { RealGpsRecorder(androidContext()) }
    single { SpoofSessionRecorder() }
    single { SpoofingCommandDispatcher(androidContext(), get(), get(), get(), get()) }
    single { WearTelemetryBridge(androidContext(), get(), get()) }
}

val automationModule = module {
    single { ScheduleManager(androidContext()) }
    single { LocalApiServer(androidContext(), get()) }
}

val viewModelModule = module {
    viewModel { MapViewModel(get(), get(), get(), get(), get(), get(), get(), get(), get(), get()) }
    viewModel { RoutesViewModel(get(), get(), get(), get(), get(), get(), get()) }
    viewModel { BookmarksViewModel(get(), get(), get(), get()) }
    viewModel { AutomationViewModel(get(), get(), get(), get(), get(), get()) }
    viewModel { SettingsViewModel(get(), get(), get(), get(), get()) }
    viewModel { DiagnosticsViewModel() }
}

val appModules = listOf(
    databaseModule,
    networkModule,
    engineModule,
    automationModule,
    viewModelModule
)
