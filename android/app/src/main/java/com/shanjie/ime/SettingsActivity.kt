package com.shanjie.ime

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.View
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

class SettingsActivity : Activity() {
    companion object {
        private const val REQ_PICK_CIN = 1001
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "shanjie-settings-io").apply { isDaemon = true }
    }

    private lateinit var tableStore: LiuTableStore
    private lateinit var imeStatusText: TextView
    private lateinit var tableStatusText: TextView
    private lateinit var dataStatusText: TextView
    private lateinit var messageText: TextView
    private lateinit var importButton: Button
    private lateinit var clearButton: Button
    private lateinit var extractButton: Button
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tableStore = LiuTableStore(filesDir)
        setContentView(buildContentView())
        refreshStatus()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus()
    }

    override fun onDestroy() {
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    @Deprecated("Uses platform Activity result without AndroidX dependency")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_PICK_CIN && resultCode == RESULT_OK) {
            val uri = data?.data ?: return
            importCinFromUri(uri)
        }
    }

    private fun buildContentView(): View {
        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.parseColor("#F5F6F8"))
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = dp(20)
            setPadding(pad, dp(28), pad, dp(28))
        }

        val title = TextView(this).apply {
            text = "善解嘸蝦米輸入法"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1A1C1E"))
        }
        val subtitle = TextView(this).apply {
            text = "純離線・零網路權限・核心引擎本地運算"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#5F6368"))
            setPadding(0, dp(4), 0, dp(16))
        }
        root.addView(title)
        root.addView(subtitle)

        val statusCard = makeCard()
        imeStatusText = makeStatusRow()
        tableStatusText = makeStatusRow()
        dataStatusText = makeStatusRow()
        statusCard.addView(imeStatusText)
        statusCard.addView(tableStatusText)
        statusCard.addView(dataStatusText)
        root.addView(statusCard, cardParams())

        messageText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#1A73E8"))
            setPadding(dp(4), dp(4), dp(4), dp(12))
            visibility = View.GONE
        }
        root.addView(messageText)

        importButton = makeButton("匯入 liu.cin 碼表（系統檔案挑選器）", primary = true) {
            launchCinPicker()
        }
        root.addView(importButton, buttonParams())

        clearButton = makeButton("清除已匯入的 liu.cin", primary = false) {
            tableStore.clear()
            showMessage("已清除 liu.cin，鍵盤將降級為純英文輸入。")
            refreshStatus()
        }
        root.addView(clearButton, buttonParams())

        extractButton = makeButton("立即解壓內建詞庫與語言模型", primary = false) {
            extractBundleAsync()
        }
        root.addView(extractButton, buttonParams())

        val enableBtn = makeButton("1. 前往系統啟用善解嘸蝦米輸入法", primary = false) {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        root.addView(enableBtn, buttonParams())

        val pickerBtn = makeButton("2. 切換目前輸入法", primary = false) {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showInputMethodPicker()
        }
        root.addView(pickerBtn, buttonParams())

        val testLabel = TextView(this).apply {
            text = "試打測試區（點下方輸入框驗證鍵盤與候選字）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1A1C1E"))
            setPadding(0, dp(16), 0, dp(8))
        }
        root.addView(testLabel)

        val testInput = EditText(this).apply {
            hint = "點這裡開始試打善解嘸蝦米…"
            minLines = 3
            setBackgroundColor(Color.WHITE)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        root.addView(testInput, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        ))

        scroll.addView(root)
        return scroll
    }

    private fun launchCinPicker() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, REQ_PICK_CIN)
    }

    private fun importCinFromUri(uri: Uri) {
        setBusy(true, "正在驗證並匯入 liu.cin…")
        ioExecutor.execute {
            val result = runCatching {
                val stream = contentResolver.openInputStream(uri)
                    ?: error("無法讀取選取的檔案")
                tableStore.importFromStream(stream)
            }
            mainHandler.post {
                setBusy(false, null)
                result.fold(
                    onSuccess = { res ->
                        when (res) {
                            is ImportResult.Success -> {
                                showMessage("匯入成功！共 ${res.entryCount} 筆嘸蝦米字根，下次切回鍵盤將自動重載。")
                                Toast.makeText(this, "已匯入 ${res.entryCount} 筆碼表", Toast.LENGTH_SHORT).show()
                                val dataDir = File(filesDir, "shanjie-data")
                                if (!SettingsStatus.isDataExtracted(dataDir, ShanjieImeService.BUNDLE_VERSION)) {
                                    extractBundleAsync()
                                }
                            }
                            ImportResult.InvalidFormat -> {
                                showMessage("格式不符：請確認檔案為 UTF-8 編碼且含 %chardef begin / end 的 liu.cin。")
                            }
                        }
                    },
                    onFailure = { err ->
                        showMessage("匯入失敗：${err.message ?: "讀取錯誤"}")
                    }
                )
                refreshStatus()
            }
        }
    }

    private fun extractBundleAsync() {
        setBusy(true, "正在解壓內建詞庫與語言模型至私有目錄…")
        val dataDir = File(filesDir, "shanjie-data")
        ioExecutor.execute {
            val outcome = runCatching {
                DataAssetExtractor.ensureExtracted(dataDir, ShanjieImeService.BUNDLE_VERSION, AndroidAssetSource(assets))
            }
            mainHandler.post {
                setBusy(false, null)
                outcome.fold(
                    onSuccess = { res ->
                        val msg = when (res) {
                            ExtractResult.Extracted -> "內建詞庫與語言模型已解壓完成。"
                            ExtractResult.AlreadyUpToDate -> "內建詞庫與語言模型已是最新版本。"
                        }
                        showMessage(msg)
                    },
                    onFailure = { err ->
                        showMessage("資料包解壓失敗：${err.message ?: "未知錯誤"}")
                    }
                )
                refreshStatus()
            }
        }
    }

    private fun refreshStatus() {
        val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
        val enabled = imm?.enabledInputMethodList?.any { it.packageName == packageName } == true
        val defaultIme = Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD).orEmpty()
        val isCurrent = defaultIme.startsWith("$packageName/")

        imeStatusText.text = when {
            isCurrent -> "輸入法狀態：已啟用，且為目前預設輸入法"
            enabled -> "輸入法狀態：已在系統啟用（尚未設為目前預設）"
            else -> "輸入法狀態：尚未在系統啟用（請先按下方按鈕 1）"
        }

        val stamp = SettingsStatus.readTableStamp(tableStore.tableFile())
        if (stamp != null) {
            val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.TAIWAN)
            val timeStr = fmt.format(Date(stamp.lastModifiedMs))
            tableStatusText.text = "liu.cin 碼表：已匯入（${SettingsStatus.formatByteSize(stamp.sizeBytes)}，更新於 $timeStr）"
            clearButton.isEnabled = !busy
        } else {
            tableStatusText.text = "liu.cin 碼表：尚未匯入（目前鍵盤為純英文降級模式）"
            clearButton.isEnabled = false
        }

        val dataDir = File(filesDir, "shanjie-data")
        val extracted = SettingsStatus.isDataExtracted(dataDir, ShanjieImeService.BUNDLE_VERSION)
        dataStatusText.text = if (extracted) {
            "詞庫與語言模型：已就緒（私有目錄離線載入）"
        } else {
            "詞庫與語言模型：尚未解壓（首次啟用或按下方按鈕自動解壓）"
        }
        importButton.isEnabled = !busy
        extractButton.isEnabled = !busy
    }

    private fun setBusy(isBusy: Boolean, statusMsg: String?) {
        busy = isBusy
        importButton.isEnabled = !isBusy
        clearButton.isEnabled = !isBusy && tableStore.isImported()
        extractButton.isEnabled = !isBusy
        if (statusMsg != null) showMessage(statusMsg)
    }

    private fun showMessage(msg: String) {
        messageText.text = msg
        messageText.visibility = View.VISIBLE
    }

    private fun makeCard(): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val p = dp(16)
        setPadding(p, p, p, p)
        background = GradientDrawable().apply {
            setColor(Color.WHITE)
            cornerRadius = dp(12).toFloat()
            setStroke(dp(1), Color.parseColor("#E0E3E7"))
        }
    }

    private fun makeStatusRow(): TextView = TextView(this).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        setTextColor(Color.parseColor("#202124"))
        setPadding(0, dp(4), 0, dp(4))
    }

    private fun makeButton(label: String, primary: Boolean, onClick: () -> Unit): Button = Button(this).apply {
        text = label
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        setTextColor(if (primary) Color.WHITE else Color.parseColor("#1A1C1E"))
        background = GradientDrawable().apply {
            setColor(if (primary) Color.parseColor("#1A73E8") else Color.WHITE)
            cornerRadius = dp(10).toFloat()
            if (!primary) setStroke(dp(1), Color.parseColor("#DADCE0"))
        }
        setOnClickListener { onClick() }
    }

    private fun cardParams() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = dp(12) }

    private fun buttonParams() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        dp(48)
    ).apply { bottomMargin = dp(10) }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
