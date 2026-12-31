package com.ghostpin.app.domain.realism

import com.ghostpin.app.domain.math.GeoMath
import com.ghostpin.app.domain.model.GeoPoint
import kotlin.math.atan2
import kotlin.math.sqrt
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
    val speedNoiseFraction: Double = 0.03,
    val bearingNoiseDegrees: Double = 2.2
)

data class RealisticFix(
    val point: GeoPoint,
    val accuracyMeters: Float,
    val verticalAccuracyMeters: Float,
    val speedMps: Float,
    val speedAccuracyMps: Float,
    val bearingDegrees: Float,
    val bearingAccuracyDegrees: Float,
    val satellites: Int,
    val maxCn0: Int = 38,
    val meanCn0: Int = 31
)

/**
 * Composable modifier contract for the realism pipeline.
 * Modifiers can be ordered, toggled, tested, or extended independently.
 */
fun interface FixModifier {
    fun modify(fix: RealisticFix, config: RealismConfig, random: Random): RealisticFix
}

class JitterModifier : FixModifier {
    private var driftNorthMeters = 0.0
    private var driftEastMeters = 0.0

    fun reset() {
        driftNorthMeters = 0.0
        driftEastMeters = 0.0
    }

    override fun modify(fix: RealisticFix, config: RealismConfig, random: Random): RealisticFix {
        if (!config.jitterEnabled || config.jitterMaxMeters <= 0.0) {
            driftNorthMeters = 0.0
            driftEastMeters = 0.0
            return fix
        }
        val maxM = config.jitterMaxMeters.coerceIn(0.1, 15.0)
        val stepScale = maxM * 0.28
        driftNorthMeters = (driftNorthMeters * 0.72) + ((random.nextDouble() * 2.0 - 1.0) * stepScale)
        driftEastMeters = (driftEastMeters * 0.72) + ((random.nextDouble() * 2.0 - 1.0) * stepScale)

        val mag = sqrt(driftNorthMeters * driftNorthMeters + driftEastMeters * driftEastMeters)
        if (mag > maxM) {
            val scale = maxM / mag
            driftNorthMeters *= scale
            driftEastMeters *= scale
        }
        val finalDist = sqrt(driftNorthMeters * driftNorthMeters + driftEastMeters * driftEastMeters)
        val finalBearing = GeoMath.normalizeAngle(Math.toDegrees(atan2(driftEastMeters, driftNorthMeters)))
        val offset = GeoMath.offsetPoint(fix.point, finalDist, finalBearing)
        return fix.copy(point = offset.copy(alt = fix.point.alt))
    }
}

class AltitudeModifier : FixModifier {
    private var currentAltOffset = 0.0

    fun reset() {
        currentAltOffset = 0.0
    }

    override fun modify(fix: RealisticFix, config: RealismConfig, random: Random): RealisticFix {
        val baseAlt = if (config.autoAltitudeEnabled) config.terrainAltitudeMeters else config.manualAltitudeMeters
        val altVariance = config.altitudeVarianceMeters.coerceAtLeast(0.0)
        val alt = if (altVariance > 0.0) {
            currentAltOffset = (currentAltOffset * 0.75) + ((random.nextDouble() * 2.0 - 1.0) * altVariance * 0.35)
            currentAltOffset = currentAltOffset.coerceIn(-altVariance, altVariance)
            baseAlt + currentAltOffset
        } else {
            currentAltOffset = 0.0
            baseAlt
        }
        return fix.copy(point = fix.point.copy(alt = alt))
    }
}

class AccuracyModifier : FixModifier {
    private var currentAccuracy = 5.5f

    fun reset() {
        currentAccuracy = 5.5f
    }

    override fun modify(fix: RealisticFix, config: RealismConfig, random: Random): RealisticFix {
        val minAcc = config.accuracyMinMeters.coerceAtLeast(1.0f)
        val maxAcc = config.accuracyMaxMeters.coerceAtLeast(minAcc + 0.1f)
        val accuracy = if (config.accuracyFluctuationEnabled) {
            val delta = ((random.nextFloat() * 2f) - 1f) * ((maxAcc - minAcc) * 0.22f)
            currentAccuracy = (currentAccuracy + delta).coerceIn(minAcc, maxAcc)
            currentAccuracy
        } else {
            currentAccuracy = minAcc
            minAcc
        }
        return fix.copy(
            accuracyMeters = accuracy,
            verticalAccuracyMeters = (accuracy * 1.4f).coerceIn(2.0f, 20.0f)
        )
    }
}

class BearingNoiseModifier : FixModifier {
    private var lastMovingBearing = 0.0
    private var bearingDriftDeg = 0.0

    fun reset() {
        bearingDriftDeg = 0.0
    }

    override fun modify(fix: RealisticFix, config: RealismConfig, random: Random): RealisticFix {
        val speed = if (fix.speedMps > 0.05f) {
            val noise = 1.0 + ((random.nextDouble() * 2.0 - 1.0) * config.speedNoiseFraction)
            (fix.speedMps * noise).toFloat().coerceAtLeast(0.1f)
        } else {
            0.0f
        }

        val bearing = if (speed > 0.05f) {
            // Subtle correlated heading jitter while moving
            val maxDeg = config.bearingNoiseDegrees.coerceIn(0.0, 12.0)
            bearingDriftDeg = (bearingDriftDeg * 0.65) + ((random.nextDouble() * 2.0 - 1.0) * maxDeg * 0.5)
            bearingDriftDeg = bearingDriftDeg.coerceIn(-maxDeg, maxDeg)
            val noisy = GeoMath.normalizeAngle(fix.bearingDegrees.toDouble() + bearingDriftDeg)
            lastMovingBearing = noisy
            noisy.toFloat()
        } else {
            // When stationary, hold last heading with slight slow compass wander instead of exact duplicate branch
            bearingDriftDeg = (bearingDriftDeg * 0.85) + ((random.nextDouble() * 2.0 - 1.0) * 0.35)
            val stationaryBase = if (fix.bearingDegrees != 0f) fix.bearingDegrees.toDouble() else lastMovingBearing
            GeoMath.normalizeAngle(stationaryBase + bearingDriftDeg.coerceIn(-1.5, 1.5)).toFloat()
        }

        return fix.copy(
            speedMps = speed,
            speedAccuracyMps = if (speed > 0.05f) 0.4f else 0.1f,
            bearingDegrees = bearing,
            bearingAccuracyDegrees = if (speed > 0.05f) 5.0f else 18.0f
        )
    }
}

class SignalMetricsModifier : FixModifier {
    private var currentMaxCn0 = 38.0
    private var currentMeanCn0 = 31.0

    fun reset() {
        currentMaxCn0 = 38.0
        currentMeanCn0 = 31.0
    }

    override fun modify(fix: RealisticFix, config: RealismConfig, random: Random): RealisticFix {
        val satellites = if (config.accuracyFluctuationEnabled) {
            random.nextInt(9, 17)
        } else {
            14
        }
        val (maxCn0, meanCn0) = if (config.accuracyFluctuationEnabled) {
            val accFactor = ((12.0 - fix.accuracyMeters.coerceIn(2f, 20f)) / 10.0) * 2.0
            currentMaxCn0 = (currentMaxCn0 + (random.nextDouble() * 2.0 - 1.0) * 1.4 + accFactor * 0.1).coerceIn(33.0, 45.0)
            currentMeanCn0 = (currentMeanCn0 + (random.nextDouble() * 2.0 - 1.0) * 1.1 + accFactor * 0.1).coerceIn(24.0, (currentMaxCn0 - 3.0).coerceAtLeast(25.0))
            currentMaxCn0.toInt() to currentMeanCn0.toInt()
        } else {
            39 to 32
        }
        return fix.copy(
            satellites = satellites,
            maxCn0 = maxCn0,
            meanCn0 = meanCn0
        )
    }
}

/**
 * Produces correlated Ornstein-Uhlenbeck micro-drift, natural altitude noise,
 * fluctuating horizontal accuracy, organic speed/bearing vectors, and dynamic CN0
 * via an ordered, extensible chain of FixModifier plugins.
 */
class RealismEngine(
    private val random: Random = Random.Default,
    private val jitterModifier: JitterModifier = JitterModifier(),
    private val altitudeModifier: AltitudeModifier = AltitudeModifier(),
    private val accuracyModifier: AccuracyModifier = AccuracyModifier(),
    private val bearingNoiseModifier: BearingNoiseModifier = BearingNoiseModifier(),
    private val signalMetricsModifier: SignalMetricsModifier = SignalMetricsModifier(),
    private val extraModifiers: List<FixModifier> = emptyList()
) {
    private val pipeline: List<FixModifier> = buildList {
        add(jitterModifier)
        add(altitudeModifier)
        add(accuracyModifier)
        add(bearingNoiseModifier)
        add(signalMetricsModifier)
        addAll(extraModifiers)
    }

    fun reset() {
        jitterModifier.reset()
        altitudeModifier.reset()
        accuracyModifier.reset()
        bearingNoiseModifier.reset()
        signalMetricsModifier.reset()
    }

    fun apply(
        basePoint: GeoPoint,
        baseSpeedMps: Float,
        baseBearingDegrees: Float,
        config: RealismConfig
    ): RealisticFix {
        var fix = RealisticFix(
            point = basePoint,
            accuracyMeters = config.accuracyMinMeters.coerceAtLeast(1.0f),
            verticalAccuracyMeters = 5.0f,
            speedMps = baseSpeedMps,
            speedAccuracyMps = 0.2f,
            bearingDegrees = GeoMath.normalizeAngle(baseBearingDegrees.toDouble()).toFloat(),
            bearingAccuracyDegrees = 5.0f,
            satellites = 14
        )
        for (modifier in pipeline) {
            fix = modifier.modify(fix, config, random)
        }
        return fix
    }
}
