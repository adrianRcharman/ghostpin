package com.ghostpin.app.domain.realism

import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import kotlin.random.Random

data class RealismConfig(
    val jitterEnabled: Boolean = true,
    val jitterMaxMeters: Double = 1.8,
    val autoAltitudeEnabled: Boolean = true,
    val terrainAltitudeMeters: Double = 15.0,
    val manualAltitudeMeters: Double = 15.0,
    val altitudeVarianceMeters: Double = 1.0,
    val accuracyFluctuationEnabled: Boolean = true,
    val accuracyMinMeters: Float = 3.0f,
    val accuracyMaxMeters: Float = 12.0f,
    val speedNoiseFraction: Double = 0.03
)

data class RealisticFix(
    val point: GeoPoint,
    val accuracyMeters: Float,
    val verticalAccuracyMeters: Float,
    val speedMps: Float,
    val speedAccuracyMps: Float,
    val bearingDegrees: Float,
    val bearingAccuracyDegrees: Float,
    val satellites: Int
)

/**
 * Produces correlated Ornstein-Uhlenbeck micro-drift, natural altitude noise,
 * fluctuating horizontal accuracy, and organic speed/bearing vectors so mock
 * telemetry behaves like a genuine GNSS receiver rather than a frozen constant.
 */
class RealismEngine(private val random: Random = Random.Default) {

    private var driftNorthMeters = 0.0
    private var driftEastMeters = 0.0
    private var currentAccuracy = 5.5f
    private var currentAltOffset = 0.0

    fun reset() {
        driftNorthMeters = 0.0
        driftEastMeters = 0.0
        currentAccuracy = 5.5f
        currentAltOffset = 0.0
    }

    fun apply(
        basePoint: GeoPoint,
        baseSpeedMps: Float,
        baseBearingDegrees: Float,
        config: RealismConfig
    ): RealisticFix {
        // 1. Correlated micro-drift (jitter)
        val emittedPoint = if (config.jitterEnabled && config.jitterMaxMeters > 0.0) {
            val maxM = config.jitterMaxMeters.coerceIn(0.1, 15.0)
            // Mean-reverting Ornstein-Uhlenbeck step
            val stepScale = maxM * 0.28
            driftNorthMeters = (driftNorthMeters * 0.72) + ((random.nextDouble() * 2.0 - 1.0) * stepScale)
            driftEastMeters = (driftEastMeters * 0.72) + ((random.nextDouble() * 2.0 - 1.0) * stepScale)

            val mag = kotlin.math.sqrt(driftNorthMeters * driftNorthMeters + driftEastMeters * driftEastMeters)
            if (mag > maxM) {
                val scale = maxM / mag
                driftNorthMeters *= scale
                driftEastMeters *= scale
            }
            val finalDist = kotlin.math.sqrt(driftNorthMeters * driftNorthMeters + driftEastMeters * driftEastMeters)
            val finalBearing = GeoMath.normalizeAngle(Math.toDegrees(kotlin.math.atan2(driftEastMeters, driftNorthMeters)))
            GeoMath.offsetPoint(basePoint, finalDist, finalBearing)
        } else {
            driftNorthMeters = 0.0
            driftEastMeters = 0.0
            basePoint
        }

        // 2. Terrain altitude + subtle noise
        val baseAlt = if (config.autoAltitudeEnabled) {
            config.terrainAltitudeMeters
        } else {
            config.manualAltitudeMeters
        }
        val altVariance = config.altitudeVarianceMeters.coerceAtLeast(0.0)
        val alt = if (altVariance > 0.0) {
            currentAltOffset = (currentAltOffset * 0.75) + ((random.nextDouble() * 2.0 - 1.0) * altVariance * 0.35)
            currentAltOffset = currentAltOffset.coerceIn(-altVariance, altVariance)
            baseAlt + currentAltOffset
        } else {
            baseAlt
        }

        // 3. Fluctuating horizontal accuracy radius
        val minAcc = config.accuracyMinMeters.coerceAtLeast(1.0f)
        val maxAcc = config.accuracyMaxMeters.coerceAtLeast(minAcc + 0.1f)
        val accuracy = if (config.accuracyFluctuationEnabled) {
            val delta = ((random.nextFloat() * 2f) - 1f) * ((maxAcc - minAcc) * 0.22f)
            currentAccuracy = (currentAccuracy + delta).coerceIn(minAcc, maxAcc)
            currentAccuracy
        } else {
            minAcc
        }

        // 4. Organic speed & bearing vectors
        val speed = if (baseSpeedMps > 0.05f) {
            val noise = 1.0 + ((random.nextDouble() * 2.0 - 1.0) * config.speedNoiseFraction)
            (baseSpeedMps * noise).toFloat().coerceAtLeast(0.1f)
        } else {
            0.0f
        }

        val bearing = if (speed > 0.05f) {
            GeoMath.normalizeAngle(baseBearingDegrees.toDouble()).toFloat()
        } else {
            GeoMath.normalizeAngle(baseBearingDegrees.toDouble()).toFloat()
        }

        val satellites = if (config.accuracyFluctuationEnabled) {
            random.nextInt(9, 17)
        } else {
            14
        }

        return RealisticFix(
            point = emittedPoint.copy(alt = alt),
            accuracyMeters = accuracy,
            verticalAccuracyMeters = (accuracy * 1.4f).coerceIn(2.0f, 20.0f),
            speedMps = speed,
            speedAccuracyMps = if (speed > 0.05f) 0.4f else 0.1f,
            bearingDegrees = bearing,
            bearingAccuracyDegrees = if (speed > 0.05f) 5.0f else 15.0f,
            satellites = satellites
        )
    }
}
