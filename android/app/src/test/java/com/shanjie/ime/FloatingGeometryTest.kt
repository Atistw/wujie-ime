package com.shanjie.ime

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs

class FloatingGeometryTest {
    private val area = IRect(0, 0, 1000, 2000)

    @Test fun boundsAndInvalidFractions() {
        assertEquals(IRect(0, 0, 700, 600), FloatingGeometry.boxRect(area, 700, 600, 0f, 0f))
        assertEquals(IRect(300, 1400, 1000, 2000), FloatingGeometry.boxRect(area, 700, 600, 1f, 1f))
        assertEquals(0f to 1f, FloatingGeometry.fractionFromDrag(area, 700, 600, -50, 5000))
        assertEquals(0.5f to 1f, FloatingGeometry.clamp(Float.NaN, Float.POSITIVE_INFINITY))
        assertEquals(0f to 1f, FloatingGeometry.clamp(-1f, 2f))
    }

    @Test fun extremeDragCoordinatesClampWithoutOverflow() {
        val shifted = IRect(20, 30, 1020, 2030)
        assertEquals(0f to 0f, FloatingGeometry.fractionFromDrag(shifted, 700, 600, Int.MIN_VALUE, Int.MIN_VALUE))
        val negative = IRect(-20, -30, 980, 1970)
        assertEquals(1f to 1f, FloatingGeometry.fractionFromDrag(negative, 700, 600, Int.MAX_VALUE, Int.MAX_VALUE))
    }

    @Test fun roundTripAndCenteredAxes() {
        val shifted = IRect(20, 30, 1020, 2030)
        val box = FloatingGeometry.boxRect(shifted, 700, 600, 0.37f, 0.62f)
        val (x, y) = FloatingGeometry.fractionFromDrag(shifted, 700, 600, box.left, box.top)
        assertTrue(abs(x - 0.37f) <= 1f / 300)
        assertTrue(abs(y - 0.62f) <= 1f / 1400)
        assertEquals(-100, FloatingGeometry.boxRect(area, 1200, 600, 0f, 0f).left)
        assertEquals(0.5f to 0.5f, FloatingGeometry.fractionFromDrag(area, 1200, 2000, 0, 0))
        assertEquals(box, FloatingGeometry.touchRegionRect(box))
        assertNotSame(box, FloatingGeometry.touchRegionRect(box))
    }

    @Test fun width() {
        assertEquals  (700, FloatingGeometry.floatWidth(1000, 280))
        assertEquals(280, FloatingGeometry.floatWidth(300, 280))
        assertEquals(200, FloatingGeometry.floatWidth(200, 280))
    }
}
