package com.shanjie.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun alphaLayoutAssignsSwipeUpDigitsAndSwipeDownSymbols() {
        val keys = KeyboardLayout.buildKeys(KeyboardMode.ALPHA, shifted = false, widthPx = 1080f, heightPx = 600f)
        val byChar = keys.mapNotNull { k ->
            val ch = (k.action as? KeyAction.CharKey)?.ch
            if (ch != null) ch to k else null
        }.toMap()

        assertEquals('1', byChar['q']?.swipeUpChar)
        assertEquals('0', byChar['p']?.swipeUpChar)
        assertEquals('!', byChar['q']?.swipeDownChar)
        assertEquals(')', byChar['p']?.swipeDownChar)
        assertNull(byChar['a']?.swipeUpChar)
        assertEquals('，', byChar['a']?.swipeDownChar)
        assertEquals('。', byChar['s']?.swipeDownChar)
        assertEquals('-', byChar['z']?.swipeDownChar)
        assertEquals('\'', byChar['m']?.swipeDownChar)
    }

    @Test
    fun detectSwipeHandlesUpDownAndIgnoresHorizontalOrShortDrag() {
        val keys = KeyboardLayout.buildKeys(KeyboardMode.ALPHA, shifted = false, widthPx = 1080f, heightPx = 600f)
        val qKey = keys.first { it.action == KeyAction.CharKey('q') }
        val aKey = keys.first { it.action == KeyAction.CharKey('a') }

        assertEquals(SwipeDirection.UP, KeyboardLayout.detectSwipe(qKey, dx = 5f, dy = -30f, thresholdPx = 22f))
        assertEquals(SwipeDirection.DOWN, KeyboardLayout.detectSwipe(qKey, dx = -4f, dy = 30f, thresholdPx = 22f))
        assertEquals(SwipeDirection.NONE, KeyboardLayout.detectSwipe(qKey, dx = 5f, dy = -10f, thresholdPx = 22f))
        assertEquals(SwipeDirection.NONE, KeyboardLayout.detectSwipe(qKey, dx = 45f, dy = -30f, thresholdPx = 22f))
        assertEquals(SwipeDirection.NONE, KeyboardLayout.detectSwipe(aKey, dx = 0f, dy = -30f, thresholdPx = 22f))
        assertEquals(SwipeDirection.DOWN, KeyboardLayout.detectSwipe(aKey, dx = 0f, dy = 30f, thresholdPx = 22f))
    }

    @Test
    fun computeDimensionsShrinksKeyboardInLandscapeToAvoidCoveringScreen() {
        val portrait = KeyboardLayout.computeDimensions(isLandscape = false, screenHeightDp = 873f)
        assertEquals(276f, portrait.keyboardHeightDp, 0.01f)
        assertEquals(48, portrait.candidateBarHeightDp)
        assertEquals(12f, portrait.extraBottomBufferDp, 0.01f)

        val landscape = KeyboardLayout.computeDimensions(isLandscape = true, screenHeightDp = 393f)
        assertTrue("Landscape keyboard should be <= 160dp", landscape.keyboardHeightDp <= 160f)
        val totalLandscapeDp = landscape.keyboardHeightDp + landscape.candidateBarHeightDp + landscape.extraBottomBufferDp
        assertTrue("Landscape IME total ($totalLandscapeDp dp) should stay under 50% of 393dp screen", totalLandscapeDp < 196.5f)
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
