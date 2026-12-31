package com.ghostpin.app.domain.safety

import com.ghostpin.app.domain.model.CooldownState
import com.ghostpin.app.domain.model.TravelTimeEstimate
import kotlin.math.roundToLong

object CooldownCalculator {

    /**
     * Standard distance-tiered cooldown safety timer (in seconds).
     * Caps at 7200 seconds (2 hours) for long intercontinental jumps.
     */
    fun recommendedCooldownSeconds(distanceMeters: Double): Long {
        val km = (distanceMeters.coerceAtLeast(0.0)) / 1000.0
        return when {
            km < 0.1 -> 0L
            km < 1.0 -> 30L
            km < 5.0 -> 120L       // 2 min
            km < 10.0 -> 420L      // 7 min
            km < 25.0 -> 900L      // 15 min
            km < 50.0 -> 1200L     // 20 min
            km < 100.0 -> 2100L    // 35 min
            km < 250.0 -> 2700L    // 45 min
            km < 500.0 -> 3900L    // 65 min
            km < 1000.0 -> 5700L   // 95 min
            else -> 7200L          // 120 min max
        }
    }

    fun createCooldownState(
        distanceMeters: Double,
        nowEpochMs: Long = System.currentTimeMillis()
    ): CooldownState {
        val seconds = recommendedCooldownSeconds(distanceMeters)
        return CooldownState(
            distanceMeters = distanceMeters,
            recommendedTotalSeconds = seconds,
            expiresAtEpochMs = nowEpochMs + (seconds * 1000L)
        )
    }

    fun estimateTravelTimes(distanceMeters: Double): TravelTimeEstimate {
        val km = (distanceMeters.coerceAtLeast(0.0)) / 1000.0
        val walkSeconds = ((km / 5.0) * 3600.0).roundToLong()
        val driveSeconds = ((km / 80.0) * 3600.0).roundToLong()
        val trainSeconds = ((km / 250.0) * 3600.0).roundToLong()
        val flightSeconds = if (km < 80.0) {
            driveSeconds
        } else {
            (((km / 850.0) * 3600.0) + 2700.0).roundToLong() // +45 min airport boarding
        }
        return TravelTimeEstimate(
            distanceMeters = distanceMeters,
            walkSeconds = walkSeconds,
            driveSeconds = driveSeconds,
            trainSeconds = trainSeconds,
            flightSeconds = flightSeconds
        )
    }
}
