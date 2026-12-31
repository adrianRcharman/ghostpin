package com.ghostpin.app

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.ghostpin.app.data.db.FavoriteEntity
import com.ghostpin.app.data.db.FolderEntity
import com.ghostpin.app.data.db.HistoryEntity
import com.ghostpin.app.data.db.ProfileEntity
import com.ghostpin.app.data.db.SavedRouteEntity
import com.ghostpin.app.data.prefs.AppSettings
import com.ghostpin.app.data.remote.MapsRedirectResolver
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.model.RoutingProfile
import com.ghostpin.app.domain.model.SearchPlace
import com.ghostpin.app.domain.model.TelemetrySnapshot
import com.ghostpin.app.domain.model.UseCasePreset
import com.ghostpin.app.domain.ports.FavoritesRepository
import com.ghostpin.app.domain.ports.FoldersRepository
import com.ghostpin.app.domain.ports.GeocodingProvider
import com.ghostpin.app.domain.ports.HistoryRepository
import com.ghostpin.app.domain.ports.ProfilesRepository
import com.ghostpin.app.domain.ports.RoutesRepository
import com.ghostpin.app.domain.ports.RoutingProvider
import com.ghostpin.app.domain.ports.SettingsStore
import com.ghostpin.app.service.SpoofingCommandDispatcher
import com.ghostpin.app.service.SpoofingStateHolder
import com.ghostpin.app.ui.viewmodel.DiagnosticsViewModel
import com.ghostpin.app.ui.viewmodel.MapViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.stopKoin
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ViewModelsTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun teardown() {
        Dispatchers.resetMain()
        stopKoin()
    }

    private fun createMapViewModel(): MapViewModel {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val settingsFlow = MutableStateFlow(AppSettings(lastLat = 40.7128, lastLng = -74.0060, lastName = "NYC"))
        val fakeSettings = object : SettingsStore {
            override val settingsFlow: StateFlow<AppSettings> = settingsFlow
            override suspend fun current(): AppSettings = settingsFlow.value
            override suspend fun update(transform: (AppSettings) -> AppSettings) {
                settingsFlow.value = transform(settingsFlow.value)
            }
            override suspend fun applyUseCasePreset(preset: UseCasePreset) = Unit
            override suspend fun applyProfile(profile: ProfileEntity) = Unit
        }
        val fakeGeocoder = object : GeocodingProvider {
            override val providerName: String = "fake-geocoder"
            override suspend fun search(query: String, limit: Int, customBaseUrl: String, usePhoton: Boolean): Result<List<SearchPlace>> =
                Result.success(emptyList())
            override suspend fun reverseGeocode(lat: Double, lng: Double, customBaseUrl: String, usePhoton: Boolean): Result<SearchPlace> =
                Result.success(SearchPlace(displayName = "", shortName = "", lat = lat, lng = lng))
        }
        val fakeRouter = object : RoutingProvider {
            override val providerName: String = "fake-router"
            override suspend fun snapRoute(waypoints: List<RoutePoint>, profile: RoutingProfile, customBaseUrl: String): Result<List<GeoPoint>> =
                Result.success(waypoints.map { it.toGeoPoint() })
        }
        val fakeRoutes = object : RoutesRepository {
            override fun observeAll(): Flow<List<SavedRouteEntity>> = flowOf(emptyList())
            override suspend fun getAll(): List<SavedRouteEntity> = emptyList()
            override suspend fun getById(id: Long): SavedRouteEntity? = null
            override suspend fun insert(route: SavedRouteEntity): Long = 1L
            override suspend fun update(route: SavedRouteEntity) = Unit
            override suspend fun deleteAndUnlinkSchedules(route: SavedRouteEntity) = Unit
            override fun decodeRoutePoints(route: SavedRouteEntity): List<RoutePoint> = emptyList()
            override fun decodeRawPoints(json: String): List<RoutePoint> = emptyList()
            override fun encodeRoutePoints(points: List<RoutePoint>): String = "[]"
        }
        val fakeFavorites = object : FavoritesRepository {
            override fun observeAll(): Flow<List<FavoriteEntity>> = flowOf(emptyList())
            override suspend fun getAll(): List<FavoriteEntity> = emptyList()
            override suspend fun getById(id: Long): FavoriteEntity? = null
            override suspend fun insert(favorite: FavoriteEntity): Long = 1L
            override suspend fun update(favorite: FavoriteEntity) = Unit
            override suspend fun delete(favorite: FavoriteEntity) = Unit
        }
        val fakeFolders = object : FoldersRepository {
            override fun observeAll(): Flow<List<FolderEntity>> = flowOf(emptyList())
            override suspend fun getAll(): List<FolderEntity> = emptyList()
            override suspend fun insert(folder: FolderEntity): Long = 1L
            override suspend fun update(folder: FolderEntity) = Unit
            override suspend fun deleteAndClearFavorites(folder: FolderEntity) = Unit
        }
        val fakeHistory = object : HistoryRepository {
            override fun observeAll(): Flow<List<HistoryEntity>> = flowOf(emptyList())
            override suspend fun getAll(): List<HistoryEntity> = emptyList()
            override suspend fun insert(item: HistoryEntity): Long = 1L
            override suspend fun delete(item: HistoryEntity) = Unit
            override suspend fun deleteAll() = Unit
        }
        val fakeProfiles = object : ProfilesRepository {
            override fun observeAll(): Flow<List<ProfileEntity>> = flowOf(emptyList())
            override suspend fun getAll(): List<ProfileEntity> = emptyList()
            override suspend fun getById(id: Long): ProfileEntity? = null
            override suspend fun getByName(name: String): ProfileEntity? = null
            override suspend fun insert(profile: ProfileEntity): Long = 1L
            override suspend fun update(profile: ProfileEntity) = Unit
            override suspend fun delete(profile: ProfileEntity) = Unit
            override suspend fun ensureBuiltInsSeeded() = Unit
        }
        val dispatcher = SpoofingCommandDispatcher(ctx, fakeRoutes, fakeProfiles, fakeSettings)
        return MapViewModel(
            settingsStore = fakeSettings,
            geocodingProvider = fakeGeocoder,
            routingProvider = fakeRouter,
            mapsRedirectResolver = MapsRedirectResolver(),
            routesRepository = fakeRoutes,
            favoritesRepository = fakeFavorites,
            foldersRepository = fakeFolders,
            historyRepository = fakeHistory,
            profilesRepository = fakeProfiles,
            dispatcher = dispatcher
        )
    }

    @Test
    fun mapViewModel_waypointAddUndoRedoReverseDeleteAndMetaWork() = runTest(testDispatcher) {
        val vm = createMapViewModel()
        vm.setSnapToRoads(false)
        advanceUntilIdle()

        assertEquals(40.7128, vm.uiState.value.selectedPin.lat, 1e-4)
        assertEquals("NYC", vm.uiState.value.selectedLabel)

        val p1 = GeoPoint(1.0, 2.0)
        val p2 = GeoPoint(3.0, 4.0)
        val p3 = GeoPoint(5.0, 6.0)

        vm.addWaypoint(p1)
        vm.addWaypoint(p2)
        vm.addWaypoint(p3)
        advanceUntilIdle()
        assertEquals(3, vm.uiState.value.waypoints.size)

        vm.updateWaypointMeta(index = 1, name = "Coffee", pauseSeconds = 15.0, speedKmhOverride = 4.5)
        assertEquals("Coffee", vm.uiState.value.waypoints[1].name)
        assertEquals(15.0, vm.uiState.value.waypoints[1].pauseSeconds, 1e-6)
        assertEquals(4.5, vm.uiState.value.waypoints[1].speedKmhOverride!!, 1e-6)

        vm.reverseWaypoints()
        assertEquals(5.0, vm.uiState.value.waypoints[0].lat, 1e-6)
        assertEquals("Coffee", vm.uiState.value.waypoints[1].name)
        assertEquals(1.0, vm.uiState.value.waypoints[2].lat, 1e-6)

        vm.deleteWaypoint(1)
        assertEquals(2, vm.uiState.value.waypoints.size)
        assertEquals(5.0, vm.uiState.value.waypoints[0].lat, 1e-6)
        assertEquals(1.0, vm.uiState.value.waypoints[1].lat, 1e-6)

        vm.undoWaypoint()
        assertEquals(3, vm.uiState.value.waypoints.size)
        assertEquals("Coffee", vm.uiState.value.waypoints[1].name)

        vm.redoWaypoint()
        assertEquals(2, vm.uiState.value.waypoints.size)

        vm.clearWaypoints()
        assertTrue(vm.uiState.value.waypoints.isEmpty())
    }

    @Test
    fun diagnosticsViewModel_buildRedactedReportScrubsCoordinatesAndSecrets() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        SpoofingStateHolder.updateTelemetry(
            TelemetrySnapshot(
                targetPin = GeoPoint(37.774929, -122.419416),
                lastError = "Failure at 37.774929,-122.419416 with token=SUPER_SECRET_TOKEN apiKey=MY_KEY_999"
            )
        )
        val vm = DiagnosticsViewModel()
        val report = vm.buildRedactedReport(ctx)

        assertTrue(report.contains("Coordinates: [REDACTED]"))
        assertTrue(report.contains("API Keys / Tokens: [REDACTED]"))
        assertFalse(report.contains("37.774929"))
        assertFalse(report.contains("-122.419416"))
        assertFalse(report.contains("SUPER_SECRET_TOKEN"))
        assertFalse(report.contains("MY_KEY_999"))
    }

    @Test
    fun mapViewModel_dragPushesSingleUndoSnapshotAndSegmentInsertUndoesCleanly() = runTest(testDispatcher) {
        val vm = createMapViewModel()
        vm.setSnapToRoads(false)
        advanceUntilIdle()

        vm.addWaypoint(GeoPoint(37.7700, -122.4200))
        vm.addWaypoint(GeoPoint(37.7700, -122.4100))
        advanceUntilIdle()
        val undoBeforeInsert = vm.uiState.value.undoStack.size

        // Insert mid-segment
        vm.insertWaypointAt(1, GeoPoint(37.7705, -122.4150))
        assertEquals(3, vm.uiState.value.waypoints.size)
        assertEquals(undoBeforeInsert + 1, vm.uiState.value.undoStack.size)

        vm.undoWaypoint()
        assertEquals(2, vm.uiState.value.waypoints.size)
        vm.redoWaypoint()
        assertEquals(3, vm.uiState.value.waypoints.size)

        // Multi-frame drag pushes exactly ONE undo snapshot on endWaypointDrag
        val undoBeforeDrag = vm.uiState.value.undoStack.size
        vm.beginWaypointDrag(1)
        vm.updateWaypointDrag(1, GeoPoint(37.7710, -122.4150))
        vm.updateWaypointDrag(1, GeoPoint(37.7720, -122.4150))
        vm.updateWaypointDrag(1, GeoPoint(37.7730, -122.4150))
        assertEquals(undoBeforeDrag, vm.uiState.value.undoStack.size)
        vm.endWaypointDrag()
        assertEquals(undoBeforeDrag + 1, vm.uiState.value.undoStack.size)
        assertEquals(37.7730, vm.uiState.value.waypoints[1].lat, 1e-6)

        vm.undoWaypoint()
        assertEquals(37.7705, vm.uiState.value.waypoints[1].lat, 1e-6)
        vm.redoWaypoint()
        assertEquals(37.7730, vm.uiState.value.waypoints[1].lat, 1e-6)
    }
}
