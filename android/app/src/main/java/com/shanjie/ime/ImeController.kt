package com.shanjie.ime

data class UiState(
    val tableImported: Boolean = false,
    val engineReady: Boolean = false,
    val mode: KeyboardMode = KeyboardMode.ALPHA,
    val shifted: Boolean = false,
    val preedit: String = "",
    val candidates: List<String> = emptyList(),
) {
    val showImportBanner: Boolean get() = !tableImported
}

interface ImeHost {
    fun commitText(text: String)
    fun setComposingText(text: String)
    fun deleteSurroundingChar()
    fun sendEnter()
    fun switchToNextIme()
    fun showImePicker()
    fun openImportSettings()
    fun getLeftContext(maxChars: Int): String
    fun onUiStateChanged(state: UiState)
}

class ImeController(private val host: ImeHost) {
    private var engine: ImeEngine? = null
    private var state = UiState()

    fun currentState(): UiState = state

    fun setTableStatus(imported: Boolean, engine: ImeEngine?) {
        this.engine = if (imported) engine else null
        updateState(
            state.copy(
                tableImported = imported,
                engineReady = imported && engine != null,
                preedit = "",
                candidates = emptyList(),
            ),
        )
    }

    fun onImportBannerClick() {
        host.openImportSettings()
    }

    fun onGlobeShortTap() {
        resetComposition()
        host.switchToNextIme()
    }

    fun onGlobeLongPress() {
        host.showImePicker()
    }

    fun onCandidateClick(index: Int) {
        val eng = engine ?: return
        if (index < 0 || index >= state.candidates.size) return
        val out = eng.pick(index) ?: return
        applyEngineOutput(out)
    }

    fun onKeyAction(action: KeyAction) {
        when (action) {
            KeyAction.ToggleMode -> {
                val nextMode = if (state.mode == KeyboardMode.ALPHA) KeyboardMode.SYMBOLS else KeyboardMode.ALPHA
                updateState(state.copy(mode = nextMode, shifted = false))
            }
            KeyAction.Shift -> {
                if (state.mode == KeyboardMode.ALPHA) {
                    updateState(state.copy(shifted = !state.shifted))
                }
            }
            KeyAction.Globe -> onGlobeShortTap()
            KeyAction.Backspace -> handleBackspace()
            KeyAction.Space -> handleSpace()
            KeyAction.Enter -> handleEnter()
            is KeyAction.DirectChar -> handleDirectChar(action.ch)
            is KeyAction.CharKey -> handleChar(action.ch, action.altCh, action.altRatio)
        }
    }

    fun onReset() {
        resetComposition()
    }

    private fun handleDirectChar(ch: Char) {
        if (state.preedit.isNotEmpty()) {
            resetComposition()
        }
        host.commitText(ch.toString())
        if (state.shifted) {
            updateState(state.copy(shifted = false))
        }
    }

    private fun handleChar(ch: Char, altCh: Char? = null, altRatio: Float = 0f) {
        val eng = engine
        val useBoshiamy = eng != null && state.tableImported && state.mode == KeyboardMode.ALPHA && !state.shifted
        if (!useBoshiamy) {
            handleDirectChar(ch)
            return
        }

        if (state.preedit.isEmpty()) {
            eng!!.setLeftContext(host.getLeftContext(16))
        }
        val out = if (altCh != null && altRatio > 0f) {
            eng!!.keyWithTouch(KeyKind.CHAR, ch.code, altCh.code, altRatio)
        } else {
            eng!!.key(KeyKind.CHAR, ch.code)
        }
        if (out == null || !out.handled) {
            host.commitText(ch.toString())
        } else {
            applyEngineOutput(out)
        }
    }

    private fun handleSpace() {
        val eng = engine
        if (eng != null && state.preedit.isNotEmpty()) {
            val out = eng.key(KeyKind.SPACE, 0)
            if (out != null && out.handled) {
                applyEngineOutput(out)
                return
            }
        }
        host.commitText(" ")
    }

    private fun handleBackspace() {
        val eng = engine
        if (eng != null && state.preedit.isNotEmpty()) {
            val out = eng.key(KeyKind.BACKSPACE, 0)
            if (out != null && out.handled) {
                applyEngineOutput(out)
                return
            }
        }
        host.deleteSurroundingChar()
    }

    private fun handleEnter() {
        val eng = engine
        if (eng != null && state.preedit.isNotEmpty()) {
            val out = eng.key(KeyKind.ENTER, 0)
            if (out != null && out.handled) {
                applyEngineOutput(out)
                return
            }
        }
        host.sendEnter()
    }

    private fun applyEngineOutput(out: EngineOutput) {
        if (out.commit.isNotEmpty()) {
            host.commitText(out.commit)
        }
        host.setComposingText(out.preedit)
        updateState(
            state.copy(
                preedit = out.preedit,
                candidates = out.candidates.toList(),
            ),
        )
    }

    private fun resetComposition() {
        engine?.reset()
        if (state.preedit.isNotEmpty() || state.candidates.isNotEmpty()) {
            host.setComposingText("")
            updateState(state.copy(preedit = "", candidates = emptyList()))
        }
    }

    private fun updateState(next: UiState) {
        state = next
        host.onUiStateChanged(next)
    }
}
