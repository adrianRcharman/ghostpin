package com.ghostpin.app

import com.ghostpin.app.domain.safety.CooldownCalculator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CooldownAndTravelTimeTest {

    @Test
    fun cooldownTiers_followDistanceEscalation() {
        assertEquals(0L, CooldownCalculator.recommendedCooldownSeconds(50.0))
        assertEquals(30L, CooldownCalculator.recommendedCooldownSeconds(500.0))
        assertEquals(120L, CooldownCalculator.recommendedCooldownSeconds(3_000.0))
        assertEquals(420L, CooldownCalculator.recommendedCooldownSeconds(8_000.0))
        assertEquals(900L, CooldownCalculator.recommendedCooldownSeconds(20_000.0))
        assertEquals(2100L, CooldownCalculator.recommendedCooldownSeconds(80_000.0))
        assertEquals(7200L, CooldownCalculator.recommendedCooldownSeconds(5_000_000.0))
    }

    @Test
    fun travelTimeEstimate_ordersModesLogically() {
        val est = CooldownCalculator.estimateTravelTimes(500_000.0) // 500 km
        assertTrue(est.flightSeconds < est.trainSeconds)
        assertTrue(est.trainSeconds < est.driveSeconds)
        assertTrue(est.driveSeconds < est.walkSeconds)
    }
}
