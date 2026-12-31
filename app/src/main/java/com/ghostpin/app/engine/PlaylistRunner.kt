package com.ghostpin.app.engine

import com.ghostpin.app.data.db.PlaylistEntity
import com.ghostpin.app.data.db.PlaylistStepEntity
import com.ghostpin.app.domain.model.GeoPoint

/**
 * Pure JVM-testable state machine for multi-step chained spoofing itineraries
 * (`TELEPORT`, `ROUTE`, `PATROL`, `WAIT`).
 */
class PlaylistRunner {

    var playlistId: Long? = null
        private set
    var playlistName: String = ""
        private set
    var loopPlaylist: Boolean = false
        private set
    var steps: List<PlaylistStepEntity> = emptyList()
        private set
    var currentStepIndex: Int = -1
        private set
    var stepElapsedMs: Long = 0L
        private set

    val isActive: Boolean get() = steps.isNotEmpty() && currentStepIndex in steps.indices

    val currentStep: PlaylistStepEntity?
        get() = steps.getOrNull(currentStepIndex)

    fun start(playlist: PlaylistEntity, orderedSteps: List<PlaylistStepEntity>): PlaylistStepEntity? {
        if (orderedSteps.isEmpty()) {
            stop()
            return null
        }
        playlistId = playlist.id
        playlistName = playlist.name
        loopPlaylist = playlist.loopPlaylist
        steps = orderedSteps.sortedBy { it.stepOrder }
        currentStepIndex = 0
        stepElapsedMs = 0L
        return steps.first()
    }

    fun stop() {
        playlistId = null
        playlistName = ""
        loopPlaylist = false
        steps = emptyList()
        currentStepIndex = -1
        stepElapsedMs = 0L
    }

    /**
     * Advances the active step timer. Returns the NEXT step to activate when the current
     * WAIT or timed PATROL step expires (or `null` to remain on the current step).
     * Sets [isActive] to false when the final step completes and [loopPlaylist] is false.
     */
    fun onTick(deltaTimeMs: Long, isPaused: Boolean, routeCompleted: Boolean): StepAdvanceResult {
        if (!isActive) return StepAdvanceResult.Idle
        if (isPaused) return StepAdvanceResult.Continue

        val step = steps[currentStepIndex]
        if (step.stepType == STEP_ROUTE) {
            return if (routeCompleted) advanceToNextStep() else StepAdvanceResult.Continue
        }

        val durationMs = step.durationSeconds.coerceAtLeast(0L) * 1000L
        if (step.stepType == STEP_TELEPORT && durationMs == 0L) {
            return advanceToNextStep()
        }

        stepElapsedMs += deltaTimeMs.coerceAtLeast(0L)
        return if (durationMs > 0L && stepElapsedMs >= durationMs) {
            advanceToNextStep()
        } else {
            StepAdvanceResult.Continue
        }
    }

    fun advanceToNextStep(): StepAdvanceResult {
        if (!isActive) return StepAdvanceResult.Idle
        val nextIdx = currentStepIndex + 1
        return when {
            nextIdx < steps.size -> {
                currentStepIndex = nextIdx
                stepElapsedMs = 0L
                StepAdvanceResult.StartStep(steps[nextIdx])
            }
            loopPlaylist && steps.isNotEmpty() -> {
                currentStepIndex = 0
                stepElapsedMs = 0L
                StepAdvanceResult.StartStep(steps[0])
            }
            else -> {
                stop()
                StepAdvanceResult.Completed
            }
        }
    }

    fun displayLabel(): String {
        val step = currentStep ?: return ""
        return step.label.ifBlank {
            when (step.stepType) {
                STEP_TELEPORT -> "Teleport"
                STEP_ROUTE -> "Route"
                STEP_PATROL -> "Patrol (${step.durationSeconds}s)"
                else -> "Wait (${step.durationSeconds}s)"
            }
        }
    }

    fun targetPointOrNull(step: PlaylistStepEntity, fallback: GeoPoint): GeoPoint =
        if (step.lat.isFinite() && step.lng.isFinite() && (step.lat != 0.0 || step.lng != 0.0)) {
            GeoPoint(step.lat, step.lng, fallback.alt)
        } else {
            fallback
        }

    sealed class StepAdvanceResult {
        data object Idle : StepAdvanceResult()
        data object Continue : StepAdvanceResult()
        data class StartStep(val step: PlaylistStepEntity) : StepAdvanceResult()
        data object Completed : StepAdvanceResult()
    }

    companion object {
        const val STEP_TELEPORT = "TELEPORT"
        const val STEP_ROUTE = "ROUTE"
        const val STEP_PATROL = "PATROL"
        const val STEP_WAIT = "WAIT"
    }
}
