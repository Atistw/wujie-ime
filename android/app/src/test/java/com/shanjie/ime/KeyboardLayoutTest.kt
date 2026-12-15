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
        val comma = keys.first { it.action == KeyAction.CharKey(',') }
        assertEquals(0f, toggle.left, 0.01f)
        assertEquals(toggle.right, comma.left, 0.01f)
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
        assertEquals(40f, portrait.extraBottomBufferDp, 0.01f)

        val tabletLandscape = KeyboardLayout.computeDimensions(isLandscape = true, screenHeightDp = 640f)
        assertEquals(28f, tabletLandscape.extraBottomBufferDp, 0.01f)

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
        val comma = keys.first { it.action == KeyAction.CharKey(',') }
        assertEquals(0f, toggle.left, 0.01f)
        assertEquals(toggle.right, comma.left, 0.01f)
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

    @Test
    fun dynamicHitboxExpandsHighProbabilityNextKeyWithoutStealingDeadCenter() {
        val keys = KeyboardLayout.buildKeys(KeyboardMode.ALPHA, false, 1000f, 400f)
        val keyI = keys.first { it.action == KeyAction.CharKey('i') }
        val keyO = keys.first { it.action == KeyAction.CharKey('o') }

        val weights = FloatArray(KeyboardLayout.LIU_ROOT_KEYS.length)
        weights[KeyboardLayout.rootKeyIndex('i')] = 0.95f
        weights[KeyboardLayout.rootKeyIndex('o')] = 0.05f

        // Tap just across the border inside 'o' (5% into 'o'): dynamic hitbox pulls it to high-prob 'i'.
        val borderX = keyO.left + (keyO.right - keyO.left) * 0.08f
        val midY = (keyO.top + keyO.bottom) * 0.5f
        val hitBorder = KeyboardLayout.hitTestWithTouch(keys, borderX, midY, weights)
        assertEquals(KeyAction.CharKey('i'), hitBorder?.key?.action)

        // Tap dead center of legal key 'o': must stay on 'o' and not be stolen!
        val centerO = (keyO.left + keyO.right) * 0.5f
        val hitCenter = KeyboardLayout.hitTestWithTouch(keys, centerO, midY, weights)
        assertEquals(KeyAction.CharKey('o'), hitCenter?.key?.action)
    }

    @Test
    fun ambiguousBorderTapExtractsNeighborAltKeyAndRatio() {
        val keys = KeyboardLayout.buildKeys(KeyboardMode.ALPHA, false, 1000f, 400f)
        val keyO = keys.first { it.action == KeyAction.CharKey('o') }
        val midY = (keyO.top + keyO.bottom) * 0.5f

        // Center tap on 'o' -> no altChar.
        val centerHit = KeyboardLayout.hitTestWithTouch(keys, (keyO.left + keyO.right) * 0.5f, midY, null)
        assertEquals(KeyAction.CharKey('o'), centerHit?.key?.action)
        assertEquals(null, centerHit?.altChar)

        // Left-edge tap on 'o' (near 'i') -> primary 'o', altChar 'i', high altRatio.
        val edgeX = keyO.left + (keyO.right - keyO.left) * 0.06f
        val edgeHit = KeyboardLayout.hitTestWithTouch(keys, edgeX, midY, null)
        assertEquals(KeyAction.CharKey('o'), edgeHit?.key?.action)
        assertEquals('i', edgeHit?.altChar)
        assertTrue((edgeHit?.altRatio ?: 0f) > 0.75f)
    }

    @Test
    fun englishModeShowsEngLabelOnSpaceKey() {
        val zhKeys = KeyboardLayout.buildKeys(KeyboardMode.ALPHA, shifted = false, widthPx = 1080f, heightPx = 600f, englishMode = false)
        val enKeys = KeyboardLayout.buildKeys(KeyboardMode.ALPHA, shifted = false, widthPx = 1080f, heightPx = 600f, englishMode = true)
        assertEquals("空白", zhKeys.first { it.action == KeyAction.Space }.label)
        assertEquals("ENG", enKeys.first { it.action == KeyAction.Space }.label)
    }
}
