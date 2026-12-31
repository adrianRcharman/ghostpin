package com.ghostpin.app

import com.ghostpin.app.automation.ApiServerConfig
import com.ghostpin.app.automation.configureGhostPinApi
import com.ghostpin.app.data.db.GhostPinDatabase
import com.ghostpin.app.data.db.ProfileEntity
import com.ghostpin.app.data.db.SavedRouteEntity
import com.ghostpin.app.domain.model.RoutePoint
import com.ghostpin.app.domain.ports.ProfilesRepository
import com.ghostpin.app.domain.ports.RoutesRepository
import com.ghostpin.app.service.CommandResult
import com.ghostpin.app.service.SpoofCommand
import com.ghostpin.app.service.SpoofingCommandDispatcher
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.testing.testApplication
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [34])
class LocalApiServerTest {

    private fun testConfig() = ApiServerConfig(
        requiredToken = "secret-test-token",
        allowedHosts = setOf("127.0.0.1", "localhost")
    )

    @Test
    fun status_requiresAuthAndBlocksInvalidHostAndOrigin() = testApplication {
        val db = mockk<GhostPinDatabase>(relaxed = true)
        val dispatcher = mockk<SpoofingCommandDispatcher>(relaxed = true)
        val routesRepo = mockk<RoutesRepository>(relaxed = true)
        val profilesRepo = mockk<ProfilesRepository>(relaxed = true)

        application {
            configureGhostPinApi(testConfig(), db, dispatcher, routesRepo, profilesRepo)
        }

        // No auth -> 401
        val unauth = client.get("/api/status") { header(HttpHeaders.Host, "localhost") }
        assertEquals(HttpStatusCode.Unauthorized, unauth.status)

        // Wrong Host (DNS rebinding) -> 403
        val badHost = client.get("/api/status") {
            header(HttpHeaders.Host, "evil-rebind.com")
            header(HttpHeaders.Authorization, "Bearer secret-test-token")
        }
        assertEquals(HttpStatusCode.Forbidden, badHost.status)

        // Cross-origin CSRF -> 403
        val badOrigin = client.get("/api/status") {
            header(HttpHeaders.Host, "localhost")
            header(HttpHeaders.Origin, "https://attacker.example")
            header(HttpHeaders.Authorization, "Bearer secret-test-token")
        }
        assertEquals(HttpStatusCode.Forbidden, badOrigin.status)

        // Valid request -> 200
        val ok = client.get("/api/status") {
            header(HttpHeaders.Host, "localhost")
            header(HttpHeaders.Authorization, "Bearer secret-test-token")
        }
        assertEquals(HttpStatusCode.OK, ok.status)
        assertTrue(ok.bodyAsText().contains("\"ok\":true"))
    }

    @Test
    fun postRoutes_enforceJsonContentTypeAndEscapeRouteNames() = testApplication {
        val db = mockk<GhostPinDatabase>(relaxed = true)
        val dispatcher = mockk<SpoofingCommandDispatcher>(relaxed = true)
        val routesRepo = mockk<RoutesRepository>(relaxed = true)
        val profilesRepo = mockk<ProfilesRepository>(relaxed = true)

        val evilName = "Route \"quoted\" \\ test"
        coEvery { routesRepo.getById(1L) } returns SavedRouteEntity(
            id = 1L, name = evilName, waypointsJson = "[]", snappedPointsJson = "[]", totalDistanceMeters = 100.0
        )
        every { routesRepo.decodeRoutePoints(any()) } returns listOf(RoutePoint(37.0, -122.0), RoutePoint(37.1, -122.1))
        coEvery { dispatcher.dispatch(any<SpoofCommand>()) } returns CommandResult(true, "Started")
        coEvery { profilesRepo.getAll() } returns listOf(ProfileEntity(id = 1, name = "Custom QA"))

        application {
            configureGhostPinApi(testConfig(), db, dispatcher, routesRepo, profilesRepo)
        }

        // Plain-text simple-request CSRF rejected with 415
        val wrongCt = client.post("/api/stop") {
            header(HttpHeaders.Host, "localhost")
            header(HttpHeaders.Authorization, "Bearer secret-test-token")
            header(HttpHeaders.ContentType, ContentType.Text.Plain.toString())
            setBody("{}")
        }
        assertEquals(HttpStatusCode.UnsupportedMediaType, wrongCt.status)

        // Route start escapes JSON properly
        val start = client.post("/api/route/start") {
            header(HttpHeaders.Host, "localhost")
            header(HttpHeaders.Authorization, "Bearer secret-test-token")
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody("""{"route_id":1}""")
        }
        assertEquals(HttpStatusCode.OK, start.status)
        val parsed = org.json.JSONObject(start.bodyAsText())
        assertEquals(evilName, parsed.getString("route"))

        // Profiles list works
        val profs = client.get("/api/profiles") {
            header(HttpHeaders.Host, "localhost")
            header(HttpHeaders.Authorization, "Bearer secret-test-token")
        }
        assertEquals(HttpStatusCode.OK, profs.status)
        assertTrue(profs.bodyAsText().contains("Custom QA"))
    }

    @Test
    fun webRemoteAndPointListRouteStart_workWithAuthAndValidation() = testApplication {
        val db = mockk<GhostPinDatabase>(relaxed = true)
        val dispatcher = mockk<SpoofingCommandDispatcher>(relaxed = true)
        val routesRepo = mockk<RoutesRepository>(relaxed = true)
        val profilesRepo = mockk<ProfilesRepository>(relaxed = true)
        coEvery { dispatcher.dispatch(any<SpoofCommand>()) } returns CommandResult(true, "Started")

        application {
            configureGhostPinApi(testConfig(), db, dispatcher, routesRepo, profilesRepo)
        }

        // Web Remote HTML exposes Leaflet map, offline grid toggle, and draw route mode
        val html = client.get("/") { header(HttpHeaders.Host, "localhost") }.bodyAsText()
        assertTrue(html.contains("leafletMap"))
        assertTrue(html.contains("Offline Grid"))
        assertTrue(html.contains("Draw Route"))

        // Point list with < 2 valid points -> 400
        val badPts = client.post("/api/route/start") {
            header(HttpHeaders.Host, "localhost")
            header(HttpHeaders.Authorization, "Bearer secret-test-token")
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody("""{"name":"Bad","points":[{"lat":37.7,"lng":-122.4}]}""")
        }
        assertEquals(HttpStatusCode.BadRequest, badPts.status)

        // Valid point list -> 200
        val goodPts = client.post("/api/route/start") {
            header(HttpHeaders.Host, "localhost")
            header(HttpHeaders.Authorization, "Bearer secret-test-token")
            header(HttpHeaders.ContentType, ContentType.Application.Json.toString())
            setBody("""{"name":"Drawn","points":[{"lat":37.7,"lng":-122.4},{"lat":37.71,"lng":-122.41}],"loop_mode":"LOOP"}""")
        }
        assertEquals(HttpStatusCode.OK, goodPts.status)
        val json = org.json.JSONObject(goodPts.bodyAsText())
        assertEquals(2, json.getInt("point_count"))
        assertEquals("Drawn", json.getString("route"))
    }
}
