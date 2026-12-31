package com.ghostpin.app

import com.ghostpin.app.automation.ScheduleManager
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime

class ScheduleManagerDstTest {

    @Test
    fun springForward_handlesSkippedLocalHourSafely() {
        val ny = ZoneId.of("America/New_York")
        // 2026-03-08 01:30 EST (just before 02:00 -> 03:00 DST jump)
        val before = ZonedDateTime.of(2026, 3, 8, 1, 30, 0, 0, ny).toInstant().toEpochMilli()
        val next = ScheduleManager.computeNextTriggerMillis(2, 30, daysMask = 0b1111111, nowMillis = before, zoneId = ny)
        assertNotNull(next)
        assertTrue(next!! > before)
        val resolved = ZonedDateTime.ofInstant(Instant.ofEpochMilli(next), ny)
        assertTrue(resolved.hour >= 3)
    }

    @Test
    fun fallBack_handlesAmbiguousLocalHourSafely() {
        val ny = ZoneId.of("America/New_York")
        // 2026-11-01 00:30 EDT (before 02:00 -> 01:00 fallback)
        val before = ZonedDateTime.of(2026, 11, 1, 0, 30, 0, 0, ny).toInstant().toEpochMilli()
        val next = ScheduleManager.computeNextTriggerMillis(1, 30, daysMask = 0b1111111, nowMillis = before, zoneId = ny)
        assertNotNull(next)
        assertTrue(next!! > before)
    }
}
