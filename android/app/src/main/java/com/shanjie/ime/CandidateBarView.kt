package com.shanjie.ime

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

class CandidateBarView(context: Context) : LinearLayout(context) {
    var onCandidateClick: ((Int) -> Unit)? = null
    var onImportBannerClick: (() -> Unit)? = null

    private val bannerView: TextView
    private val preeditView: TextView
    private val scrollView: HorizontalScrollView
    private val candidateRow: LinearLayout

    init {
        orientation = HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Color.parseColor("#ECEFF4"))
        val padH = dp(8)
        setPadding(padH, dp(4), padH, dp(4))
        minimumHeight = dp(48)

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

        addView(bannerView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        addView(preeditView, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(scrollView, LayoutParams(0, LayoutParams.MATCH_PARENT, 1f))
    }

    fun render(state: UiState) {
        if (state.showImportBanner) {
            bannerView.visibility = View.VISIBLE
            bannerView.text = "尚未匯入 liu.cin，點此前往匯入"
            bannerView.isClickable = true
            preeditView.visibility = View.GONE
            scrollView.visibility = View.GONE
            return
        }

        if (!state.engineReady) {
            bannerView.visibility = View.VISIBLE
            bannerView.text = "善解引擎載入中…"
            bannerView.isClickable = false
            preeditView.visibility = View.GONE
            scrollView.visibility = View.GONE
            return
        }

        bannerView.visibility = View.GONE
        preeditView.visibility = if (state.preedit.isNotEmpty()) View.VISIBLE else View.GONE
        preeditView.text = state.preedit
        scrollView.visibility = View.VISIBLE

        candidateRow.removeAllViews()
        state.candidates.forEachIndexed { idx, word ->
            val tv = TextView(context).apply {
                text = "${idx + 1}. $word"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                setTextColor(if (idx == 0) Color.parseColor("#111827") else Color.parseColor("#374151"))
                typeface = if (idx == 0) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
                setPadding(dp(12), dp(6), dp(12), dp(6))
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
