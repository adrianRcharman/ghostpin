package com.ghostpin.app

import android.app.Application
import com.ghostpin.app.automation.tasker.TaskerActionSpec
import com.ghostpin.app.automation.tasker.TaskerActionType
import com.ghostpin.app.automation.tasker.TaskerConditionState
import com.ghostpin.app.automation.tasker.TaskerFireReceiver
import com.ghostpin.app.automation.tasker.TaskerPluginContract
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.domain.model.LoopMode
import com.ghostpin.app.domain.model.SpoofStatus
import com.ghostpin.app.domain.model.TelemetrySnapshot
import com.ghostpin.app.service.SpoofCommand
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class TaskerPluginTest {

    @Test
    fun actionBundle_roundTripsAllFieldsAndMapsToSpoofCommand() {
        val spec = TaskerActionSpec(
            type = TaskerActionType.START_ROUTE,
            routeId = 42L,
            routeName = "Morning Loop",
            speedKmh = 12.5,
            loopMode = LoopMode.PING_PONG
        )
        val bundle = TaskerPluginContract.encodeAction(spec)
        val decoded = TaskerPluginContract.decodeAction(bundle)
        assertNotNull(decoded)
        assertEquals(TaskerActionType.START_ROUTE, decoded!!.type)
        assertEquals(42L, decoded.routeId)
        assertEquals("Morning Loop", decoded.routeName)
        assertEquals(12.5, decoded.speedKmh!!, 1e-6)
        assertEquals(LoopMode.PING_PONG, decoded.loopMode)
        assertTrue(TaskerPluginContract.buildActionBlurb(decoded).contains("Morning Loop"))

        val cmd = TaskerFireReceiver.toSpoofCommand(decoded)
        assertTrue(cmd is SpoofCommand.StartRouteById)
        val routeCmd = cmd as SpoofCommand.StartRouteById
        assertEquals(42L, routeCmd.routeId)
        assertEquals(LoopMode.PING_PONG, routeCmd.loopModeOverride)

        val killCmd = TaskerFireReceiver.toSpoofCommand(TaskerActionSpec(type = TaskerActionType.STOP))
        assertEquals(SpoofCommand.Stop, killCmd)
    }

    @Test
    fun conditionEvaluationAndVariables_reflectLiveTelemetry() {
        val bundle = TaskerPluginContract.encodeCondition(TaskerConditionState.ANY_ACTIVE)
        assertEquals(TaskerConditionState.ANY_ACTIVE, TaskerPluginContract.decodeCondition(bundle))

        assertFalse(TaskerPluginContract.evaluateCondition(TaskerConditionState.ANY_ACTIVE, SpoofStatus.IDLE))
        assertTrue(TaskerPluginContract.evaluateCondition(TaskerConditionState.ANY_ACTIVE, SpoofStatus.ACTIVE))
        assertTrue(TaskerPluginContract.evaluateCondition(TaskerConditionState.PAUSED, SpoofStatus.ROUTE_PAUSED))
        assertTrue(TaskerPluginContract.evaluateCondition(TaskerConditionState.ROUTE_PLAYING, SpoofStatus.ROUTE_PLAYING))
        assertTrue(TaskerPluginContract.evaluateCondition(TaskerConditionState.IDLE, SpoofStatus.IDLE))

        val vars = TaskerPluginContract.buildVariablesBundle(
            TelemetrySnapshot(
                status = SpoofStatus.ACTIVE,
                targetPin = GeoPoint(35.6762, 139.6503),
                pinName = "Tokyo",
                speedMps = 5.0f
            )
        )
        assertEquals("ACTIVE", vars.getString("%ghostpin_status"))
        assertEquals("Tokyo", vars.getString("%ghostpin_pin_name"))
        assertEquals("35.676200", vars.getString("%ghostpin_lat"))
        assertEquals("139.650300", vars.getString("%ghostpin_lng"))
        assertEquals("18.0", vars.getString("%ghostpin_speed_kmh"))
    }
}
