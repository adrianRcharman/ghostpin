package com.ghostpin.app

import com.ghostpin.app.data.db.PlaylistEntity
import com.ghostpin.app.data.db.PlaylistStepEntity
import com.ghostpin.app.domain.model.GeoPoint
import com.ghostpin.app.engine.PlaylistRunner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaylistRunnerTest {

    @Test
    fun playlistRunner_advancesThroughStepsAndCompletesWhenLoopDisabled() {
        val runner = PlaylistRunner()
        val pl = PlaylistEntity(id = 1L, name = "Morning Plan", loopPlaylist = false)
        val steps = listOf(
            PlaylistStepEntity(id = 1, playlistId = 1L, stepOrder = 0, stepType = PlaylistRunner.STEP_WAIT, label = "Dwell", durationSeconds = 5L),
            PlaylistStepEntity(id = 2, playlistId = 1L, stepOrder = 1, stepType = PlaylistRunner.STEP_ROUTE, label = "Walk A", routeId = 10L),
            PlaylistStepEntity(id = 3, playlistId = 1L, stepOrder = 2, stepType = PlaylistRunner.STEP_PATROL, label = "Patrol", durationSeconds = 10L)
        )

        val first = runner.start(pl, steps)
        assertEquals("Dwell", first?.label)
        assertTrue(runner.isActive)

        // Paused does not advance dwell timer
        assertEquals(PlaylistRunner.StepAdvanceResult.Continue, runner.onTick(6000L, isPaused = true, routeCompleted = false))
        assertEquals(0, runner.currentStepIndex)

        // Advance WAIT step
        assertEquals(PlaylistRunner.StepAdvanceResult.Continue, runner.onTick(3000L, isPaused = false, routeCompleted = false))
        val toRoute = runner.onTick(2500L, isPaused = false, routeCompleted = false)
        assertTrue(toRoute is PlaylistRunner.StepAdvanceResult.StartStep)
        assertEquals("Walk A", (toRoute as PlaylistRunner.StepAdvanceResult.StartStep).step.label)

        // ROUTE waits until routeCompleted=true
        assertEquals(PlaylistRunner.StepAdvanceResult.Continue, runner.onTick(10000L, isPaused = false, routeCompleted = false))
        val toPatrol = runner.onTick(500L, isPaused = false, routeCompleted = true)
        assertTrue(toPatrol is PlaylistRunner.StepAdvanceResult.StartStep)
        assertEquals("Patrol", (toPatrol as PlaylistRunner.StepAdvanceResult.StartStep).step.label)

        // PATROL completes playlist when loop=false
        val done = runner.onTick(10000L, isPaused = false, routeCompleted = false)
        assertEquals(PlaylistRunner.StepAdvanceResult.Completed, done)
        assertFalse(runner.isActive)
    }

    @Test
    fun playlistRunner_loopsBackToStepZeroWhenLoopEnabled() {
        val runner = PlaylistRunner()
        val pl = PlaylistEntity(id = 2L, name = "Patrol Loop", loopPlaylist = true)
        val steps = listOf(
            PlaylistStepEntity(id = 1, playlistId = 2L, stepOrder = 0, stepType = PlaylistRunner.STEP_WAIT, label = "Hold 1", durationSeconds = 2L),
            PlaylistStepEntity(id = 2, playlistId = 2L, stepOrder = 1, stepType = PlaylistRunner.STEP_TELEPORT, label = "Jump 2", lat = 35.67, lng = 139.65, durationSeconds = 0L)
        )
        runner.start(pl, steps)
        val step2 = runner.onTick(2000L, isPaused = false, routeCompleted = false) as PlaylistRunner.StepAdvanceResult.StartStep
        assertEquals("Jump 2", step2.step.label)
        assertEquals(35.67, runner.targetPointOrNull(step2.step, GeoPoint(0.0, 0.0)).lat, 1e-6)

        val loopBack = runner.onTick(0L, isPaused = false, routeCompleted = false) as PlaylistRunner.StepAdvanceResult.StartStep
        assertEquals("Hold 1", loopBack.step.label)
        assertEquals(0, runner.currentStepIndex)
        assertTrue(runner.isActive)

        runner.stop()
        assertFalse(runner.isActive)
    }
}
