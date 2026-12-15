package com.shanjie.ime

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
        const val ACTION_OPEN_IMPORT_SETTINGS = "com.shanjie.ime.ACTION_IMPORT_LIU"
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val initExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "shanjie-ime-init").apply { isDaemon = true }
    }

    private lateinit var controller: ImeController
    private lateinit var tableStore: LiuTableStore
    private var rootContainer: LinearLayout? = null
    private var candidateBar: CandidateBarView? = null
    private var keyboardView: KeyboardCanvasView? = null
    private var nativeEngine: NativeImeEngine? = null
    private var loadedTableStamp: TableStamp? = null
    private var lastInsetLeft: Int = 0
    private var lastInsetRight: Int = 0
    private var lastInsetBottom: Int = 0
    @Volatile private var loadingEngine = false
    @Volatile private var destroyed = false

    override fun onCreate() {
        super.onCreate()
        tableStore = LiuTableStore(filesDir)
        controller = ImeController(this)
        syncEngineWithTable()
    }

    override fun onEvaluateFullscreenMode(): Boolean = false

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        applyContainerPadding()
        candidateBar?.refreshOrientation()
        keyboardView?.refreshOrientation()
        rootContainer?.requestLayout()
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

    private fun applyContainerPadding() {
        rootContainer?.setPadding(
            lastInsetLeft,
            0,
            lastInsetRight,
            lastInsetBottom + extraBottomBufferPx(),
        )
    }

    override fun onCreateInputView(): View {
        val bar = CandidateBarView(this).apply {
            onCandidateClick = { idx -> controller.onCandidateClick(idx) }
            onImportBannerClick = { controller.onImportBannerClick() }
        }
        val kb = KeyboardCanvasView(this).apply {
            onKeyAction = { action -> controller.onKeyAction(action) }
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
        applyContainerPadding()
        onUiStateChanged(controller.currentState())
        return container
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        controller.onReset()
        syncEngineWithTable()
    }

    override fun onStartInputView(info: EditorInfo?, restarting: Boolean) {
        super.onStartInputView(info, restarting)
        applyContainerPadding()
        candidateBar?.refreshOrientation()
        keyboardView?.refreshOrientation()
        syncEngineWithTable()
    }

    override fun onFinishInput() {
        controller.onReset()
        super.onFinishInput()
    }

    override fun onDestroy() {
        destroyed = true
        initExecutor.shutdownNow()
        closeEngine()
        super.onDestroy()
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
        currentInputConnection?.commitText(text, 1)
    }

    override fun setComposingText(text: String) {
        currentInputConnection?.setComposingText(text, 1)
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
            Toast.makeText(this, "請於善解嘸蝦米設定頁匯入 liu.cin", Toast.LENGTH_SHORT).show()
        }
    }

    override fun getLeftContext(maxChars: Int): String =
        currentInputConnection?.getTextBeforeCursor(maxChars, 0)?.toString().orEmpty()

    override fun onUiStateChanged(state: UiState) {
        candidateBar?.render(state)
        keyboardView?.updateMode(state.mode, state.shifted)
        val weights = if (state.preedit.isNotEmpty() && state.mode == KeyboardMode.ALPHA && !state.shifted) {
            nativeEngine?.nextKeyWeights()
        } else {
            null
        }
        keyboardView?.updateNextKeyWeights(weights)
    }
}
