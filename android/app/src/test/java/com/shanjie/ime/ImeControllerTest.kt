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
        var leftContext = "你好"
        var lastState = UiState()

        override fun commitText(text: String) { committed.add(text) }
        override fun setComposingText(text: String) { composing = text }
        override fun deleteSurroundingChar() { deletes++ }
        override fun sendEnter() { enters++ }
        override fun switchToNextIme() { switchedIme++ }
        override fun showImePicker() { showedPicker++ }
        override fun openImportSettings() { openedSettings++ }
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
                val cands = if (buf == "ix") arrayOf("我", "義") else arrayOf(buf)
                EngineOutput(commit = "", preedit = buf, candidates = cands, handled = true)
            }
            KeyKind.SPACE -> {
                val word = if (buf == "ix") "我" else buf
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
            val cands = if (buf == "ix") listOf("我", "義") else return null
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
}
