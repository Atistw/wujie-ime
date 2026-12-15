package com.shanjie.ime

import android.content.Intent
import android.inputmethodservice.InputMethodService
import android.os.Build
import android.os.Handler
import android.os.Looper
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
        private const val BUNDLE_VERSION = "and-002-v1"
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
    @Volatile private var destroyed = false

    override fun onCreate() {
        super.onCreate()
        tableStore = LiuTableStore(filesDir)
        controller = ImeController(this)
        reloadEngineAsync()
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
            addView(bar, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            addView(kb, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            setOnApplyWindowInsetsListener { v, insets ->
                val bottomInset = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    insets.getInsets(WindowInsets.Type.navigationBars()).bottom
                } else {
                    @Suppress("DEPRECATION")
                    insets.systemWindowInsetBottom
                }
                v.setPadding(0, 0, 0, bottomInset)
                insets
            }
        }
        candidateBar = bar
        keyboardView = kb
        rootContainer = container
        onUiStateChanged(controller.currentState())
        return container
    }

    override fun onStartInput(attribute: EditorInfo?, restarting: Boolean) {
        super.onStartInput(attribute, restarting)
        controller.onReset()
        if (tableStore.isImported() && nativeEngine == null) {
            reloadEngineAsync()
        } else if (!tableStore.isImported() && controller.currentState().tableImported) {
            closeEngine()
            controller.setTableStatus(imported = false, engine = null)
        }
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

    private fun reloadEngineAsync() {
        val imported = tableStore.isImported()
        mainHandler.post {
            if (!destroyed) controller.setTableStatus(imported = imported, engine = null)
        }
        if (!imported) return

        val dataDir = File(filesDir, "shanjie-data")
        val tablePath = tableStore.tableFile().absolutePath
        initExecutor.execute {
            val loaded = runCatching {
                DataAssetExtractor.ensureExtracted(dataDir, BUNDLE_VERSION, AndroidAssetSource(assets))
                NativeImeEngine.open(dataDir.absolutePath, tablePath)
            }.getOrNull()

            mainHandler.post {
                if (destroyed) {
                    loaded?.close()
                    return@post
                }
                closeEngine()
                nativeEngine = loaded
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
    }
}
