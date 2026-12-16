package com.shanjie.ime

import android.app.Activity
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

class TouchCalibrationActivity : Activity() {
    private lateinit var store: TouchCalibrationStore
    private lateinit var keyboardView: KeyboardCanvasView
    private lateinit var bottomWrapper: LinearLayout
    private lateinit var progressText: TextView
    private lateinit var groupText: TextView
    private lateinit var statusText: TextView
    private lateinit var resultCard: LinearLayout
    private lateinit var resultSummaryText: TextView
    private lateinit var applyButton: Button
    private lateinit var restartButton: Button

    private val sequence = TouchCalibration.PROMPT_SEQUENCE
    private val samples = mutableListOf<CalibrationSample>()
    private var currentIndex = 0
    private var fittedCalibration: TouchCalibration? = null
    private var insetLeft = 0
    private var insetRight = 0
    private var insetBottom = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        store = TouchCalibrationStore(this)
        setContentView(buildContentView())
        startSession()
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun buildContentView(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F3F5F8"))
        }

        val topPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(12))
            gravity = Gravity.CENTER_HORIZONTAL
        }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(this).apply {
            text = "盲打習慣配適"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1A1C1E"))
        }
        val cancelBtn = Button(this).apply {
            text = "取消"
            isAllCaps = false
            setTextColor(Color.parseColor("#374151"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E5E7EB"))
                cornerRadius = dp(8).toFloat()
            }
            setPadding(dp(14), dp(6), dp(14), dp(6))
            setOnClickListener { finish() }
        }
        headerRow.addView(title, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        headerRow.addView(cancelBtn, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        topPanel.addView(headerRow, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        val guideText = TextView(this).apply {
            text = "請用平常拿手機盲打的姿勢與速度，自然點按下方亮起的按鍵（不必刻意瞄準中心）。"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#4B5563"))
            setPadding(0, dp(10), 0, dp(12))
        }
        topPanel.addView(guideText, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        progressText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTypeface(null, Typeface.BOLD)
            setTextColor(Color.parseColor("#1D4ED8"))
            gravity = Gravity.CENTER
            setPadding(0, dp(6), 0, dp(6))
        }
        topPanel.addView(progressText)

        groupText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(Color.parseColor("#111827"))
            gravity = Gravity.CENTER
            setPadding(0, dp(8), 0, dp(8))
        }
        topPanel.addView(groupText)

        statusText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#6B7280"))
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, dp(10))
        }
        topPanel.addView(statusText)

        resultCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                setColor(Color.WHITE)
                cornerRadius = dp(12).toFloat()
                setStroke(dp(1), Color.parseColor("#D1D5DB"))
            }
            visibility = View.GONE
        }
        resultSummaryText = TextView(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setTextColor(Color.parseColor("#111827"))
            setPadding(0, 0, 0, dp(12))
        }
        applyButton = Button(this).apply {
            text = "套用這組個人配適"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1D4ED8"))
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener { applyAndFinish() }
        }
        restartButton = Button(this).apply {
            text = "重新測一輪"
            isAllCaps = false
            setTextColor(Color.parseColor("#1A1C1E"))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#E5E7EB"))
                cornerRadius = dp(8).toFloat()
            }
            setOnClickListener { startSession() }
        }
        resultCard.addView(resultSummaryText)
        resultCard.addView(applyButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(8) })
        resultCard.addView(restartButton, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        topPanel.addView(resultCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))

        root.addView(topPanel, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))

        keyboardView = KeyboardCanvasView(this).apply {
            updateMode(KeyboardMode.ALPHA, shifted = false, englishMode = false)
            onCalibrationTap = { rawX, rawY, keys -> handleCalibrationTap(rawX, rawY, keys) }
        }

        bottomWrapper = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#D8DEE9"))
            addView(keyboardView, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
            setOnApplyWindowInsetsListener { _, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val sys = insets.getInsets(WindowInsets.Type.navigationBars() or WindowInsets.Type.displayCutout())
                    insetLeft = sys.left
                    insetRight = sys.right
                    insetBottom = sys.bottom
                } else {
                    @Suppress("DEPRECATION")
                    insetLeft = insets.systemWindowInsetLeft
                    @Suppress("DEPRECATION")
                    insetRight = insets.systemWindowInsetRight
                    @Suppress("DEPRECATION")
                    insetBottom = insets.systemWindowInsetBottom
                }
                applyBottomPadding()
                insets
            }
        }
        root.addView(bottomWrapper, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        applyBottomPadding()
        bottomWrapper.post { bottomWrapper.requestApplyInsets() }
        return root
    }

    private fun applyBottomPadding() {
        val dm = resources.displayMetrics
        val screenHeightDp = dm.heightPixels / dm.density.coerceAtLeast(1f)
        val dims = KeyboardLayout.computeDimensions(isLandscape(), screenHeightDp)
        val extraBottomPx = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            dims.extraBottomBufferDp,
            dm,
        ).toInt()
        bottomWrapper.setPadding(insetLeft, 0, insetRight, insetBottom + extraBottomPx)
    }

    private fun startSession() {
        samples.clear()
        currentIndex = 0
        fittedCalibration = null
        resultCard.visibility = View.GONE
        keyboardView.visibility = View.VISIBLE
        statusText.text = "按完 30 鍵自動算出你的專屬觸控偏移"
        renderStep()
    }

    private fun renderStep() {
        val modeLabel = if (isLandscape()) "橫式" else "直式"
        if (currentIndex >= sequence.size) {
            keyboardView.setHighlightedChar(null)
            progressText.text = "完成 30 / 30 鍵（$modeLabel）"
            groupText.text = "配適完成"
            val fitted = TouchCalibration.fit(samples)
            fittedCalibration = fitted
            if (fitted != null) {
                statusText.text = "已分析你的指尖落點慣性，按下「套用」即刻生效"
                resultSummaryText.text = "分析結果（$modeLabel）：\n" + fitted.formatSummary() + "\n\n說明：數值已經過安全收斂，僅微調字母鍵判定中心，不影響鍵盤外觀與空白鍵。"
                applyButton.isEnabled = true
            } else {
                statusText.text = "有效樣本不足，請重新測一輪"
                resultSummaryText.text = "有效樣本僅 ${samples.size} 筆，請重試並依序點按亮起按鍵。"
                applyButton.isEnabled = false
            }
            resultCard.visibility = View.VISIBLE
            return
        }

        val target = sequence[currentIndex]
        keyboardView.setHighlightedChar(target)
        progressText.text = "第 ${currentIndex + 1} / ${sequence.size} 鍵（$modeLabel）"

        val groupStart = (currentIndex / 5) * 5
        val groupEnd = (groupStart + 5).coerceAtMost(sequence.size)
        val rendered = buildString {
            for (i in groupStart until groupEnd) {
                val ch = sequence[i].uppercaseChar()
                if (i > groupStart) append("  ")
                when {
                    i < currentIndex -> append("✓")
                    i == currentIndex -> append("[$ch]")
                    else -> append(ch)
                }
            }
        }
        groupText.text = rendered
    }

    private fun handleCalibrationTap(rawX: Float, rawY: Float, keys: List<KeySpec>) {
        if (currentIndex >= sequence.size) return
        val target = sequence[currentIndex]
        val sample = TouchCalibration.recordSample(target, keys, rawX, rawY)
        if (sample == null) {
            statusText.text = "落點離亮起的「${target.uppercaseChar()}」太遠，請再自然點按一次"
            return
        }
        samples.add(sample)
        currentIndex += 1
        statusText.text = "很好，保持平常盲打節奏繼續…"
        renderStep()
    }

    private fun applyAndFinish() {
        val cal = fittedCalibration ?: return
        store.save(isLandscape(), cal)
        Toast.makeText(this, "個人盲打配適已套用，切回鍵盤立即生效", Toast.LENGTH_LONG).show()
        finish()
    }

    private fun dp(v: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        v.toFloat(),
        resources.displayMetrics,
    ).toInt()
}
