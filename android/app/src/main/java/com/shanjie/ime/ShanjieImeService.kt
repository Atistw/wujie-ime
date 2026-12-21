package com.shanjie.ime

import android.content.ClipboardManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.View
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast
import java.io.File
import java.util.concurrent.Executors

class ShanjieImeService : InputMethodService(), ImeHost {
    companion object {
        private const val TAG = "ShanjieIme"
        private const val CORNER_DP = 28f
        private const val FLOAT_BUILD = "F7-1220"
        /** 解壓標記＝格式代號加 App 版號：每次升版都重解內建詞庫與模型（沿用舊版資料配新引擎會讓語言模型載入失敗）。 */
        val BUNDLE_VERSION: String = DataAssetExtractor.bundleVersionFor("and-002-v1", BuildConfig.VERSION_CODE)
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
    private var inputFrame: FrameLayout? = null
    private var dragHandle: FrameLayout? = null
    private val cornerViews = ArrayList<View>()
    private lateinit var floatingPrefs: FloatingPrefs
    private var floatState = FloatState(false, 0.5f, 1f)
    private var floating = false
    private var floatingFailed = false
    private var changingConfiguration = false
    private var savedWindowSize: Pair<Int, Int>? = null
    private var savedInputParentHeight: Pair<View, Int>? = null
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
        floatingPrefs = FloatingPrefs(getSharedPreferences(PREFS_NAME, MODE_PRIVATE))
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
        hardwareCandidateBar?.setCompactHardwareMode(compact)
        applyFloatingLayout()
        rootContainer?.requestLayout()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        floatingFailed = false
        changingConfiguration = true
        floating = false
        // ponytail: Restore the previous framework layout before it recalculates the new configuration.
        runCatching { restoreWindowSize() }.onFailure {
            Log.w(TAG, it.javaClass.simpleName)
            savedWindowSize = null
            floatingFailed = true
        }
        runCatching { restoreInputParentHeight() }.onFailure {
            Log.w(TAG, it.javaClass.simpleName)
            savedInputParentHeight = null
            floatingFailed = true
        }
        try {
            super.onConfigurationChanged(newConfig)
        } finally {
            changingConfiguration = false
        }
        updateKeyboardVisibility()
        candidateBar?.refreshOrientation()
        hardwareCandidateBar?.refreshOrientation()
        keyboardView?.refreshOrientation()
        refreshTouchCalibration()
        rootContainer?.requestLayout()
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun applyFloatingLayout() {
        if (changingConfiguration) return
        val compact = isCompactHardwareMode()
        if (!compact) floatState = floatingPrefs.load(isLandscape())
        floating = FloatingWindowState.effectiveFloating(floatState.mode, compact) && !floatingFailed
        val frame = inputFrame ?: return
        val container = rootContainer ?: return
        runCatching {
            if (floating) {
                window?.window?.let { imeWindow ->
                    if (savedWindowSize == null) {
                        savedWindowSize = imeWindow.attributes.let { it.width to it.height }
                    }
                    imeWindow.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                frame.layoutParams?.let { params ->
                    if (params.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                        params.height = ViewGroup.LayoutParams.MATCH_PARENT
                        frame.layoutParams = params
                    }
                }
                (frame.parent as? View)?.let { parent ->
                    if (savedInputParentHeight?.first !== parent) {
                        restoreInputParentHeight()
                        parent.layoutParams?.let { savedInputParentHeight = parent to it.height }
                    }
                    parent.layoutParams?.let { params ->
                        if (params.height != ViewGroup.LayoutParams.MATCH_PARENT) {
                            params.height = ViewGroup.LayoutParams.MATCH_PARENT
                            parent.layoutParams = params
                        }
                    }
                }
            } else {
                restoreWindowSize()
                restoreInputParentHeight()
                frame.layoutParams?.let { params ->
                    if (params.height != ViewGroup.LayoutParams.WRAP_CONTENT) {
                        params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                        frame.layoutParams = params
                    }
                }
            }
        }.onFailure {
            Log.w(TAG, it.javaClass.simpleName)
            floatingFailed = true
            floating = false
            // ponytail: If the OEM rejects window sizing, restore the captured framework layout where possible.
            runCatching { restoreWindowSize() }.onFailure { error -> Log.w(TAG, error.javaClass.simpleName) }
            runCatching { restoreInputParentHeight() }.onFailure { error -> Log.w(TAG, error.javaClass.simpleName) }
            frame.layoutParams?.let { params ->
                params.height = ViewGroup.LayoutParams.WRAP_CONTENT
                frame.layoutParams = params
            }
        }
        dragHandle?.visibility = if (floating) View.VISIBLE else View.GONE
        cornerViews.forEach { it.visibility = if (floating) View.VISIBLE else View.GONE }
        container.background = GradientDrawable().apply {
            setColor(Color.parseColor("#D8DEE9"))
            cornerRadius = if (floating) dpPx(18f).toFloat() else 0f
        }
        container.clipToOutline = floating
        container.elevation = if (floating) dpPx(8f).toFloat() else 0f
        candidateBar?.setFloating(floating)
        hardwareCandidateBar?.setFloating(floating)
        applyContainerPadding()
        if (!floating) {
            container.layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM,
            )
            container.translationX = 0f
            container.translationY = 0f
            keyboardView?.heightScale = 1f
        } else {
            frame.post { positionFloatingBox() }
        }
        frame.requestLayout()
    }

    private fun restoreWindowSize() {
        val size = savedWindowSize ?: return
        val imeWindow = window?.window ?: return
        imeWindow.setLayout(size.first, size.second)
        savedWindowSize = null
    }

    private fun restoreInputParentHeight() {
        val (parent, height) = savedInputParentHeight ?: return
        parent.layoutParams?.let { params ->
            params.height = height
            parent.layoutParams = params
        }
        savedInputParentHeight = null
    }

    private fun usableRect(frame: FrameLayout): IRect {
        val location = IntArray(2)
        frame.getLocationInWindow(location)
        val statusId = resources.getIdentifier("status_bar_height", "dimen", "android")
        // ponytail: Devices without a status-bar dimension use the frame's top edge.
        val status = if (statusId != 0) resources.getDimensionPixelSize(statusId) else 0
        val left = (lastInsetLeft - location[0]).coerceIn(0, frame.width)
        val top = (status - location[1]).coerceIn(0, frame.height)
        return IRect(left, top, (frame.width - lastInsetRight).coerceAtLeast(left),
            (frame.height - lastInsetBottom).coerceAtLeast(top))
    }

    private fun positionFloatingBox() {
        val frame = inputFrame ?: return
        val box = rootContainer ?: return
        if (!floating || frame.width <= 0 || frame.height <= 0) return
        val usable = usableRect(frame)
        val width = FloatingGeometry.widthFor(usable.width, dpPx(240f), floatState.fw)
        val params = box.layoutParams as? FrameLayout.LayoutParams ?: return
        if (params.width != width || params.gravity != (Gravity.TOP or Gravity.LEFT)) {
            params.width = width
            params.gravity = Gravity.TOP or Gravity.LEFT
            box.layoutParams = params
        }
        keyboardView?.heightScale = floatState.fh
        val rect = FloatingGeometry.boxRect(usable, width, box.height, floatState.fx, floatState.fy)
        // Layout may still be stale on first toggle (old gravity/width), so compensate by the actual laid-out origin.
        box.translationX = (rect.left - box.left).toFloat()
        box.translationY = (rect.top - box.top).toFloat()
        val g = dpPx(CORNER_DP)
        // Corners follow the box's real laid-out geometry, not the predicted rect.
        val bl = box.left + box.translationX.toInt()
        val bt = box.top + box.translationY.toInt()
        val bw = if (box.width > 0) box.width else width
        val bh = if (box.height > 0) box.height else rect.height
        for (i in cornerViews.indices) {
            val v = cornerViews[i]
            val cx = if (i % 2 == 0) bl else bl + bw - g
            val cy = if (i < 2) bt else bt + bh - g
            v.translationX = cx.toFloat()
            v.translationY = cy.toFloat()
        }
    }

    private class CornerGrip(ctx: android.content.Context, private val idx: Int) : View(ctx) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            style = android.graphics.Paint.Style.STROKE
            color = Color.parseColor("#6B7280")
            strokeCap = android.graphics.Paint.Cap.ROUND
            strokeWidth = ctx.resources.displayMetrics.density * 3f
        }
        override fun onDraw(c: android.graphics.Canvas) {
            val d = resources.displayMetrics.density
            val r = 18f * d                       // same radius as the floating box outline
            val p = paint.strokeWidth / 2f + 1f * d
            val l = width - p                     // arm length along each edge
            val path = android.graphics.Path()
            path.moveTo(p, l)
            path.lineTo(p, p + r)
            path.arcTo(android.graphics.RectF(p, p, p + 2 * r, p + 2 * r), 180f, 90f, false)
            path.lineTo(l, p)
            val left = idx % 2 == 0; val top = idx < 2
            c.save()
            c.scale(if (left) 1f else -1f, if (top) 1f else -1f, width / 2f, height / 2f)
            c.drawPath(path, paint)
            c.restore()
        }
    }

    private fun installCornerHandler(v: View, sx: Int, sy: Int) {
        var startX = 0f; var startY = 0f
        var startW = 0; var startH = 0; var startL = 0f; var startT = 0f
        v.setOnTouchListener { _, event ->
            val frame = inputFrame
            val box = rootContainer
            if (!floating || frame == null || box == null) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX; startY = event.rawY
                    startW = box.width; startH = box.height
                    startL = box.translationX; startT = box.translationY
                    true
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    val usable = usableRect(frame)
                    val kb = keyboardView
                    val base = (kb?.baseHeightPx() ?: 0).coerceAtLeast(1)
                    val minW = dpPx(240f)
                    val w = (startW + sx * (event.rawX - startX)).toInt().coerceIn(minW, usable.width.coerceAtLeast(minW))
                    val chrome = startH - (kb?.height ?: 0)
                    val startKb = startH - chrome
                    val maxKb = (usable.height - chrome).coerceAtLeast((base * 0.6f).toInt())
                    val newKb = (startKb + sy * (event.rawY - startY)).toInt()
                        .coerceIn((base * 0.6f).toInt(), minOf((base * 1.8f).toInt(), maxKb))
                    val h = chrome + newKb
                    val left = if (sx > 0) startL else startL + startW - w
                    val top = if (sy > 0) startT else startT + startH - h
                    val (fx, fy) = FloatingGeometry.fractionFromDrag(usable, w, h, left.toInt(), top.toInt())
                    floatState = floatState.copy(fx = fx, fy = fy,
                        fw = (w.toFloat() / usable.width.coerceAtLeast(1)).coerceIn(0.4f, 1f),
                        fh = newKb.toFloat() / base)
                    positionFloatingBox()
                    if (event.actionMasked == MotionEvent.ACTION_UP && !isCompactHardwareMode()) {
                        floatingPrefs.save(isLandscape(), floatState)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    floatState = floatingPrefs.load(isLandscape())
                    positionFloatingBox()
                    true
                }
                else -> false
            }
        }
    }

    private fun installDragHandler(handle: View) {
        var startX = 0f
        var startY = 0f
        var boxX = 0f
        var boxY = 0f
        handle.setOnTouchListener { _, event ->
            val frame = inputFrame
            val box = rootContainer
            if (!floating || frame == null || box == null) return@setOnTouchListener false
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startX = event.rawX; startY = event.rawY
                    boxX = box.translationX; boxY = box.translationY
                    true
                }
                MotionEvent.ACTION_MOVE, MotionEvent.ACTION_UP -> {
                    val usable = usableRect(frame)
                    val (fx, fy) = FloatingGeometry.fractionFromDrag(usable, box.width, box.height,
                        (boxX + event.rawX - startX).toInt(), (boxY + event.rawY - startY).toInt())
                    floatState = floatState.copy(fx = fx, fy = fy)
                    positionFloatingBox()
                    if (event.actionMasked == MotionEvent.ACTION_UP && !isCompactHardwareMode()) {
                        floatingPrefs.save(isLandscape(), floatState)
                    }
                    true
                }
                MotionEvent.ACTION_CANCEL -> {
                    floatState = floatingPrefs.load(isLandscape())
                    positionFloatingBox()
                    true
                }
                else -> false
            }
        }
    }

    override fun onComputeInsets(outInsets: Insets) {
        if (!floating) {
            runCatching { super.onComputeInsets(outInsets) }.onFailure {
                Log.w(TAG, it.javaClass.simpleName)
                floatingFailed = true
            }
            return
        }
        runCatching {
            val box = rootContainer
            val decor = window?.window?.decorView
            val location = IntArray(2)
            box?.getLocationInWindow(location)
            val rect = if (decor != null && decor.height > 0 && box != null && box.width > 0 && box.height > 0)
                IRect(location[0], location[1], location[0] + ((box.layoutParams?.width ?: 0).takeIf { it > 0 } ?: box.width), location[1] + box.height) else null
            val plan = FloatingWindowState.plan(true, decor?.height ?: 0, rect, location[1])
            if (plan.touchable == null) {
                super.onComputeInsets(outInsets)
            } else {
                outInsets.contentTopInsets = plan.contentTop
                outInsets.visibleTopInsets = plan.visibleTop
                outInsets.touchableInsets = Insets.TOUCHABLE_INSETS_REGION
                val m = dpPx(CORNER_DP)
                outInsets.touchableRegion.set(plan.touchable.left - m, plan.touchable.top - m, plan.touchable.right + m, plan.touchable.bottom + m)
            }
        }.onFailure {
            Log.w(TAG, it.javaClass.simpleName)
            floatingFailed = true
            floating = false
            runCatching { applyFloatingLayout() }.onFailure { error -> Log.w(TAG, error.javaClass.simpleName) }
            runCatching { super.onComputeInsets(outInsets) }.onFailure { error -> Log.w(TAG, error.javaClass.simpleName) }
        }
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
            if (floating) 0 else lastInsetLeft,
            0,
            if (floating) 0 else lastInsetRight,
            if (floating) extraBottom else lastInsetBottom + extraBottom,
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
        onToggleFloating = {
            if (!isCompactHardwareMode()) {
                val landscape = isLandscape()
                floatState = FloatingWindowState.toggled(floatingPrefs.load(landscape))
                floatingPrefs.save(landscape, floatState)
                floatingFailed = false
                applyFloatingLayout()
            }
        }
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
        val handle = FrameLayout(this).apply {
            val line = View(context).apply {
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#6B7280"))
                    cornerRadius = dpPx(2f).toFloat()
                }
            }
            addView(line, FrameLayout.LayoutParams(dpPx(32f), dpPx(4f), Gravity.CENTER))
            addView(android.widget.TextView(context).apply {
                text = FLOAT_BUILD
                textSize = 8f
                setTextColor(Color.parseColor("#6B7280"))
            }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL or Gravity.START).apply { leftMargin = dpPx(12f) })
            visibility = View.GONE
        }
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#D8DEE9"))
            addView(handle, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dpPx(16f)))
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
                inputFrame?.post { positionFloatingBox() }
                insets
            }
        }
        val frame = FrameLayout(this).apply {
            addView(container, FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM,
            ))
        }
        inputFrame = frame
        dragHandle = handle
        cornerViews.clear()
        for (i in 0 until 4) {
            val cv = CornerGrip(this, i).apply {
                visibility = View.GONE
                elevation = dpPx(10f).toFloat()
            }
            frame.addView(cv, FrameLayout.LayoutParams(dpPx(CORNER_DP), dpPx(CORNER_DP), Gravity.TOP or Gravity.LEFT))
            installCornerHandler(cv, if (i % 2 == 0) -1 else 1, if (i < 2) -1 else 1)
            cornerViews.add(cv)
        }
        installDragHandler(handle)
        frame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> positionFloatingBox() }
        container.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> positionFloatingBox() }
        candidateBar = bar
        keyboardView = kb
        rootContainer = container
        refreshTouchCalibration()
        updateKeyboardVisibility()
        onUiStateChanged(controller.currentState())
        frame.post {
            container.requestApplyInsets()
            applyFloatingLayout()
        }
        return frame
    }

    override fun onCreateCandidatesView(): View {
        val bar = buildCandidateBar()
        hardwareCandidateBar = bar
        bar.setCompactHardwareMode(isCompactHardwareMode())
        bar.setFloating(floating)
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
