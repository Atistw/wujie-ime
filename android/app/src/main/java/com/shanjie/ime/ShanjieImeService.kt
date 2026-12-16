package com.shanjie.ime

import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.KeyEvent
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.LinearLayout
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

class ShanjieImeService : InputMethodService(), ImeHost {
    companion object {
        private const val TAG = "ShanjieIme"
        const val BUNDLE_VERSION = "and-002-v1"
        const val ACTION_OPEN_IMPORT_SETTINGS = "io.github.atistw.wujie.ime.ACTION_IMPORT_LIU"
        const val PREFS_NAME = "shanjie_ime_prefs"
        private const val PREF_SIMPLIFIED = "simplified_output"
        const val PREF_VOICE_USE_INTENT = "voice_use_system_intent"
        const val DEFAULT_VOICE_USE_INTENT = true
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val initExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "shanjie-ime-init").apply { isDaemon = true }
    }

    private lateinit var controller: ImeController
    private lateinit var tableStore: LiuTableStore
    private lateinit var userPhraseStore: UserPhraseStore
    private lateinit var phrasePredictor: PhrasePredictor
    private lateinit var voiceInputManager: VoiceInputManager
    private lateinit var telemetryLogger: TouchTelemetryLogger
    private lateinit var calibrationStore: TouchCalibrationStore
    private val preeditAltRatios = ArrayDeque<Float>()
    private var activeCommitCapture: StringBuilder? = null
    private var rootContainer: LinearLayout? = null
    private var candidateBar: CandidateBarView? = null
    private var hardwareCandidateBar: CandidateBarView? = null
    private var keyboardView: KeyboardCanvasView? = null
    private var nativeEngine: NativeImeEngine? = null
    private var loadedTableStamp: TableStamp? = null
    private var loadedPhraseStamp: TableStamp? = null
    private val handledHardwareKeys = HashSet<Int>()
    private var hardwareInputActive: Boolean = false
    private var forceSoftKeyboard: Boolean = false
    private var inputSessionActive: Boolean = false
    private var clearVoiceNoticeRunnable: Runnable? = null
    private val pendingVoiceDeliveryRunnables = mutableListOf<Runnable>()
    private var lastInsetLeft: Int = 0
    private var lastInsetRight: Int = 0
    private var lastInsetBottom: Int = 0
    @Volatile private var lexiconLoaded = false
    @Volatile private var loadingEngine = false
    @Volatile private var destroyed = false

    override fun onCreate() {
        super.onCreate()
        tableStore = LiuTableStore(filesDir)
        userPhraseStore = UserPhraseStore(filesDir)
        phrasePredictor = PhrasePredictor(userPhrases = userPhraseStore.loadPhrases())
        loadedPhraseStamp = userPhraseStore.stamp()
        telemetryLogger = TouchTelemetryLogger(this)
        calibrationStore = TouchCalibrationStore(this)
        controller = ImeController(this, phrasePredictor)
        voiceInputManager = VoiceInputManager(
            context = this,
            onListeningChanged = { active ->
                mainHandler.post {
                    if (!destroyed) controller.setVoiceListening(active)
                }
            },
            onTextRecognized = { text ->
                mainHandler.post {
                    if (!destroyed) controller.onVoiceResult(text)
                }
            },
            onSwitchVoiceIme = { imeId, subtypeHash -> switchToVoiceIme(imeId, subtypeHash) },
            onStatusMessage = { msg -> showVoiceNotice(msg) },
        )
        VoiceResultBus.onProxyFinished = {
            schedulePendingVoiceDelivery()
        }
        val savedSimplified = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
            .getBoolean(PREF_SIMPLIFIED, false)
        controller.setSimplified(savedSimplified)
        syncEngineWithTable()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onEvaluateInputViewShown(): Boolean {
        super.onEvaluateInputViewShown()
        // Always allow showing the InputView so Bluetooth / physical keyboards reliably display
        // the compact candidate bar (CandidateBarView) even on OEM ROMs (e.g. Lenovo ZUI)
        // that suppress standalone CandidatesView windows.
        return true
    }

    private fun isPhysicalKeyboardAttached(): Boolean {
        val cfg = resources.configuration
        return cfg.keyboard != Configuration.KEYBOARD_NOKEYS &&
            cfg.hardKeyboardHidden == Configuration.HARDKEYBOARDHIDDEN_NO
    }

    private fun isCompactHardwareMode(): Boolean =
        (hardwareInputActive || isPhysicalKeyboardAttached()) && !forceSoftKeyboard

    private fun updateKeyboardVisibility() {
        val compact = isCompactHardwareMode()
        keyboardView?.visibility = if (compact) View.GONE else View.VISIBLE
        candidateBar?.setCompactHardwareMode(compact)
        applyContainerPadding()
        rootContainer?.requestLayout()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        updateKeyboardVisibility()
        candidateBar?.refreshOrientation()
        hardwareCandidateBar?.refreshOrientation()
        keyboardView?.refreshOrientation()
        refreshTouchCalibration()
        rootContainer?.requestLayout()
    }

    private fun refreshTouchCalibration() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        keyboardView?.updateCalibration(calibrationStore.load(landscape))
    }

    private fun updateHitboxDamping() {
        val maxAlt = preeditAltRatios.maxOrNull() ?: 0f
        keyboardView?.updateHitboxScale(KeyboardLayout.hitboxScaleForPrefixAmbiguity(maxAlt))
    }

    private fun extraBottomBufferPx(): Int {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val dm = resources.displayMetrics
        val screenHeightDp = dm.heightPixels / dm.density.coerceAtLeast(1f)
        val dims = KeyboardLayout.computeDimensions(landscape, screenHeightDp)
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dims.extraBottomBufferDp,
            dm,
        ).toInt()
    }

    private fun dpPx(dp: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        dp,
        resources.displayMetrics,
    ).toInt()

    private fun applyContainerPadding() {
        val extraBottom = if (isCompactHardwareMode()) dpPx(8f) else extraBottomBufferPx()
        rootContainer?.setPadding(
            lastInsetLeft,
            0,
            lastInsetRight,
            lastInsetBottom + extraBottom,
        )
    }

    private fun buildCandidateBar(): CandidateBarView = CandidateBarView(this).apply {
        onCandidateClick = { idx ->
            val before = controller.currentState()
            val ctxBefore = getLeftContext(4)
            val capture = StringBuilder()
            activeCommitCapture = capture
            try {
                controller.onCandidateClick(idx)
            } finally {
                activeCommitCapture = null
            }
            telemetryLogger.logCandidatePick(
                index = idx,
                isPrediction = before.isPrediction,
                preBefore = before.preedit,
                committed = capture.toString(),
                candidatesBefore = before.candidates,
                leftContext = ctxBefore,
            )
        }
        onImportBannerClick = { controller.onImportBannerClick() }
        onToggleEnglishMode = { controller.onToggleEnglishMode() }
        onToggleSimplified = {
            val enabled = controller.onToggleSimplified()
            getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_SIMPLIFIED, enabled)
                .apply()
        }
        onPasteClick = { controller.onPasteClick() }
        onVoiceClick = { controller.onVoiceClick() }
        onToggleSoftKeyboard = {
            forceSoftKeyboard = true
            hardwareInputActive = false
            updateKeyboardVisibility()
        }
    }

    override fun onCreateInputView(): View {
        val bar = buildCandidateBar()
        val kb = KeyboardCanvasView(this).apply {
            onTouchAction = { action, snap ->
                hardwareInputActive = false
                val before = controller.currentState()
                val ctxBefore = getLeftContext(4)
                val capture = StringBuilder()
                activeCommitCapture = capture
                try {
                    controller.onKeyAction(action)
                } finally {
                    activeCommitCapture = null
                }
                val after = controller.currentState()
                if (after.preedit.isEmpty()) {
                    preeditAltRatios.clear()
                } else if (action is KeyAction.CharKey && after.preedit.length > before.preedit.length) {
                    preeditAltRatios.addLast(action.altRatio)
                } else if (action is KeyAction.Backspace && after.preedit.length < before.preedit.length) {
                    if (preeditAltRatios.isNotEmpty()) preeditAltRatios.removeLast()
                }
                while (preeditAltRatios.size > after.preedit.length) {
                    preeditAltRatios.removeFirst()
                }
                updateHitboxDamping()
                val hit = snap.hit
                val geoKey = hit?.geoKey
                val primKey = hit?.key
                val actName = when {
                    snap.swipeDir == SwipeDirection.UP -> "swipe_up"
                    snap.swipeDir == SwipeDirection.DOWN -> "swipe_down"
                    action is KeyAction.CharKey -> "char"
                    action is KeyAction.DirectChar -> "direct"
                    action is KeyAction.Space -> "space"
                    action is KeyAction.Backspace -> "bs"
                    action is KeyAction.Enter -> "enter"
                    action is KeyAction.Shift -> "shift"
                    action is KeyAction.ToggleMode -> "mode"
                    action is KeyAction.Globe -> "globe"
                    else -> "other"
                }
                val keyW = if (geoKey != null) (geoKey.right - geoKey.left).toInt() else 0
                val keyH = if (geoKey != null) (geoKey.bottom - geoKey.top).toInt() else 0
                telemetryLogger.logTap(
                    TouchTapEvent(
                        ts = System.currentTimeMillis(),
                        action = actName,
                        geoLabel = geoKey?.label ?: "",
                        hitLabel = primKey?.label ?: "",
                        hitboxShifted = hit?.hitboxShifted ?: false,
                        dxNorm = hit?.dxNorm ?: 0f,
                        dyNorm = hit?.dyNorm ?: 0f,
                        downX = snap.downX.toInt(),
                        downY = snap.downY.toInt(),
                        upX = snap.upX.toInt(),
                        upY = snap.upY.toInt(),
                        keyW = keyW,
                        keyH = keyH,
                        altChar = hit?.altChar,
                        altRatio = hit?.altRatio ?: 0f,
                        nearestAltChar = hit?.nearestAltChar,
                        nearestAltRatio = hit?.nearestAltRatio ?: 0f,
                        geoWeight = hit?.geoWeight ?: 0f,
                        primaryWeight = hit?.primaryWeight ?: 0f,
                        preBefore = before.preedit,
                        preAfter = after.preedit,
                        candidates = after.candidates,
                        isPrediction = after.isPrediction,
                        committed = capture.toString(),
                        leftContext = ctxBefore,
                    ),
                )
            }
            onPointerOverlap = { activeLbl, secondLbl, px, py ->
                telemetryLogger.logMultiTouch(
                    activeKey = activeLbl,
                    secondKey = secondLbl,
                    x = px.toInt(),
                    y = py.toInt(),
                    preedit = controller.currentState().preedit,
                )
            }
            onGlobeLongPress = { controller.onGlobeLongPress() }
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#D8DEE9"))
            addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(kb, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            setOnApplyWindowInsetsListener { _, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val sys = insets.getInsets(
                        WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout(),
                    )
                    lastInsetLeft = sys.left
                    lastInsetRight = sys.right
                    lastInsetBottom = sys.bottom
                } else {
                    @Suppress("DEPRECATION")
                    lastInsetLeft = insets.systemWindowInsetLeft
                    @Suppress("DEPRECATION")
                    lastInsetRight = insets.systemWindowInsetRight
                    @Suppress("DEPRECATION")
                    lastInsetBottom = insets.systemWindowInsetBottom
                }
                applyContainerPadding()
                insets
            }
        }
        candidateBar = bar
        keyboardView = kb
        rootContainer = container
        refreshTouchCalibration()
        updateKeyboardVisibility()
        onUiStateChanged(controller.currentState())
        container.post { container.requestApplyInsets() }
        return container
    }

    override fun onCreateCandidatesView(): View {
        val bar = buildCandidateBar()
        hardwareCandidateBar = bar
        bar.render(controller.currentState())
        return bar
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        telemetryLogger.updateInputField(attribute)
        inputSessionActive = true
        handledHardwareKeys.clear()
        hardwareInputActive = isPhysicalKeyboardAttached()
        forceSoftKeyboard = false
        controller.onReset()
        if (!deliverPendingVoiceResult() && VoiceResultBus.peekResult() != null) {
            schedulePendingVoiceDelivery()
        }
        syncUserPhrases()
        syncEngineWithTable()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        telemetryLogger.updateInputField(info)
        inputSessionActive = true
        updateKeyboardVisibility()
        candidateBar?.refreshOrientation()
        hardwareCandidateBar?.refreshOrientation()
        keyboardView?.refreshOrientation()
        refreshTouchCalibration()
        setCandidatesViewShown(false)
        if (!deliverPendingVoiceResult() && VoiceResultBus.peekResult() != null) {
            schedulePendingVoiceDelivery()
        }
        syncUserPhrases()
        syncEngineWithTable()
    }

    override fun onWindowShown() {
        super.onWindowShown()
        deliverPendingVoiceResult()
    }

    override fun onFinishInput() {
        inputSessionActive = false
        handledHardwareKeys.clear()
        hardwareInputActive = false
        controller.onReset()
        setCandidatesViewShown(false)
        super.onFinishInput()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent?): Boolean {
        if (event != null && event.action == KeyEvent.ACTION_DOWN && !event.isSystem) {
            if (!hardwareInputActive && controller.currentState().preedit.isNotEmpty()) {
                currentInputConnection?.setComposingText("", 1)
            }
            val wasCompact = isCompactHardwareMode()
            hardwareInputActive = true
            forceSoftKeyboard = false
            if (!wasCompact) {
                updateKeyboardVisibility()
            }
            val hasModifier = event.isCtrlPressed || event.isAltPressed || event.isMetaPressed
            val consumed = controller.onHardwareKeyDown(
                keyCode = keyCode,
                unicodeChar = event.unicodeChar,
                isShiftPressed = event.isShiftPressed,
                hasCtrlAltMeta = hasModifier,
                isCtrlPressed = event.isCtrlPressed,
            )
            if (consumed) {
                handledHardwareKeys.add(keyCode)
                if (!isInputViewShown) {
                    requestShowSelf(0)
                }
                return true
            }
        }
        return super.onKeyDown(keyCode, event)
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent?): Boolean {
        if (handledHardwareKeys.remove(keyCode)) {
            return true
        }
        return super.onKeyUp(keyCode, event)
    }

    override fun onDestroy() {
        destroyed = true
        cancelPendingVoiceDeliveries()
        VoiceResultBus.onProxyFinished = null
        voiceInputManager.destroy()
        telemetryLogger.close()
        initExecutor.shutdownNow()
        closeEngine()
        super.onDestroy()
    }

    private fun cancelPendingVoiceDeliveries() {
        pendingVoiceDeliveryRunnables.forEach { mainHandler.removeCallbacks(it) }
        pendingVoiceDeliveryRunnables.clear()
    }

    private fun schedulePendingVoiceDelivery() {
        mainHandler.post {
            if (destroyed) return@post
            cancelPendingVoiceDeliveries()
            if (deliverPendingVoiceResult()) return@post
            val delays = longArrayOf(150L, 450L, 900L)
            delays.forEach { delayMs ->
                val r = Runnable {
                    if (!destroyed && deliverPendingVoiceResult()) {
                        cancelPendingVoiceDeliveries()
                    }
                }
                pendingVoiceDeliveryRunnables.add(r)
                mainHandler.postDelayed(r, delayMs)
            }
        }
    }

    private fun deliverPendingVoiceResult(): Boolean {
        if (destroyed || VoiceResultBus.proxyActive || !inputSessionActive) return false
        val pending = VoiceResultBus.peekResult() ?: return false
        val ic = currentInputConnection ?: return false
        val simplified = controller.currentState().simplified
        val output = if (simplified) TraditionalToSimplified.convert(pending) else pending
        val committed = runCatching { ic.commitText(output, 1) }.getOrDefault(false)
        if (!committed) return false
        VoiceResultBus.consumeResult()
        controller.onVoiceCommittedExternally(pending)
        val preview = if (output.length > 16) output.take(16) + "…" else output
        VoiceResultBus.lastDiagnostic = "系統語音視窗已上字：「$preview」"
        showVoiceNotice("語音已上字：$preview")
        return true
    }

    private fun switchToVoiceIme(imeId: String, subtypeHashCode: Int): Boolean {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager ?: return false
        val imi = imm.enabledInputMethodList.firstOrNull { it.id == imeId } ?: return false
        var targetSubtype: android.view.inputmethod.InputMethodSubtype? = null
        for (i in 0 until imi.subtypeCount) {
            val sub = imi.getSubtypeAt(i)
            if (sub.hashCode() == subtypeHashCode || sub.mode.equals("voice", ignoreCase = true)) {
                targetSubtype = sub
                if (sub.hashCode() == subtypeHashCode) break
            }
        }
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                switchInputMethod(imeId, targetSubtype)
                true
            } else {
                @Suppress("DEPRECATION")
                val token = window?.window?.attributes?.token ?: return false
                @Suppress("DEPRECATION")
                imm.setInputMethodAndSubtype(token, imeId, targetSubtype)
                true
            }
        }.getOrDefault(false)
    }

    private fun syncUserPhrases() {
        val currentStamp = userPhraseStore.stamp()
        if (currentStamp != loadedPhraseStamp) {
            loadedPhraseStamp = currentStamp
            phrasePredictor.updateUserPhrases(userPhraseStore.loadPhrases())
        }
    }

    private fun syncEngineWithTable() {
        val currentStamp = SettingsStatus.readTableStamp(tableStore.tableFile())
        when (SettingsStatus.decideReloadAction(currentStamp, loadedTableStamp, nativeEngine != null, loadingEngine)) {
            EngineReloadAction.None -> Unit
            EngineReloadAction.Unload -> {
                closeEngine()
                loadedTableStamp = null
                loadingEngine = false
                controller.setTableStatus(imported = false, engine = null)
            }
            EngineReloadAction.Reload -> {
                if (currentStamp != null) reloadEngineAsync(currentStamp)
            }
        }
    }

    private fun reloadEngineAsync(targetStamp: TableStamp) {
        loadingEngine = true
        loadedTableStamp = targetStamp
        mainHandler.post {
            if (!destroyed) controller.setTableStatus(imported = true, engine = null)
        }

        val dataDir = File(filesDir, "shanjie-data")
        val tablePath = tableStore.tableFile().absolutePath
        initExecutor.execute {
            val loaded = runCatching {
                DataAssetExtractor.ensureExtracted(dataDir, BUNDLE_VERSION, AndroidAssetSource(assets))
                NativeImeEngine.open(dataDir.absolutePath, tablePath)
            }.onFailure { err ->
                Log.e(TAG, "Failed to initialize native IME engine", err)
            }.getOrNull()

            if (!lexiconLoaded && !destroyed) {
                val mcbpmf = File(dataDir, "lexicon/mcbpmf-data.txt")
                if (mcbpmf.isFile) {
                    val idx = PhrasePredictor.loadLexiconIndex(mcbpmf)
                    if (idx.isNotEmpty()) {
                        phrasePredictor.updateLexiconIndex(idx)
                        lexiconLoaded = true
                    }
                }
            }

            mainHandler.post {
                loadingEngine = false
                if (destroyed) {
                    loaded?.close()
                    return@post
                }
                if (SettingsStatus.readTableStamp(tableStore.tableFile()) != targetStamp) {
                    loaded?.close()
                    syncEngineWithTable()
                    return@post
                }
                closeEngine()
                nativeEngine = loaded
                if (loaded == null) loadedTableStamp = null
                controller.setTableStatus(imported = tableStore.isImported(), engine = loaded)
            }
        }
    }

    private fun closeEngine() {
        nativeEngine?.close()
        nativeEngine = null
    }

    override fun commitText(text: String) {
        activeCommitCapture?.append(text)
        currentInputConnection?.commitText(text, 1)
    }

    override fun setComposingText(text: String) {
        if (hardwareInputActive || !isInputViewShown) {
            // In physical / Bluetooth keyboard mode, render preedit only in CandidateBarView
            // so apps or OEM InputConnection implementations that drop composing spans
            // cannot leave raw root codes (e.g. "ae鍵") behind on commit.
            return
        }
        currentInputConnection?.setComposingText(text, 1)
    }

    private fun showVoiceNotice(msg: String) {
        mainHandler.post {
            if (destroyed) return@post
            clearVoiceNoticeRunnable?.let { mainHandler.removeCallbacks(it) }
            controller.setVoiceNotice(msg)
            if (msg.isNotEmpty()) {
                val r = Runnable {
                    if (!destroyed) controller.setVoiceNotice("")
                }
                clearVoiceNoticeRunnable = r
                mainHandler.postDelayed(r, 5_000L)
            }
        }
    }

    override fun deleteSurroundingChar() {
        val ic = currentInputConnection ?: return
        val selected = ic.getSelectedText(0)
        if (!selected.isNullOrEmpty()) {
            ic.commitText("", 1)
        } else {
            ic.deleteSurroundingText(1, 0)
        }
    }

    override fun sendEnter() {
        val ic = currentInputConnection ?: return
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_ENTER))
        ic.sendKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_ENTER))
    }

    override fun startVoiceInput() {
        voiceInputManager.toggle(controller.currentState().simplified)
    }

    override fun pasteFromClipboard() {
        val cm = getSystemService(CLIPBOARD_SERVICE) as? ClipboardManager ?: return
        val clip = cm.primaryClip
        if (clip == null || clip.itemCount == 0) {
            Toast.makeText(this, "剪貼簿沒有可貼上的文字", Toast.LENGTH_SHORT).show()
            return
        }
        val text = clip.getItemAt(0)?.coerceToText(this)?.toString().orEmpty()
        if (text.isEmpty()) {
            Toast.makeText(this, "剪貼簿沒有可貼上的文字", Toast.LENGTH_SHORT).show()
            return
        }
        currentInputConnection?.commitText(text, 1)
    }

    override fun switchToNextIme() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            if (!switchToNextInputMethod(false)) {
                showImePicker()
            }
        } else {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
            @Suppress("DEPRECATION")
            val token = window?.window?.attributes?.token
            @Suppress("DEPRECATION")
            if (token == null || !imm.switchToNextInputMethod(token, false)) {
                imm.showInputMethodPicker()
            }
        }
    }

    override fun showImePicker() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager ?: return
        imm.showInputMethodPicker()
    }

    override fun openImportSettings() {
        val intent = Intent(ACTION_OPEN_IMPORT_SETTINGS)
            .setPackage(packageName)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (intent.resolveActivity(packageManager) != null) {
            startActivity(intent)
        } else {
            Toast.makeText(this, "請於嘸界輸入法設定頁匯入 liu.cin", Toast.LENGTH_SHORT).show()
        }
    }

    override fun getLeftContext(maxChars: Int): String =
        currentInputConnection?.getTextBeforeCursor(maxChars, 0)?.toString().orEmpty()

    override fun onUiStateChanged(state: UiState) {
        candidateBar?.render(state)
        hardwareCandidateBar?.render(state)
        val needFloatingBar = !isInputViewShown &&
            (state.preedit.isNotEmpty() || state.candidates.isNotEmpty() || state.voiceListening || state.voiceNotice.isNotEmpty())
        setCandidatesViewShown(needFloatingBar)

        keyboardView?.updateMode(state.mode, state.shifted, state.englishMode)
        val weights = if (
            state.preedit.isNotEmpty() &&
            state.mode == KeyboardMode.ALPHA &&
            !state.shifted &&
            !state.englishMode
        ) {
            nativeEngine?.nextKeyWeights()
        } else {
            null
        }
        if (state.preedit.isEmpty()) {
            preeditAltRatios.clear()
        }
        keyboardView?.updateNextKeyWeights(weights)
        updateHitboxDamping()
    }
}
