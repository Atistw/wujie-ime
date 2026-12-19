package com.shanjie.ime

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

class CandidateBarView(context: Context) : LinearLayout(context) {
    var onCandidateClick: ((Int) -> Unit)? = null
    var onImportBannerClick: (() -> Unit)? = null
    var onToggleEnglishMode: (() -> Unit)? = null
    var onToggleSimplified: (() -> Unit)? = null
    var onPasteClick: (() -> Unit)? = null
    var onVoiceClick: (() -> Unit)? = null
    var onToggleFloating: (() -> Unit)? = null
    var onToggleSoftKeyboard: (() -> Unit)? = null

    private val bannerView: TextView
    private val preeditView: TextView
    private val scrollView: HorizontalScrollView
    private val candidateRow: LinearLayout
    private val actionContainer: LinearLayout
    private val englishBtn: TextView
    private val simplifiedBtn: TextView
    private val pasteBtn: TextView
    private val voiceBtn: TextView
    private val keyboardBtn: TextView
    private val floatBtn: TextView
    private var lastState: UiState? = null

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Color.parseColor("#ECEFF4"))

        bannerView = TextView(context).apply {
            text = "尚未匯入 liu.cin，點此前往匯入"
            setTextColor(Color.parseColor("#8A4B08"))
            setBackgroundColor(Color.parseColor("#FFF4D6"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { onImportBannerClick?.invoke() }
        }

        preeditView = TextView(context).apply {
            setTextColor(Color.parseColor("#1D4ED8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.MONOSPACE
            setPadding(dp(6), dp(4), dp(10), dp(4))
            visibility = View.GONE
        }

        candidateRow = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        scrollView = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            addView(
                candidateRow,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT),
            )
        }

        englishBtn = TextView(context).apply {
            text = "中"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9), dp(4), dp(9), dp(4))
            setOnClickListener { onToggleEnglishMode?.invoke() }
        }

        simplifiedBtn = TextView(context).apply {
            text = "繁"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            setPadding(dp(9), dp(4), dp(9), dp(4))
            setOnClickListener { onToggleSimplified?.invoke() }
        }

        pasteBtn = TextView(context).apply {
            text = "貼上"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#1F2937"))
            background = makeActionPillBg(active = false)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            setOnClickListener { onPasteClick?.invoke() }
        }

        voiceBtn = TextView(context).apply {
            text = "語音"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#1F2937"))
            background = makeActionPillBg(active = false)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            setOnClickListener { onVoiceClick?.invoke() }
        }

        floatBtn = TextView(context).apply {
            text = "浮"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#1F2937"))
            background = makeActionPillBg(active = false)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            setOnClickListener { onToggleFloating?.invoke() }
        }

        keyboardBtn = TextView(context).apply {
            text = "鍵盤"
            gravity = Gravity.CENTER
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Color.parseColor("#1F2937"))
            background = makeActionPillBg(active = false)
            setPadding(dp(9), dp(4), dp(9), dp(4))
            visibility = View.GONE
            setOnClickListener { onToggleSoftKeyboard?.invoke() }
        }

        actionContainer = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                englishBtn,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(4)
                },
            )
            addView(
                simplifiedBtn,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(4)
                },
            )
            addView(
                pasteBtn,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(4)
                },
            )
            addView(
                voiceBtn,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(4)
                },
            )
            addView(
                floatBtn,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(4)
                },
            )
            addView(
                keyboardBtn,
                LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                    marginStart = dp(4)
                },
            )
        }

        addView(bannerView, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        addView(preeditView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(scrollView, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
        addView(actionContainer, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        updateEnglishStyle(false)
        updateSimplifiedStyle(false)
        updateVoiceStyle(false)
        refreshOrientation()
    }

    private fun makeActionPillBg(active: Boolean): GradientDrawable = GradientDrawable().apply {
        setColor(if (active) Color.parseColor("#1D4ED8") else Color.parseColor("#D8DEE9"))
        cornerRadius = dp(6).toFloat()
    }

    private fun updateEnglishStyle(englishMode: Boolean) {
        englishBtn.text = if (englishMode) "英" else "中"
        englishBtn.setTextColor(if (englishMode) Color.WHITE else Color.parseColor("#1F2937"))
        englishBtn.background = makeActionPillBg(active = englishMode)
    }

    private fun updateSimplifiedStyle(simplified: Boolean) {
        simplifiedBtn.text = if (simplified) "简" else "繁"
        simplifiedBtn.setTextColor(if (simplified) Color.WHITE else Color.parseColor("#1F2937"))
        simplifiedBtn.background = makeActionPillBg(active = simplified)
    }

    private fun updateVoiceStyle(listening: Boolean) {
        voiceBtn.text = if (listening) "停止" else "語音"
        voiceBtn.setTextColor(if (listening) Color.WHITE else Color.parseColor("#1F2937"))
        voiceBtn.background = GradientDrawable().apply {
            setColor(if (listening) Color.parseColor("#DC2626") else Color.parseColor("#D8DEE9"))
            cornerRadius = dp(6).toFloat()
        }
    }

    fun setFloating(floating: Boolean) {
        floatBtn.text = if (floating) "固" else "浮"
        floatBtn.setTextColor(if (floating) Color.WHITE else Color.parseColor("#1F2937"))
        floatBtn.background = makeActionPillBg(active = floating)
    }

    fun setCompactHardwareMode(compact: Boolean) {
        keyboardBtn.visibility = if (compact) View.VISIBLE else View.GONE
        floatBtn.visibility = if (compact) View.GONE else View.VISIBLE
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    fun refreshOrientation() {
        val landscape = isLandscape()
        val dm = resources.displayMetrics
        val screenHeightDp = dm.heightPixels / dm.density.coerceAtLeast(1f)
        val dims = KeyboardLayout.computeDimensions(landscape, screenHeightDp)
        minimumHeight = dp(dims.candidateBarHeightDp)
        val padH = dp(8)
        val padV = dp(if (landscape) 2 else 4)
        setPadding(padH, padV, padH, padV)
        val btnTextSp = if (landscape) 12f else 13f
        val btnPadV = dp(if (landscape) 2 else 4)
        englishBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, btnTextSp)
        englishBtn.setPadding(dp(9), btnPadV, dp(9), btnPadV)
        simplifiedBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, btnTextSp)
        simplifiedBtn.setPadding(dp(9), btnPadV, dp(9), btnPadV)
        pasteBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, btnTextSp)
        pasteBtn.setPadding(dp(9), btnPadV, dp(9), btnPadV)
        voiceBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, btnTextSp)
        voiceBtn.setPadding(dp(9), btnPadV, dp(9), btnPadV)
        floatBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, btnTextSp)
        floatBtn.setPadding(dp(9), btnPadV, dp(9), btnPadV)
        keyboardBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, btnTextSp)
        keyboardBtn.setPadding(dp(9), btnPadV, dp(9), btnPadV)
        lastState?.let { render(it) }
        requestLayout()
    }

    fun render(state: UiState) {
        lastState = state
        updateEnglishStyle(state.englishMode)
        updateSimplifiedStyle(state.simplified)
        updateVoiceStyle(state.voiceListening)

        if (state.showImportBanner) {
            bannerView.visibility = View.VISIBLE
            bannerView.text = "尚未匯入 liu.cin，點此前往匯入"
            bannerView.isClickable = true
            preeditView.visibility = View.GONE
            scrollView.visibility = View.GONE
            actionContainer.visibility = View.VISIBLE
            return
        }

        if (!state.engineReady) {
            bannerView.visibility = View.VISIBLE
            bannerView.text = "嘸界引擎載入中…"
            bannerView.isClickable = false
            preeditView.visibility = View.GONE
            scrollView.visibility = View.GONE
            actionContainer.visibility = View.VISIBLE
            return
        }

        bannerView.visibility = View.GONE
        preeditView.visibility = if (state.preedit.isNotEmpty()) View.VISIBLE else View.GONE
        preeditView.text = state.preedit
        scrollView.visibility = View.VISIBLE
        actionContainer.visibility = View.VISIBLE

        val landscape = isLandscape()
        val candTextSp = if (landscape) 16f else 19f
        val candPadV = dp(if (landscape) 2 else 6)

        candidateRow.removeAllViews()
        if (state.candidates.isEmpty() && state.preedit.isEmpty() && state.voiceNotice.isNotEmpty()) {
            val noticeTv = TextView(context).apply {
                text = state.voiceNotice
                setTextSize(TypedValue.COMPLEX_UNIT_SP, if (landscape) 12f else 13f)
                setTextColor(Color.parseColor("#B45309"))
                setPadding(dp(8), candPadV, dp(8), candPadV)
                gravity = Gravity.CENTER_VERTICAL
            }
            candidateRow.addView(noticeTv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }
        state.candidates.forEachIndexed { idx, word ->
            val tv = TextView(context).apply {
                text = if (state.isPrediction) word else "${idx + 1}. $word"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, candTextSp)
                setTextColor(
                    when {
                        state.isPrediction -> Color.parseColor("#1E3A8A")
                        idx == 0 -> Color.parseColor("#111827")
                        else -> Color.parseColor("#374151")
                    },
                )
                typeface = if (!state.isPrediction && idx == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setPadding(dp(12), candPadV, dp(12), candPadV)
                gravity = Gravity.CENTER
                setOnClickListener { onCandidateClick?.invoke(idx) }
            }
            candidateRow.addView(tv, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT))
        }
        scrollView.scrollTo(0, 0)
    }

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), resources.displayMetrics).toInt()
}
