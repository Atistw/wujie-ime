package com.shanjie.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchCalibrationTest {
    private val keys = KeyboardLayout.buildKeys(KeyboardMode.ALPHA, shifted = false, widthPx = 1000f, heightPx = 600f)

    @Test
    fun promptSequenceCoversAll26Letters() {
        assertEquals(30, TouchCalibration.PROMPT_SEQUENCE.size)
        val unique = TouchCalibration.PROMPT_SEQUENCE.toSet()
        assertEquals(('a'..'z').toSet(), unique)
    }

    @Test
    fun fitLearnsPerRowOffsetAndRejectsOutliers() {
        val samples = mutableListOf<CalibrationSample>()
        for (ch in TouchCalibration.PROMPT_SEQUENCE) {
            val row = TouchCalibration.rowIndexOf(ch)
            val dy = when (row) {
                0 -> 0.26f
                1 -> 0.18f
                else -> 0.10f
            }
            val dx = if (TouchCalibration.isRightHalf(ch)) 0.08f else -0.06f
            samples.add(CalibrationSample(ch, row, TouchCalibration.isRightHalf(ch), dx, dy))
        }
        // Inject wild outliers that must be ignored by fit()
        samples.add(CalibrationSample('q', 0, false, 3.0f, 3.0f))
        samples.add(CalibrationSample('p', 0, true, -2.5f, -2.5f))

        val cal = TouchCalibration.fit(samples)
        assertNotNull(cal)
        cal!!
        assertTrue(cal.isActive)
        assertEquals(30, cal.sampleCount)
        assertTrue("row0 should be ~0.20, got ${cal.row0DyNorm}", cal.row0DyNorm in 0.18f..0.23f)
        assertTrue("row1 should be ~0.14, got ${cal.row1DyNorm}", cal.row1DyNorm in 0.12f..0.16f)
        assertTrue("row2 should be ~0.08, got ${cal.row2DyNorm}", cal.row2DyNorm in 0.06f..0.10f)
        assertTrue(cal.leftDxNorm < 0f)
        assertTrue(cal.rightDxNorm > 0f)
    }

    @Test
    fun fitReturnsNullWhenTooFewSamples() {
        val few = List(5) { CalibrationSample('a', 1, false, 0f, 0.2f) }
        assertNull(TouchCalibration.fit(few))
    }

    @Test
    fun calibrationFixesDownwardThumbDriftWithoutAffectingSpaceBar() {
        val yKey = keys.first { (it.action as? KeyAction.CharKey)?.ch == 'y' }
        val hKey = keys.first { (it.action as? KeyAction.CharKey)?.ch == 'h' }
        val spaceKey = keys.first { it.action is KeyAction.Space }

        // Tap just below the y/h border (inside top of 'h')
        val tapX = (yKey.left + yKey.right) * 0.5f
        val tapY = hKey.top + (hKey.bottom - hKey.top) * 0.10f

        val uncalibrated = KeyboardLayout.hitTestWithTouch(keys, tapX, tapY)
        assertEquals('h', (uncalibrated?.key?.action as? KeyAction.CharKey)?.ch)

        val cal = TouchCalibration(
            enabled = true,
            sampleCount = 30,
            row0DyNorm = 0.24f,
            row1DyNorm = 0.20f,
            row2DyNorm = 0.12f,
        )
        val calibrated = KeyboardLayout.hitTestWithTouch(keys, tapX, tapY, calibration = cal)
        assertEquals('y', (calibrated?.key?.action as? KeyAction.CharKey)?.ch)

        // Space bar center must remain space
        val spX = (spaceKey.left + spaceKey.right) * 0.5f
        val spY = (spaceKey.top + spaceKey.bottom) * 0.5f
        val spHit = KeyboardLayout.hitTestWithTouch(keys, spX, spY, calibration = cal)
        assertEquals(KeyAction.Space, spHit?.key?.action)
    }

    @Test
    fun hitboxDampingProtectsCleanTapWhenPriorRootWasAmbiguous() {
        val lKey = keys.first { (it.action as? KeyAction.CharKey)?.ch == 'l' }
        val weights = FloatArray(KeyboardLayout.LIU_ROOT_KEYS.length)
        // Simulate "ha" prefix where 'k' (hak = 憂) has weight 1.0 and 'l' (hal) has weight 0.0
        weights[KeyboardLayout.rootKeyIndex('k')] = 1.0f

        // Tap slightly left of 'l' center (inside protected core)
        val tapX = (lKey.left + lKey.right) * 0.5f - (lKey.right - lKey.left) * 0.28f
        val tapY = (lKey.top + lKey.bottom) * 0.5f

        // Without prior ambiguity, dynamic hitbox pulls it to 'k'
        val fullHit = KeyboardLayout.hitTestWithTouch(keys, tapX, tapY, weights, hitboxScale = 1f)
        assertEquals('k', (fullHit?.key?.action as? KeyAction.CharKey)?.ch)

        // With high prior ambiguity (0.75 from y->h edge tap), damping protects 'l'
        val dampedScale = KeyboardLayout.hitboxScaleForPrefixAmbiguity(0.75f)
        assertTrue(dampedScale <= 0.25f)
        val dampedHit = KeyboardLayout.hitTestWithTouch(keys, tapX, tapY, weights, hitboxScale = dampedScale)
        assertEquals('l', (dampedHit?.key?.action as? KeyAction.CharKey)?.ch)
    }
}
