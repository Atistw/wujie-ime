package com.shanjie.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardLayoutTest {
    @Test
    fun alphaLayoutContainsQwertyAnd123AwayFromBottomLeftWithoutGlobe() {
        val keys = KeyboardLayout.buildKeys(KeyboardMode.ALPHA, shifted = false, widthPx = 1080f, heightPx = 600f)
        val chars = keys.mapNotNull { (it.action as? KeyAction.CharKey)?.ch }.toSet()
        for (c in 'a'..'z') {
            assertTrue("Missing key $c", c in chars)
        }
        assertFalse(keys.any { it.action == KeyAction.Globe })
        val toggle = keys.first { it.action == KeyAction.ToggleMode && it.label == "123" }
        assertTrue("123 should not hug bottom-left corner", toggle.left > 0f)
        assertTrue(keys.any { it.action == KeyAction.Space })
        assertTrue(keys.any { it.action == KeyAction.Backspace })
        assertTrue(keys.any { it.action == KeyAction.Enter })
    }

    @Test
    fun symbolsLayoutContainsDigitsAndAbcReturnWithoutGlobe() {
        val keys = KeyboardLayout.buildKeys(KeyboardMode.SYMBOLS, shifted = false, widthPx = 1080f, heightPx = 600f)
        val chars = keys.mapNotNull { (it.action as? KeyAction.CharKey)?.ch }.toSet()
        for (d in '0'..'9') {
            assertTrue("Missing digit $d", d in chars)
        }
        assertFalse(keys.any { it.action == KeyAction.Globe })
        val toggle = keys.first { it.action == KeyAction.ToggleMode && it.label == "ABC" }
        assertTrue("ABC should not hug bottom-left corner", toggle.left > 0f)
    }

    @Test
    fun hitTestReturnsExactKeyAtCenterAndHandlesMargin() {
        val keys = KeyboardLayout.buildKeys(KeyboardMode.ALPHA, shifted = false, widthPx = 1000f, heightPx = 400f)
        for (k in keys) {
            val cx = (k.left + k.right) * 0.5f
            val cy = (k.top + k.bottom) * 0.5f
            assertEquals(k, KeyboardLayout.hitTest(keys, cx, cy))
        }
        val marginHit = KeyboardLayout.hitTest(keys, 5f, 150f)
        assertNotNull(marginHit)
        assertEquals(KeyAction.CharKey('a'), marginHit!!.action)
    }
}
