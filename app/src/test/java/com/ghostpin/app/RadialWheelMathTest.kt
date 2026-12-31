package com.ghostpin.app

import com.ghostpin.app.overlay.RadialWheelMath
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RadialWheelMathTest {

    @Test
    fun sliceIndexFor_handlesCancelBoundsAndCardinalDirections() {
        val inner = 40f
        val outer = 120f

        // Center cancel zone
        assertNull(RadialWheelMath.sliceIndexFor(0f, 0f, inner, outer, 4))
        assertNull(RadialWheelMath.sliceIndexFor(20f, 10f, inner, outer, 4))

        // Far outside wheel
        assertNull(RadialWheelMath.sliceIndexFor(200f, 0f, inner, outer, 4))

        // Empty slice count
        assertNull(RadialWheelMath.sliceIndexFor(80f, 0f, inner, outer, 0))

        // 4 slices: 0=Top(12), 1=Right(3), 2=Bottom(6), 3=Left(9)
        assertEquals(0, RadialWheelMath.sliceIndexFor(0f, -80f, inner, outer, 4))
        assertEquals(1, RadialWheelMath.sliceIndexFor(80f, 0f, inner, outer, 4))
        assertEquals(2, RadialWheelMath.sliceIndexFor(0f, 80f, inner, outer, 4))
        assertEquals(3, RadialWheelMath.sliceIndexFor(-80f, 0f, inner, outer, 4))

        // 8 slices: top-right diagonal is slice 1
        assertEquals(1, RadialWheelMath.sliceIndexFor(60f, -60f, inner, outer, 8))
        assertEquals(7, RadialWheelMath.sliceIndexFor(-60f, -60f, inner, outer, 8))
    }
}
