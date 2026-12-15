package com.shanjie.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeControllerTest {
    private class FakeHost : ImeHost {
        val committed = mutableListOf<String>()
        var composing = ""
        var deletes = 0
        var enters = 0
        var switchedIme = 0
        var showedPicker = 0
        var openedSettings = 0
        var pastes = 0
        var leftContext = "你好"
        var lastState = UiState()

        override fun commitText(text: String) { committed.add(text) }
        override fun setComposingText(text: String) { composing = text }
        override fun deleteSurroundingChar() { deletes++ }
        override fun sendEnter() { enters++ }
        override fun switchToNextIme() { switchedIme++ }
        override fun showImePicker() { showedPicker++ }
        override fun openImportSettings() { openedSettings++ }
        override fun pasteFromClipboard() { pastes++ }
        override fun getLeftContext(maxChars: Int): String = leftContext.takeLast(maxChars)
        override fun onUiStateChanged(state: UiState) { lastState = state }
    }

    private class FakeEngine : ImeEngine {
        var lastLeftContext = ""
        var resetCount = 0
        var lastAltCh = 0
        var lastAltRatio = 0f
        private var buf = ""

        override fun keyWithTouch(kind: Int, ch: Int, altCh: Int, altRatio: Float): EngineOutput {
            lastAltCh = altCh
            lastAltRatio = altRatio
            return key(kind, ch)
        }

        override fun key(kind: Int, ch: Int): EngineOutput = when (kind) {
            KeyKind.CHAR -> {
                buf += ch.toChar()
                val cands = when (buf) { "ix" -> arrayOf("我", "義"); "ao" -> arrayOf("早", "草"); else -> arrayOf(buf) }
                EngineOutput(commit = "", preedit = buf, candidates = cands, handled = true)
            }
            KeyKind.SPACE -> {
                val word = when (buf) { "ix" -> "我"; "ao" -> "早"; else -> buf }
                buf = ""
                EngineOutput(commit = word, preedit = "", candidates = emptyArray(), handled = true)
            }
            KeyKind.BACKSPACE -> {
                if (buf.isNotEmpty()) buf = buf.dropLast(1)
                EngineOutput(commit = "", preedit = buf, candidates = if (buf.isEmpty()) emptyArray() else arrayOf(buf), handled = true)
            }
            KeyKind.ENTER -> {
                val raw = buf
                buf = ""
                EngineOutput(commit = raw, preedit = "", candidates = emptyArray(), handled = true)
            }
            else -> EngineOutput("", buf, emptyArray(), false)
        }

        override fun pick(idx: Int): EngineOutput? {
            val cands = when (buf) { "ix" -> listOf("我", "義"); "ao" -> listOf("早", "草"); else -> return null }
            val chosen = cands.getOrNull(idx) ?: return null
            buf = ""
            return EngineOutput(commit = chosen, preedit = "", candidates = emptyArray(), handled = true)
        }

        override fun setLeftContext(text: String) { lastLeftContext = text }
        override fun reset() { buf = ""; resetCount++ }
        override fun close() {}
    }

    @Test
    fun unimportedTableShowsBannerAndFallsBackToDirectEnglish() {
        val host = FakeHost()
        val ctrl = ImeController(host)
        ctrl.setTableStatus(imported = false, engine = null)

        assertTrue(host.lastState.showImportBanner)
        ctrl.onImportBannerClick()
        assertEquals(1, host.openedSettings)

        ctrl.onKeyAction(KeyAction.CharKey('a'))
        ctrl.onKeyAction(KeyAction.Space)
        assertEquals(listOf("a", " "), host.committed)
    }

    @Test
    fun boshiamyCompositionSpacePickAndLeftContextWork() {
        val host = FakeHost()
        val eng = FakeEngine()
        val ctrl = ImeController(host)
        ctrl.setTableStatus(imported = true, engine = eng)

        assertFalse(host.lastState.showImportBanner)
        ctrl.onKeyAction(KeyAction.CharKey('i'))
        assertEquals("你好", eng.lastLeftContext)
        ctrl.onKeyAction(KeyAction.CharKey('x'))
        assertEquals("ix", host.composing)
        assertEquals(listOf("我", "義"), host.lastState.candidates)

        ctrl.onCandidateClick(1)
        assertEquals(listOf("義"), host.committed)
        assertEquals("", host.composing)

        ctrl.onKeyAction(KeyAction.CharKey('i'))
        ctrl.onKeyAction(KeyAction.CharKey('x'))
        ctrl.onKeyAction(KeyAction.Space)
        assertEquals(listOf("義", "我"), host.committed)
    }

    @Test
    fun symbolsGlobeAndBackspaceBehaveAsExpected() {
        val host = FakeHost()
        val eng = FakeEngine()
        val ctrl = ImeController(host)
        ctrl.setTableStatus(imported = true, engine = eng)

        ctrl.onKeyAction(KeyAction.Backspace)
        assertEquals(1, host.deletes)

        ctrl.onKeyAction(KeyAction.ToggleMode)
        assertEquals(KeyboardMode.SYMBOLS, host.lastState.mode)
        ctrl.onKeyAction(KeyAction.CharKey('7'))
        assertEquals(listOf("7"), host.committed)

        ctrl.onGlobeShortTap()
        ctrl.onGlobeLongPress()
        assertEquals(1, host.switchedIme)
        assertEquals(1, host.showedPicker)
    }

    @Test
    fun directCharBypassesBoshiamyAndClearsPreedit() {
        val host = FakeHost()
        val eng = FakeEngine()
        val ctrl = ImeController(host)
        ctrl.setTableStatus(imported = true, engine = eng)

        ctrl.onKeyAction(KeyAction.CharKey('i'))
        assertEquals("i", host.composing)

        ctrl.onKeyAction(KeyAction.DirectChar('1'))
        ctrl.onKeyAction(KeyAction.DirectChar('，'))
        assertEquals(listOf("1", "，"), host.committed)
        assertEquals("", host.composing)
        assertTrue(eng.resetCount >= 1)
    }

    @Test
    fun emptyLeftContextClearsEngineContext() {
        val host = FakeHost()
        val eng = FakeEngine()
        val ctrl = ImeController(host)
        ctrl.setTableStatus(imported = true, engine = eng)

        ctrl.onKeyAction(KeyAction.CharKey('i'))
        assertEquals("你好", eng.lastLeftContext)
        ctrl.onReset()

        host.leftContext = ""
        ctrl.onKeyAction(KeyAction.CharKey('i'))
        assertEquals("", eng.lastLeftContext)
    }

    @Test
    fun charKeyWithTouchAmbiguityForwardsToKeyWithTouch() {
        val host = FakeHost()
        val engine = FakeEngine()
        val controller = ImeController(host)
        controller.setTableStatus(imported = true, engine = engine)

        controller.onKeyAction(KeyAction.CharKey('o', altCh = 'i', altRatio = 0.88f))
        assertEquals('i'.code, engine.lastAltCh)
        assertEquals(0.88f, engine.lastAltRatio)
    }

    @Test
    fun hardwareKeyboardComposesPicksByDigitAndPassesShortcutsThrough() {
        val host = FakeHost()
        val eng = FakeEngine()
        val ctrl = ImeController(host)
        ctrl.setTableStatus(imported = true, engine = eng)

        // Ctrl+C must NOT be intercepted
        assertFalse(ctrl.onHardwareKeyDown(keyCode = 31, unicodeChar = 'c'.code, isShiftPressed = false, hasCtrlAltMeta = true))
        // Shift+A (uppercase) when not composing must NOT be intercepted
        assertFalse(ctrl.onHardwareKeyDown(keyCode = 29, unicodeChar = 'A'.code, isShiftPressed = true, hasCtrlAltMeta = false))

        // Lowercase 'i' + 'x' -> composing "ix", candidates ["我", "義"]
        assertTrue(ctrl.onHardwareKeyDown(keyCode = 37, unicodeChar = 'i'.code, isShiftPressed = false, hasCtrlAltMeta = false))
        assertTrue(ctrl.onHardwareKeyDown(keyCode = 52, unicodeChar = 'x'.code, isShiftPressed = false, hasCtrlAltMeta = false))
        assertEquals("ix", host.lastState.preedit)
        assertEquals(listOf("我", "義"), host.lastState.candidates)

        // Digit '2' picks second candidate "義"
        assertTrue(ctrl.onHardwareKeyDown(keyCode = 9, unicodeChar = '2'.code, isShiftPressed = false, hasCtrlAltMeta = false))
        assertEquals(listOf("義"), host.committed)
        assertEquals("", host.lastState.preedit)

        // Compose 'i', then ESC cancels composition
        assertTrue(ctrl.onHardwareKeyDown(keyCode = 37, unicodeChar = 'i'.code, isShiftPressed = false, hasCtrlAltMeta = false))
        assertEquals("i", host.lastState.preedit)
        assertTrue(ctrl.onHardwareKeyDown(keyCode = HardwareKeyCodes.KEYCODE_ESCAPE, unicodeChar = 0, isShiftPressed = false, hasCtrlAltMeta = false))
        assertEquals("", host.lastState.preedit)
    }

    @Test
    fun committingCharShowsPhrasePredictionsAndClickingCommitsCompletionOnly() {
        val host = FakeHost()
        val eng = FakeEngine()
        val predictor = PhrasePredictor(userPhrases = listOf("早起鳥"))
        val ctrl = ImeController(host, predictor)
        ctrl.setTableStatus(imported = true, engine = eng)

        // Type 'ao' + Space -> commits "早"
        ctrl.onKeyAction(KeyAction.CharKey('a'))
        ctrl.onKeyAction(KeyAction.CharKey('o'))
        ctrl.onKeyAction(KeyAction.Space)

        assertEquals(listOf("早"), host.committed)
        assertTrue(host.lastState.isPrediction)
        assertEquals("早起鳥", host.lastState.candidates.first())
        assertTrue(host.lastState.candidates.contains("早安"))
        assertTrue(host.lastState.candidates.contains("早餐"))
        assertTrue(host.lastState.candidates.contains("早點"))

        // Clicking "早安" commits only "安"
        val idxAn = host.lastState.candidates.indexOf("早安")
        ctrl.onCandidateClick(idxAn)
        assertEquals(listOf("早", "安"), host.committed)
    }

    @Test
    fun simplifiedToggleConvertsCandidatesAndCommittedText() {
        val host = FakeHost()
        val eng = FakeEngine()
        val ctrl = ImeController(host)
        ctrl.setTableStatus(imported = true, engine = eng)

        assertTrue(ctrl.onToggleSimplified())
        assertTrue(host.lastState.simplified)

        ctrl.onKeyAction(KeyAction.CharKey('i'))
        ctrl.onKeyAction(KeyAction.CharKey('x'))
        assertEquals(listOf("我", "义"), host.lastState.candidates)

        ctrl.onCandidateClick(1)
        assertEquals(listOf("义"), host.committed)
    }

    @Test
    fun pasteClearsPreeditAndDelegatesToHost() {
        val host = FakeHost()
        val eng = FakeEngine()
        val ctrl = ImeController(host)
        ctrl.setTableStatus(imported = true, engine = eng)

        ctrl.onKeyAction(KeyAction.CharKey('i'))
        assertEquals("i", host.lastState.preedit)

        ctrl.onPasteClick()
        assertEquals("", host.lastState.preedit)
        assertEquals(1, host.pastes)
    }

    @Test
    fun englishModeCommitsDirectlyOnSoftAndPassesThroughOnHardwareKeyboard() {
        val host = FakeHost()
        val eng = FakeEngine()
        val ctrl = ImeController(host)
        ctrl.setTableStatus(imported = true, engine = eng)

        // Start composing in Chinese mode, then toggle to English mode -> clears preedit
        ctrl.onKeyAction(KeyAction.CharKey('i'))
        assertEquals("i", host.lastState.preedit)
        assertTrue(ctrl.onToggleEnglishMode())
        assertTrue(host.lastState.englishMode)
        assertEquals("", host.lastState.preedit)

        // Soft keyboard types letters and punctuation directly without Boshiamy composition
        ctrl.onKeyAction(KeyAction.CharKey('a'))
        ctrl.onKeyAction(KeyAction.CharKey('o'))
        ctrl.onKeyAction(KeyAction.CharKey(','))
        assertEquals(listOf("a", "o", ","), host.committed)
        assertEquals("", host.lastState.preedit)
        assertFalse(host.lastState.isPrediction)

        // Hardware keyboard passes lowercase letters through in English mode
        assertFalse(ctrl.onHardwareKeyDown(keyCode = 37, unicodeChar = 'i'.code, isShiftPressed = false, hasCtrlAltMeta = false))

        // Shift+Space toggles back to Chinese mode
        assertTrue(ctrl.onHardwareKeyDown(keyCode = HardwareKeyCodes.KEYCODE_SPACE, unicodeChar = ' '.code, isShiftPressed = true, hasCtrlAltMeta = false))
        assertFalse(host.lastState.englishMode)

        // Back in Chinese mode: hardware lowercase 'i' composes again
        assertTrue(ctrl.onHardwareKeyDown(keyCode = 37, unicodeChar = 'i'.code, isShiftPressed = false, hasCtrlAltMeta = false))
        assertEquals("i", host.lastState.preedit)

        // Ctrl+Space also toggles to English mode
        assertTrue(ctrl.onHardwareKeyDown(keyCode = HardwareKeyCodes.KEYCODE_SPACE, unicodeChar = ' '.code, isShiftPressed = false, hasCtrlAltMeta = true, isCtrlPressed = true))
        assertTrue(host.lastState.englishMode)
        assertEquals("", host.lastState.preedit)
    }
}
