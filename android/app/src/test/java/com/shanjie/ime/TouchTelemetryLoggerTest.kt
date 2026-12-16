package com.shanjie.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TouchTelemetryLoggerTest {

    @Test
    fun telemetryDefaultsToDisabled() {
        assertFalse(TouchTelemetryLogger.DEFAULT_ENABLED)
    }

    @Test
    fun formatTapLineContainsDiagnosticsAndEscapesText() {
        val line = TouchTelemetryLogger.formatTapLine(
            TouchTapEvent(
                ts = 1700000000000L,
                action = "char",
                geoLabel = "w",
                hitLabel = "q",
                hitboxShifted = true,
                dxNorm = -0.35f,
                dyNorm = 0.05f,
                downX = 128,
                downY = 1777,
                upX = 130,
                upY = 1776,
                keyW = 108,
                keyH = 120,
                altChar = 'w',
                altRatio = 0.512f,
                nearestAltChar = 'w',
                nearestAltRatio = 0.512f,
                geoWeight = 0f,
                primaryWeight = 0.9f,
                preBefore = "qq",
                preAfter = "qqq",
                candidates = listOf("晶", "說\"話\""),
                isPrediction = false,
                committed = "",
                leftContext = "今天\n測試",
            ),
        )
        assertTrue(line.startsWith("{\"ev\":\"tap\""))
        assertTrue(line.contains("\"geo\":\"w\""))
        assertTrue(line.contains("\"hit\":\"q\""))
        assertTrue(line.contains("\"shifted\":true"))
        assertTrue(line.contains("\"nearAlt\":\"w\""))
        assertTrue(line.contains("\"說\\\"話\\\"\""))
        assertTrue(line.contains("\"ctx\":\"天\\n測試\""))
    }

    @Test
    fun hitTestWithTouchPopulatesDiagnosticFieldsEvenBelowRescueThreshold() {
        val keys = KeyboardLayout.buildKeys(KeyboardMode.ALPHA, shifted = false, widthPx = 1080f, heightPx = 560f)
        val oKey = keys.first { it.action is KeyAction.CharKey && (it.action as KeyAction.CharKey).ch == 'o' }
        val cx = (oKey.left + oKey.right) * 0.5f
        val cy = (oKey.top + oKey.bottom) * 0.5f

        // Tap slightly left of O center (inside ambiguous dead zone, so altChar is null,
        // but nearestAltChar should still record 'i' for telemetry analysis).
        val hit = KeyboardLayout.hitTestWithTouch(keys, cx - 10f, cy, null)
        assertNotNull(hit)
        assertEquals("o", hit!!.geoKey.label)
        assertEquals("o", hit.key.label)
        assertFalse(hit.hitboxShifted)
        assertEquals(null, hit.altChar)
        assertEquals('i', hit.nearestAltChar)
        assertTrue(hit.nearestAltRatio > 0f)
        assertTrue(hit.dxNorm < 0f)
    }

    @Test
    fun hitTestWithTouchRecordsHitboxShiftAndWeights() {
        val keys = KeyboardLayout.buildKeys(KeyboardMode.ALPHA, shifted = false, widthPx = 1080f, heightPx = 560f)
        val wKey = keys.first { it.action is KeyAction.CharKey && (it.action as KeyAction.CharKey).ch == 'w' }
        val weights = FloatArray(KeyboardLayout.LIU_ROOT_KEYS.length)
        weights[KeyboardLayout.rootKeyIndex('q')] = 1.0f

        val hit = KeyboardLayout.hitTestWithTouch(keys, wKey.left + 12f, (wKey.top + wKey.bottom) * 0.5f, weights)
        assertNotNull(hit)
        assertEquals("w", hit!!.geoKey.label)
        assertEquals("q", hit.key.label)
        assertTrue(hit.hitboxShifted)
        assertEquals(0f, hit.geoWeight, 0.001f)
        assertEquals(1f, hit.primaryWeight, 0.001f)
    }
}
