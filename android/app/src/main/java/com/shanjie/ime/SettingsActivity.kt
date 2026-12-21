package com.shanjie.ime

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.content.Intent
import android.content.res.Configuration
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
        private const val REQ_PICK_PHRASES = 1002
        private const val REQ_MIC_PERMISSION = 1003
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "shanjie-settings-io").apply { isDaemon = true }
    }

    private lateinit var tableStore: LiuTableStore
    private lateinit var userPhraseStore: UserPhraseStore
    private lateinit var calibrationStore: TouchCalibrationStore
    private lateinit var calibrationStatusText: TextView
    private lateinit var calibrationToggleButton: Button
    private lateinit var calibrationResetButton: Button
    private lateinit var imeStatusText: TextView
    private lateinit var tableStatusText: TextView
    private lateinit var dataStatusText: TextView
    private lateinit var phraseStatusText: TextView
    private lateinit var phrasePreviewText: TextView
    private lateinit var voiceStatusText: TextView
    private lateinit var voicePermButton: Button
    private lateinit var voiceModeButton: Button
    private var awaitingSettingsVoiceDialog = false
    private lateinit var phraseInput: EditText
    private lateinit var testInput: EditText
    private lateinit var messageText: TextView
    private lateinit var importButton: Button
    private lateinit var clearButton: Button
    private lateinit var extractButton: Button
    private lateinit var addPhraseButton: Button
    private lateinit var importPhraseButton: Button
    private lateinit var clearPhraseButton: Button
    private lateinit var updateStatusText: TextView
    private lateinit var checkUpdateButton: Button
    private lateinit var installUpdateButton: Button
    private lateinit var autoCheckUpdateButton: Button
    private var telemetryCard: LinearLayout? = null
    private var telemetryBadgeText: TextView? = null
    private var telemetryStatusText: TextView? = null
    private var telemetryToggleButton: Button? = null
    private var telemetryClearButton: Button? = null
    private var latestAvailableRelease: ReleaseInfo? = null
    private var pendingInstallApk: File? = null
    private var updateBusy = false
    private var busy = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tableStore = LiuTableStore(filesDir)
        userPhraseStore = UserPhraseStore(filesDir)
        calibrationStore = TouchCalibrationStore(this)
        setContentView(buildContentView())
        UpdateStatusBus.onInstallStatusChanged = { msg ->
            mainHandler.post {
                updateStatusText.text = formatUpdateStatusLine(msg)
                showMessage(msg)
            }
        }
        refreshStatus()
        maybeAutoCheckUpdate()
    }

    override fun onResume() {
        super.onResume()
        if (awaitingSettingsVoiceDialog) {
            awaitingSettingsVoiceDialog = false
            val text = VoiceResultBus.consumeResult()
            if (!text.isNullOrEmpty()) {
                val preview = if (text.length > 16) text.take(16) + "…" else text
                VoiceResultBus.lastDiagnostic = "系統語音視窗測試成功：「$preview」"
                showMessage("系統語音視窗辨識成功：$text")
                Toast.makeText(this, "語音測試成功：$text", Toast.LENGTH_LONG).show()
                if (::testInput.isInitialized) {
                    testInput.append(text)
                }
            }
        }
        val apk = pendingInstallApk
        if (apk != null && packageManager.canRequestPackageInstalls()) {
            pendingInstallApk = null
            launchApkInstaller(apk)
        }
        refreshStatus()
    }

    override fun onDestroy() {
        UpdateStatusBus.onInstallStatusChanged = null
        settingsVoiceManager?.destroy()
        ioExecutor.shutdownNow()
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC_PERMISSION) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            showMessage(if (granted) "已取得麥克風權限，切回鍵盤即可點「語音」使用。" else "未授予麥克風權限。")
            refreshStatus()
        }
    }

    @Deprecated("Uses platform Activity result without AndroidX dependency")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri = data?.data ?: return
        when (requestCode) {
            REQ_PICK_CIN -> importCinFromUri(uri)
            REQ_PICK_PHRASES -> importPhrasesFromUri(uri)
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
            text = "嘸界輸入法"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1A1C1E"))
        }
        val subtitle = TextView(this).apply {
            text = "基於善解輸入法（BopoMola, Apache-2.0）衍生\n支援藍牙鍵盤・聯想詞庫・中英／簡繁切換・語音輸入"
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
        phraseStatusText = makeStatusRow()
        statusCard.addView(imeStatusText)
        statusCard.addView(tableStatusText)
        statusCard.addView(dataStatusText)
        statusCard.addView(phraseStatusText)
        root.addView(statusCard, cardParams())

        messageText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#1A73E8"))
            setPadding(dp(4), dp(4), dp(4), dp(12))
            visibility = View.GONE
        }
        root.addView(messageText)

        importButton = makeButton("匯入 liu.cin 碼表（系統檔案挑選器）", primary = true) {
            launchFilePicker(REQ_PICK_CIN)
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

        val phraseCard = makeCard()
        val phraseTitle = TextView(this).apply {
            text = "自訂聯想詞庫（打完一個字立即出現聯想詞）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1A1C1E"))
            setPadding(0, 0, 0, dp(6))
        }
        val phraseHint = TextView(this).apply {
            text = "輸入多個詞可用逗號、空白或換行分隔（例如：早安, 早餐, 早點）。自訂詞條會優先顯示於候選列最前面。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#5F6368"))
            setPadding(0, 0, 0, dp(8))
        }
        phraseInput = EditText(this).apply {
            hint = "輸入要加入的詞，例如：早安, 早餐, 早點"
            minLines = 2
            setBackgroundColor(Color.parseColor("#F8F9FA"))
            setPadding(dp(10), dp(10), dp(10), dp(10))
        }
        phrasePreviewText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#374151"))
            setPadding(0, dp(8), 0, dp(8))
        }
        addPhraseButton = makeButton("加入自訂詞庫", primary = true) {
            addPhrasesFromInput()
        }
        importPhraseButton = makeButton("匯入自訂詞庫檔（.txt 每行一詞）", primary = false) {
            launchFilePicker(REQ_PICK_PHRASES)
        }
        clearPhraseButton = makeButton("清除全部自訂詞庫", primary = false) {
            userPhraseStore.clear()
            showMessage("已清除自訂詞庫（內建常用詞庫仍會持續運作）。")
            refreshStatus()
        }

        phraseCard.addView(phraseTitle)
        phraseCard.addView(phraseHint)
        phraseCard.addView(
            phraseInput,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(8) },
        )
        phraseCard.addView(addPhraseButton, buttonParams())
        phraseCard.addView(importPhraseButton, buttonParams())
        phraseCard.addView(clearPhraseButton, buttonParams())
        phraseCard.addView(phrasePreviewText)
        root.addView(phraseCard, cardParams())

        val voiceCard = makeCard()
        val voiceTitle = TextView(this).apply {
            text = "語音輸入診斷（聯想平板／補裝 Google 服務排查）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1A1C1E"))
            setPadding(0, 0, 0, dp(6))
        }
        voiceStatusText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#374151"))
            setPadding(0, 0, 0, dp(8))
        }
        voicePermButton = makeButton("開啟麥克風權限（鍵盤內直接語音收音）", primary = false) {
            if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                showMessage("麥克風權限已開啟，直接點候選列右側「語音」即可使用。")
            } else {
                requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC_PERMISSION)
            }
        }
        voiceModeButton = makeButton("語音模式：自動輪詢（點此改用系統語音視窗）", primary = false) {
            val prefs = getSharedPreferences(ShanjieImeService.PREFS_NAME, MODE_PRIVATE)
            val next = !prefs.getBoolean(ShanjieImeService.PREF_VOICE_USE_INTENT, ShanjieImeService.DEFAULT_VOICE_USE_INTENT)
            prefs.edit().putBoolean(ShanjieImeService.PREF_VOICE_USE_INTENT, next).apply()
            showMessage(
                if (next) "已改為「直接開啟系統語音視窗」（聯想平板推薦）"
                else "已改回「自動輪詢背景語音引擎」",
            )
            refreshStatus()
        }
        val voiceTestButton = makeButton("立即測試語音辨識（自動輪詢／3.5秒逾時降級）", primary = false) {
            testVoiceFromSettings()
        }
        val voiceDialogTestButton = makeButton("直接測試系統語音視窗（繞過背景引擎限制）", primary = false) {
            testSystemVoiceDialogFromSettings()
        }
        val playStoreVoiceButton = makeButton("前往 Play 商店安裝「Google 語音服務」", primary = false) {
            openGoogleSpeechInPlayStore()
        }
        voiceCard.addView(voiceTitle)
        voiceCard.addView(voiceStatusText)
        voiceCard.addView(voicePermButton, buttonParams())
        voiceCard.addView(voiceModeButton, buttonParams())
        voiceCard.addView(voiceTestButton, buttonParams())
        voiceCard.addView(voiceDialogTestButton, buttonParams())
        voiceCard.addView(playStoreVoiceButton, buttonParams())
        root.addView(voiceCard, cardParams())

        val calCard = makeCard()
        val calTitle = TextView(this).apply {
            text = "盲打習慣配適（個人觸控校準）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1A1C1E"))
            setPadding(0, 0, 0, dp(6))
        }
        val calDesc = TextView(this).apply {
            text = "每個人手機寬度與大拇指落點習慣不同。花 30 秒自然打完 30 鍵，系統會自動學習你各排的偏移中心並即時套用（直式與橫式分開記憶）。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#4B5563"))
            setPadding(0, 0, 0, dp(6))
        }
        calibrationStatusText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#1D4ED8"))
            setPadding(0, 0, 0, dp(8))
        }
        val startCalButton = makeButton("開始 30 秒盲打配適", primary = true) {
            startActivity(Intent(this, TouchCalibrationActivity::class.java))
        }
        calibrationToggleButton = makeButton("個人配適：停用", primary = false) {
            val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            val current = calibrationStore.load(landscape)
            if (current.sampleCount >= TouchCalibration.MIN_SAMPLES) {
                val next = !current.enabled
                calibrationStore.setEnabled(landscape, next)
                showMessage(if (next) "已啟用個人盲打配適，切回鍵盤立即生效。" else "已暫時停用個人盲打配適（保留資料）。")
                refreshStatus()
            }
        }
        calibrationResetButton = makeButton("重設目前方向配適（恢復預設）", primary = false) {
            val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
            calibrationStore.reset(landscape)
            showMessage("已清除目前方向的盲打配適，恢復預設鍵盤幾何判定。")
            refreshStatus()
        }
        calCard.addView(calTitle)
        calCard.addView(calDesc)
        calCard.addView(calibrationStatusText)
        calCard.addView(startCalButton, buttonParams())
        calCard.addView(calibrationToggleButton, buttonParams())
        calCard.addView(calibrationResetButton, buttonParams())
        root.addView(calCard, cardParams())

        val updateCard = makeCard()
        val updateTitle = TextView(this).apply {
            text = "版本與自動更新（GitHub Releases）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1A1C1E"))
            setPadding(0, 0, 0, dp(6))
        }
        updateStatusText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setTextColor(Color.parseColor("#374151"))
            setPadding(0, 0, 0, dp(8))
        }
        checkUpdateButton = makeButton("立即檢查更新", primary = true) {
            checkForUpdates(manual = true)
        }
        installUpdateButton = makeButton("下載並安裝最新版本", primary = true) {
            latestAvailableRelease?.let { downloadAndInstallRelease(it) }
        }.apply {
            visibility = View.GONE
        }
        autoCheckUpdateButton = makeButton("開啟設定頁自動檢查更新：開", primary = false) {
            val prefs = getSharedPreferences(ShanjieImeService.PREFS_NAME, MODE_PRIVATE)
            val next = !prefs.getBoolean(AppUpdater.PREF_AUTO_CHECK_UPDATE, AppUpdater.DEFAULT_AUTO_CHECK_UPDATE)
            prefs.edit().putBoolean(AppUpdater.PREF_AUTO_CHECK_UPDATE, next).apply()
            showMessage(if (next) "已開啟設定頁每日自動檢查更新。" else "已關閉自動檢查更新，可隨時手動點「立即檢查更新」。")
            refreshStatus()
        }
        val openReleasesButton = makeButton("前往 GitHub 發佈頁查看版本紀錄", primary = false) {
            val url = latestAvailableRelease?.htmlUrl ?: AppUpdater.RELEASES_PAGE_URL
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                .onFailure { showMessage("無法開啟瀏覽器，請手動造訪 $url") }
        }
        updateCard.addView(updateTitle)
        updateCard.addView(updateStatusText)
        updateCard.addView(checkUpdateButton, buttonParams())
        updateCard.addView(installUpdateButton, buttonParams())
        updateCard.addView(autoCheckUpdateButton, buttonParams())
        updateCard.addView(openReleasesButton, buttonParams())
        root.addView(updateCard, cardParams())

        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        val orientLabel = if (landscape) "橫式" else "直式"
        val cal = calibrationStore.load(landscape)
        calibrationStatusText.text = "目前（$orientLabel）：${cal.formatSummary()}"
        val hasCal = cal.sampleCount >= TouchCalibration.MIN_SAMPLES
        calibrationToggleButton.isEnabled = hasCal
        calibrationToggleButton.text = when {
            !hasCal -> "個人配適：尚未建立（請先按上方開始配適）"
            cal.enabled -> "個人配適：已啟用（點此暫停）"
            else -> "個人配適：已暫停（點此啟用）"
        }
        calibrationResetButton.isEnabled = hasCal

        if (TouchTelemetryLogger.isDebuggable(this)) {
            val card = makeCard()
            telemetryCard = card

            val devPill = TextView(this).apply {
                text = "⚠ 開發人員偵錯功能（預設關閉）"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#92400E"))
                setPadding(dp(10), dp(4), dp(10), dp(4))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor("#FDE68A"))
                    cornerRadius = dp(6).toFloat()
                }
            }
            val telemetryTitle = TextView(this).apply {
                text = "打字熱區與盲打習慣紀錄"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                setTypeface(null, Typeface.BOLD)
                setTextColor(Color.parseColor("#7C2D12"))
                setPadding(0, dp(8), 0, dp(6))
            }
            val telemetryNotice = TextView(this).apply {
                text = "聲明：此為給開發人員使用的偵錯功能，專門用於分析觸控落點、適配個人打字熱區與盲打習慣。\n" +
                    "開啟後會在本機紀錄您按下的按鍵座標、組字碼與上字內容（密碼欄自動跳過，資料僅存於本機私有目錄、絕不上傳網路）。非偵錯需求請保持關閉，分析完畢請立即停用並清空。"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setTextColor(Color.parseColor("#451A03"))
                setPadding(0, 0, 0, dp(8))
            }
            telemetryBadgeText = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setTypeface(null, Typeface.BOLD)
                setPadding(dp(10), dp(8), dp(10), dp(8))
            }
            telemetryStatusText = TextView(this).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setTextColor(Color.parseColor("#57534E"))
                setPadding(0, dp(6), 0, dp(10))
            }
            telemetryToggleButton = makeButton("開啟開發人員偵錯紀錄（預設關閉）", primary = false) {
                val currentlyOn = TouchTelemetryLogger.isEnabled(this)
                if (currentlyOn) {
                    TouchTelemetryLogger.setEnabled(this, false)
                    showMessage("已停止開發人員偵錯紀錄。")
                    refreshStatus()
                } else {
                    AlertDialog.Builder(this)
                        .setTitle("開啟開發人員偵錯紀錄？")
                        .setMessage(
                            "此為開發人員專用偵錯功能，用於分析並適配個人打字熱區與盲打習慣。\n\n" +
                                "開啟期間會在本機紀錄您按下的按鍵座標、組字碼與上字內容（自動跳過密碼欄，絕不上傳網路）。\n\n" +
                                "確定要暫時開啟嗎？建議測試完畢後立即關閉並清空紀錄。",
                        )
                        .setPositiveButton("確認開啟") { _, _ ->
                            TouchTelemetryLogger.setEnabled(this, true)
                            showMessage("已開啟開發人員偵錯紀錄（自動跳過密碼欄，測完請立即關閉）。")
                            refreshStatus()
                        }
                        .setNegativeButton("維持關閉", null)
                        .show()
                }
            }
            telemetryClearButton = makeButton("清空本機偵錯紀錄", primary = false) {
                TouchTelemetryLogger.clear(this)
                showMessage("已清空本機開發人員偵錯紀錄。")
                refreshStatus()
            }
            card.addView(
                devPill,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            card.addView(telemetryTitle)
            card.addView(telemetryNotice)
            card.addView(
                telemetryBadgeText,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                ),
            )
            card.addView(telemetryStatusText)
            card.addView(telemetryToggleButton, buttonParams())
            card.addView(telemetryClearButton, buttonParams())
            root.addView(card, cardParams())
        }

        val enableBtn = makeButton("1. 前往系統啟用嘸界輸入法", primary = false) {
            startActivity(Intent(Settings.ACTION_INPUT_METHOD_SETTINGS))
        }
        root.addView(enableBtn, buttonParams())

        val pickerBtn = makeButton("2. 切換目前輸入法", primary = false) {
            val imm = getSystemService(INPUT_METHOD_SERVICE) as? InputMethodManager
            imm?.showInputMethodPicker()
        }
        root.addView(pickerBtn, buttonParams())

        val testLabel = TextView(this).apply {
            text = "試打測試區（點下方輸入框驗證鍵盤、聯想詞、簡體與貼上）"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1A1C1E"))
            setPadding(0, dp(16), 0, dp(8))
        }
        root.addView(testLabel)

        testInput = EditText(this).apply {
            hint = "點這裡開始試打嘸界輸入法…"
            minLines = 3
            setBackgroundColor(Color.WHITE)
            setPadding(dp(12), dp(12), dp(12), dp(12))
        }
        root.addView(
            testInput,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT,
            ),
        )

        scroll.addView(root)
        return scroll
    }

    private fun launchFilePicker(requestCode: Int) {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        @Suppress("DEPRECATION")
        startActivityForResult(intent, requestCode)
    }

    private fun addPhrasesFromInput() {
        val raw = phraseInput.text?.toString().orEmpty().trim()
        if (raw.isEmpty()) {
            showMessage("請先輸入至少一個兩字以上的詞條。")
            return
        }
        val added = userPhraseStore.addPhrases(raw)
        phraseInput.setText("")
        if (added > 0) {
            showMessage("已加入 $added 筆自訂詞條，切回鍵盤將自動套用。")
            Toast.makeText(this, "已加入 $added 筆詞條", Toast.LENGTH_SHORT).show()
        } else {
            showMessage("沒有新詞條加入（請確認詞長至少 2 字且尚未重複）。")
        }
        refreshStatus()
    }

    private fun importPhrasesFromUri(uri: Uri) {
        setBusy(true, "正在匯入自訂詞庫…")
        ioExecutor.execute {
            val result = runCatching {
                val stream = contentResolver.openInputStream(uri)
                    ?: error("無法讀取選取的檔案")
                userPhraseStore.importFromStream(stream)
            }
            mainHandler.post {
                setBusy(false, null)
                result.fold(
                    onSuccess = { added ->
                        showMessage("詞庫匯入完成！新增 $added 筆自訂詞條，切回鍵盤將自動生效。")
                        Toast.makeText(this, "新增 $added 筆詞條", Toast.LENGTH_SHORT).show()
                    },
                    onFailure = { err ->
                        showMessage("詞庫匯入失敗：${err.message ?: "讀取錯誤"}")
                    },
                )
                refreshStatus()
            }
        }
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
                    },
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
                    },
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

        val phrases = userPhraseStore.loadPhrases()
        phraseStatusText.text = "自訂聯想詞庫：已儲存 ${phrases.size} 筆（另含內建常用詞庫）"
        phrasePreviewText.text = if (phrases.isEmpty()) {
            "目前尚無自訂詞條（內建已包含「早安、早餐、早點」等常用聯想詞）。"
        } else {
            val sample = phrases.take(12).joinToString("、")
            val suffix = if (phrases.size > 12) " …共 ${phrases.size} 筆" else ""
            "最近詞條：$sample$suffix"
        }

        val voiceCaps = VoiceInputManager.probeCapabilities(this)
        voiceStatusText.text = voiceCaps.summaryLines().joinToString("\n")
        voicePermButton.text = if (voiceCaps.hasMicPermission) {
            "麥克風權限已開啟（可直接使用語音）"
        } else {
            "開啟麥克風權限（鍵盤內直接語音收音）"
        }
        val useSystemIntent = getSharedPreferences(ShanjieImeService.PREFS_NAME, MODE_PRIVATE)
            .getBoolean(ShanjieImeService.PREF_VOICE_USE_INTENT, ShanjieImeService.DEFAULT_VOICE_USE_INTENT)
        voiceModeButton.text = if (useSystemIntent) {
            "語音模式：直接開系統語音視窗（點此切回自動輪詢）"
        } else {
            "語音模式：自動輪詢（點此改為直接開系統語音視窗）"
        }

        val prefs = getSharedPreferences(ShanjieImeService.PREFS_NAME, MODE_PRIVATE)
        val autoCheck = prefs.getBoolean(AppUpdater.PREF_AUTO_CHECK_UPDATE, AppUpdater.DEFAULT_AUTO_CHECK_UPDATE)
        autoCheckUpdateButton.text = if (autoCheck) {
            "開啟設定頁自動檢查更新：開（每 24 小時一次）"
        } else {
            "開啟設定頁自動檢查更新：關（點此開啟）"
        }
        if (updateStatusText.text.isNullOrEmpty()) {
            updateStatusText.text = formatUpdateStatusLine("尚未檢查更新")
        }

        importButton.isEnabled = !busy
        extractButton.isEnabled = !busy
        addPhraseButton.isEnabled = !busy
        importPhraseButton.isEnabled = !busy
        clearPhraseButton.isEnabled = !busy && phrases.isNotEmpty()

        if (TouchTelemetryLogger.isDebuggable(this)) {
            val enabled = TouchTelemetryLogger.isEnabled(this)
            val stats = TouchTelemetryLogger.readStats(this)
            val kb = stats.sizeBytes / 1024.0

            telemetryCard?.background = GradientDrawable().apply {
                setColor(Color.parseColor(if (enabled) "#FEF2F2" else "#FFFBEB"))
                cornerRadius = dp(12).toFloat()
                setStroke(dp(2), Color.parseColor(if (enabled) "#DC2626" else "#D97706"))
            }
            telemetryBadgeText?.apply {
                text = if (enabled) {
                    "● 偵錯紀錄開啟中！正在紀錄按鍵與上字內容（測完請立即停止）"
                } else {
                    "○ 目前狀態：已關閉（預設安全狀態）"
                }
                setTextColor(Color.parseColor(if (enabled) "#991B1B" else "#78350F"))
                background = GradientDrawable().apply {
                    setColor(Color.parseColor(if (enabled) "#FEE2E2" else "#FEF3C7"))
                    cornerRadius = dp(8).toFloat()
                }
            }
            telemetryStatusText?.text = String.format(
                "本機已存紀錄：%d 筆（%.1f KB）｜正式發佈版自動鎖定停用。",
                stats.lineCount,
                kb,
            )
            telemetryToggleButton?.apply {
                text = if (enabled) {
                    "立即停止開發人員偵錯紀錄"
                } else {
                    "開啟開發人員偵錯紀錄（預設關閉）"
                }
                setTextColor(if (enabled) Color.WHITE else Color.parseColor("#7C2D12"))
                background = GradientDrawable().apply {
                    setColor(if (enabled) Color.parseColor("#DC2626") else Color.WHITE)
                    cornerRadius = dp(10).toFloat()
                    if (!enabled) setStroke(dp(1), Color.parseColor("#D97706"))
                }
            }
            telemetryClearButton?.isEnabled = stats.lineCount > 0
        }
    }

    private var settingsVoiceManager: VoiceInputManager? = null

    private fun testVoiceFromSettings() {
        settingsVoiceManager?.destroy()
        val mgr = VoiceInputManager(
            context = this,
            onListeningChanged = { active ->
                mainHandler.post {
                    if (active) showMessage("正在收音中，請開始說話…")
                    refreshStatus()
                }
            },
            onTextRecognized = { text ->
                mainHandler.post {
                    showMessage("語音測試成功：$text")
                    refreshStatus()
                }
            },
            onSwitchVoiceIme = { _, _ -> false },
            onStatusMessage = { msg ->
                mainHandler.post {
                    if (msg.isNotEmpty()) showMessage("語音狀態：$msg")
                    refreshStatus()
                }
            },
        )
        settingsVoiceManager = mgr
        awaitingSettingsVoiceDialog = true
        mgr.toggle(simplified = false)
        refreshStatus()
    }

    private fun testSystemVoiceDialogFromSettings() {
        settingsVoiceManager?.destroy()
        val mgr = VoiceInputManager(
            context = this,
            onListeningChanged = { _ -> mainHandler.post { refreshStatus() } },
            onTextRecognized = { text ->
                mainHandler.post {
                    showMessage("系統語音視窗測試成功：$text")
                    refreshStatus()
                }
            },
            onSwitchVoiceIme = { _, _ -> false },
            onStatusMessage = { msg ->
                mainHandler.post {
                    if (msg.isNotEmpty()) showMessage("語音狀態：$msg")
                    refreshStatus()
                }
            },
        )
        settingsVoiceManager = mgr
        awaitingSettingsVoiceDialog = true
        mgr.launchSystemVoiceDialog(simplified = false)
        refreshStatus()
    }

    private fun formatUpdateStatusLine(detail: String): String {
        val current = AppUpdater.getCurrentVersionName(this)
        return "目前版本：v$current\n來源：GitHub（${AppUpdater.GITHUB_OWNER}/${AppUpdater.GITHUB_REPO}）\n狀態：$detail"
    }

    private fun maybeAutoCheckUpdate() {
        val prefs = getSharedPreferences(ShanjieImeService.PREFS_NAME, MODE_PRIVATE)
        val enabled = prefs.getBoolean(AppUpdater.PREF_AUTO_CHECK_UPDATE, AppUpdater.DEFAULT_AUTO_CHECK_UPDATE)
        val lastMs = prefs.getLong(AppUpdater.PREF_LAST_UPDATE_CHECK_MS, 0L)
        if (AppUpdater.shouldAutoCheck(enabled, lastMs, System.currentTimeMillis())) {
            checkForUpdates(manual = false)
        }
    }

    private fun checkForUpdates(manual: Boolean) {
        if (updateBusy) return
        updateBusy = true
        checkUpdateButton.isEnabled = false
        installUpdateButton.isEnabled = false
        updateStatusText.text = formatUpdateStatusLine("正在連線 GitHub 檢查最新版本…")
        if (manual) showMessage("正在檢查是否有新版本…")

        val currentVersion = AppUpdater.getCurrentVersionName(this)
        ioExecutor.execute {
            val result = AppUpdater.checkLatestRelease(currentVersion)
            mainHandler.post {
                updateBusy = false
                checkUpdateButton.isEnabled = true
                // Only a completed check counts toward the 24h interval; a transient
                // failure must not suppress the next auto-check for a day.
                if (result !is UpdateCheckResult.Error) {
                    getSharedPreferences(ShanjieImeService.PREFS_NAME, MODE_PRIVATE)
                        .edit()
                        .putLong(AppUpdater.PREF_LAST_UPDATE_CHECK_MS, System.currentTimeMillis())
                        .apply()
                }
                when (result) {
                    is UpdateCheckResult.UpdateAvailable -> {
                        val rel = result.release
                        latestAvailableRelease = rel
                        val sizeText = if (rel.apkSizeBytes > 0L) "（${AppUpdater.formatBytes(rel.apkSizeBytes)}）" else ""
                        val notesPreview = rel.releaseNotes
                            .lineSequence()
                            .map { it.trim() }
                            .filter { it.isNotEmpty() }
                            .take(3)
                            .joinToString("\n")
                        val detail = buildString {
                            append("發現新版本 v${rel.versionName}$sizeText！")
                            if (notesPreview.isNotEmpty()) {
                                append("\n更新內容：\n")
                                append(notesPreview)
                            }
                        }
                        updateStatusText.text = formatUpdateStatusLine(detail)
                        if (rel.apkDownloadUrl != null) {
                            installUpdateButton.text = "下載並安裝 v${rel.versionName}$sizeText"
                            installUpdateButton.visibility = View.VISIBLE
                            installUpdateButton.isEnabled = true
                        } else {
                            installUpdateButton.visibility = View.GONE
                        }
                        showMessage("發現新版嘸界輸入法 v${rel.versionName}，可點下方按鈕直接下載更新。")
                    }
                    is UpdateCheckResult.UpToDate -> {
                        latestAvailableRelease = null
                        installUpdateButton.visibility = View.GONE
                        updateStatusText.text = formatUpdateStatusLine("目前已是最新版本（v${result.currentVersion}）。")
                        if (manual) showMessage("目前已是最新版本 v${result.currentVersion}。")
                    }
                    is UpdateCheckResult.Error -> {
                        latestAvailableRelease = null
                        installUpdateButton.visibility = View.GONE
                        updateStatusText.text = formatUpdateStatusLine(result.message)
                        if (manual) showMessage(result.message)
                    }
                }
            }
        }
    }

    private fun downloadAndInstallRelease(release: ReleaseInfo) {
        if (updateBusy) return
        updateBusy = true
        checkUpdateButton.isEnabled = false
        installUpdateButton.isEnabled = false
        updateStatusText.text = formatUpdateStatusLine("正在下載 v${release.versionName} 安裝檔…")
        showMessage("開始下載 v${release.versionName}，檔案較大請稍候…")

        ioExecutor.execute {
            val outcome = runCatching {
                AppUpdater.downloadApk(this, release) { downloaded, total ->
                    mainHandler.post {
                        val pct = if (total > 0L) "（${(downloaded * 100L / total).coerceIn(0L, 100L)}%）" else ""
                        val totalStr = if (total > 0L) " / ${AppUpdater.formatBytes(total)}" else ""
                        updateStatusText.text = formatUpdateStatusLine(
                            "下載中：${AppUpdater.formatBytes(downloaded)}$totalStr $pct",
                        )
                    }
                }
            }
            mainHandler.post {
                updateBusy = false
                checkUpdateButton.isEnabled = true
                installUpdateButton.isEnabled = true
                outcome.fold(
                    onSuccess = { apkFile ->
                        launchApkInstaller(apkFile)
                    },
                    onFailure = { err ->
                        val msg = "下載失敗：${err.message ?: err.javaClass.simpleName}"
                        updateStatusText.text = formatUpdateStatusLine(msg)
                        showMessage(msg)
                    },
                )
            }
        }
    }

    private fun launchApkInstaller(apkFile: File) {
        when (val res = AppUpdater.installApk(this, apkFile)) {
            ApkInstallResult.NeedsInstallPermission -> {
                pendingInstallApk = apkFile
                val msg = "請在系統頁面開啟「允許安裝未知應用程式」，返回後將自動繼續安裝。"
                updateStatusText.text = formatUpdateStatusLine(msg)
                showMessage(msg)
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName"),
                )
                runCatching { startActivity(intent) }.onFailure {
                    showMessage("無法開啟安裝權限設定，請手動至系統設定允許嘸界輸入法安裝更新。")
                }
            }
            ApkInstallResult.PromptLaunched -> {
                val msg = "安裝檔已準備就緒，請在系統彈窗中點選「更新」。"
                updateStatusText.text = formatUpdateStatusLine(msg)
                showMessage(msg)
            }
            is ApkInstallResult.Error -> {
                updateStatusText.text = formatUpdateStatusLine(res.message)
                showMessage(res.message)
            }
        }
    }

    private fun openGoogleSpeechInPlayStore() {
        val market = Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=com.google.android.tts"))
        val web = Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.tts"))
        runCatching { startActivity(market) }.onFailure {
            runCatching { startActivity(web) }.onFailure {
                showMessage("無法開啟 Play 商店，請手動在商店搜尋「Google 語音服務 (Speech Services by Google)」。")
            }
        }
    }

    private fun setBusy(isBusy: Boolean, statusMsg: String?) {
        busy = isBusy
        importButton.isEnabled = !isBusy
        clearButton.isEnabled = !isBusy && tableStore.isImported()
        extractButton.isEnabled = !isBusy
        addPhraseButton.isEnabled = !isBusy
        importPhraseButton.isEnabled = !isBusy
        clearPhraseButton.isEnabled = !isBusy && userPhraseStore.loadPhrases().isNotEmpty()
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
        LinearLayout.LayoutParams.WRAP_CONTENT,
    ).apply { bottomMargin = dp(12) }

    private fun buttonParams() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        dp(48),
    ).apply { bottomMargin = dp(10) }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
