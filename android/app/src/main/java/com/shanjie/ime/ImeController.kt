package com.shanjie.ime

data class UiState(
    val tableImported: Boolean = false,
    val engineReady: Boolean = false,
    val mode: KeyboardMode = KeyboardMode.ALPHA,
    val shifted: Boolean = false,
    val preedit: String = "",
    val candidates: List<String> = emptyList(),
    val isPrediction: Boolean = false,
    val simplified: Boolean = false,
    val englishMode: Boolean = false,
    val voiceListening: Boolean = false,
    val voiceNotice: String = "",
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
    fun pasteFromClipboard() {}
    fun startVoiceInput() {}
    fun onUiStateChanged(state: UiState)
}

object HardwareKeyCodes {
    const val KEYCODE_ENTER = 66
    const val KEYCODE_NUMPAD_ENTER = 160
    const val KEYCODE_SPACE = 62
    const val KEYCODE_DEL = 67
    const val KEYCODE_ESCAPE = 111
}

class ImeController(
    private val host: ImeHost,
    private val phrasePredictor: PhrasePredictor = PhrasePredictor(),
) {
    private var engine: ImeEngine? = null
    private var state = UiState()
    private var rawCandidates: List<String> = emptyList()
    private var activeSuggestions: List<PhraseSuggestion> = emptyList()
    private var lastCommittedContext: String = ""

    fun currentState(): UiState = state

    fun setSimplified(enabled: Boolean) {
        if (state.simplified == enabled) return
        val renderedCands = if (state.isPrediction) {
            activeSuggestions.map { formatOutput(it.display, enabled) }
        } else {
            rawCandidates.map { formatOutput(it, enabled) }
        }
        updateState(state.copy(simplified = enabled, candidates = renderedCands))
    }

    fun onToggleSimplified(): Boolean {
        val next = !state.simplified
        setSimplified(next)
        return next
    }

    fun setEnglishMode(enabled: Boolean) {
        if (state.englishMode == enabled) return
        resetComposition()
        updateState(state.copy(englishMode = enabled, shifted = false))
    }

    fun onToggleEnglishMode(): Boolean {
        val next = !state.englishMode
        setEnglishMode(next)
        return next
    }

    fun onPasteClick() {
        resetComposition()
        host.pasteFromClipboard()
    }

    fun onVoiceClick() {
        resetComposition()
        host.startVoiceInput()
    }

    fun setVoiceListening(listening: Boolean) {
        if (state.voiceListening == listening) return
        updateState(state.copy(voiceListening = listening))
    }

    fun setVoiceNotice(message: String) {
        if (state.voiceNotice == message) return
        updateState(state.copy(voiceNotice = message))
    }

    fun onVoiceResult(rawText: String) {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return
        resetComposition()
        val output = formatOutput(cleaned, state.simplified)
        host.commitText(output)
        lastCommittedContext = (lastCommittedContext + cleaned).takeLast(8)
        showPredictionsFor(lastCommittedContext)
    }

    fun onVoiceCommittedExternally(rawText: String) {
        val cleaned = rawText.trim()
        if (cleaned.isEmpty()) return
        resetComposition()
        lastCommittedContext = (lastCommittedContext + cleaned).takeLast(8)
        showPredictionsFor(lastCommittedContext)
    }

    fun setTableStatus(imported: Boolean, engine: ImeEngine?) {
        this.engine = if (imported) engine else null
        rawCandidates = emptyList()
        activeSuggestions = emptyList()
        lastCommittedContext = ""
        updateState(
            state.copy(
                tableImported = imported,
                engineReady = imported && engine != null,
                preedit = "",
                candidates = emptyList(),
                isPrediction = false,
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
        if (state.isPrediction) {
            val suggestion = activeSuggestions.getOrNull(index) ?: return
            val toCommit = formatOutput(suggestion.completion, state.simplified)
            host.commitText(toCommit)
            lastCommittedContext = (lastCommittedContext + suggestion.completion).takeLast(8)
            showPredictionsFor(lastCommittedContext)
            return
        }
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

    /**
     * Handle physical / Bluetooth keyboard key-down events.
     * Returns true if the IME consumed the key, false to let Android handle it normally.
     */
    fun onHardwareKeyDown(
        keyCode: Int,
        unicodeChar: Int,
        isShiftPressed: Boolean,
        hasCtrlAltMeta: Boolean,
        isCtrlPressed: Boolean = false,
    ): Boolean {
        val hasAltOrMeta = hasCtrlAltMeta && !isCtrlPressed
        if (keyCode == HardwareKeyCodes.KEYCODE_SPACE && !hasAltOrMeta && (isShiftPressed || isCtrlPressed)) {
            onToggleEnglishMode()
            return true
        }
        if (hasCtrlAltMeta) return false
        if (state.englishMode) return false
        val eng = engine
        if (eng == null || !state.tableImported) return false

        val composing = state.preedit.isNotEmpty()
        if (composing) {
            when (keyCode) {
                HardwareKeyCodes.KEYCODE_SPACE -> {
                    handleSpace()
                    return true
                }
                HardwareKeyCodes.KEYCODE_DEL -> {
                    handleBackspace()
                    return true
                }
                HardwareKeyCodes.KEYCODE_ENTER, HardwareKeyCodes.KEYCODE_NUMPAD_ENTER -> {
                    handleEnter()
                    return true
                }
                HardwareKeyCodes.KEYCODE_ESCAPE -> {
                    resetComposition()
                    return true
                }
            }
            val ch = unicodeChar.toChar()
            if (!isShiftPressed && ch in '1'..'9') {
                val idx = ch - '1'
                if (idx < state.candidates.size) {
                    onCandidateClick(idx)
                    return true
                }
            }
            if (!isShiftPressed && unicodeChar > 0 && isLiuRootChar(ch)) {
                handleBoshiamyChar(eng, ch)
                return true
            }
            if (unicodeChar > 0 && !ch.isISOControl()) {
                handleDirectChar(ch)
                return true
            }
            return false
        }

        // Not composing: intercept Boshiamy root keys (lowercase a-z and root punctuation without Shift).
        val ch = unicodeChar.toChar()
        if (!isShiftPressed && unicodeChar > 0 && isLiuRootChar(ch)) {
            handleBoshiamyChar(eng, ch)
            return true
        }

        // Any other hardware key (digits, uppercase, space, enter, backspace, arrows) clears prediction bar
        // and falls through to native Android handling.
        if (state.isPrediction) {
            clearPredictions()
        }
        return false
    }

    fun onReset() {
        resetComposition()
    }

    private fun isLiuRootChar(ch: Char): Boolean =
        ch in 'a'..'z' || ch == ',' || ch == '.' || ch == '\'' || ch == '[' || ch == ']'

    private fun handleDirectChar(ch: Char) {
        if (state.preedit.isNotEmpty() || state.isPrediction) {
            resetComposition()
        }
        host.commitText(ch.toString())
        if (state.shifted) {
            updateState(state.copy(shifted = false))
        }
    }

    private fun handleChar(ch: Char, altCh: Char? = null, altRatio: Float = 0f) {
        val eng = engine
        val useBoshiamy = eng != null &&
            state.tableImported &&
            state.mode == KeyboardMode.ALPHA &&
            !state.shifted &&
            !state.englishMode
        if (!useBoshiamy) {
            handleDirectChar(ch)
            return
        }
        handleBoshiamyChar(eng!!, ch, altCh, altRatio)
    }

    private fun handleBoshiamyChar(
        eng: ImeEngine,
        ch: Char,
        altCh: Char? = null,
        altRatio: Float = 0f,
    ) {
        if (state.preedit.isEmpty()) {
            eng.setLeftContext(host.getLeftContext(16))
        }
        val out = if (altCh != null && altRatio > 0f) {
            eng.keyWithTouch(KeyKind.CHAR, ch.code, altCh.code, altRatio)
        } else {
            eng.key(KeyKind.CHAR, ch.code)
        }
        if (out == null || !out.handled) {
            if (state.isPrediction) clearPredictions()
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
        if (state.isPrediction) clearPredictions()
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
        if (state.isPrediction) clearPredictions()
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
        if (state.isPrediction) clearPredictions()
        host.sendEnter()
    }

    private fun applyEngineOutput(out: EngineOutput) {
        if (out.commit.isNotEmpty()) {
            host.commitText(formatOutput(out.commit, state.simplified))
        }
        host.setComposingText(out.preedit)

        if (out.commit.isNotEmpty() && out.preedit.isEmpty() && out.candidates.isEmpty()) {
            rawCandidates = emptyList()
            lastCommittedContext = (lastCommittedContext + out.commit).takeLast(8)
            val predictions = phrasePredictor.predict(lastCommittedContext)
            if (predictions.isNotEmpty()) {
                activeSuggestions = predictions
                updateState(
                    state.copy(
                        preedit = "",
                        candidates = predictions.map { formatOutput(it.display, state.simplified) },
                        isPrediction = true,
                    ),
                )
                return
            }
        }

        activeSuggestions = emptyList()
        rawCandidates = out.candidates.toList()
        updateState(
            state.copy(
                preedit = out.preedit,
                candidates = rawCandidates.map { formatOutput(it, state.simplified) },
                isPrediction = false,
            ),
        )
    }

    private fun showPredictionsFor(contextText: String) {
        val predictions = phrasePredictor.predict(contextText)
        rawCandidates = emptyList()
        activeSuggestions = predictions
        updateState(
            state.copy(
                preedit = "",
                candidates = predictions.map { formatOutput(it.display, state.simplified) },
                isPrediction = predictions.isNotEmpty(),
            ),
        )
    }

    private fun clearPredictions() {
        activeSuggestions = emptyList()
        lastCommittedContext = ""
        updateState(state.copy(candidates = emptyList(), isPrediction = false))
    }

    private fun resetComposition() {
        engine?.reset()
        rawCandidates = emptyList()
        activeSuggestions = emptyList()
        lastCommittedContext = ""
        if (state.preedit.isNotEmpty() || state.candidates.isNotEmpty() || state.isPrediction) {
            host.setComposingText("")
            updateState(state.copy(preedit = "", candidates = emptyList(), isPrediction = false))
        }
    }

    private fun formatOutput(text: String, simplified: Boolean): String =
        if (simplified) TraditionalToSimplified.convert(text) else text

    private fun updateState(next: UiState) {
        state = next
        host.onUiStateChanged(next)
    }
}
