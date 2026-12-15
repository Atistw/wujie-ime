package com.shanjie.ime

import android.content.Context
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

class KeyboardCanvasView(context: Context) : View(context) {
    var onKeyAction: ((KeyAction) -> Unit)? = null
    var onGlobeLongPress: (() -> Unit)? = null

    private var mode: KeyboardMode = KeyboardMode.ALPHA
    private var shifted: Boolean = false
    private var englishMode: Boolean = false
    private var keys: List<KeySpec> = emptyList()
    private var nextKeyWeights: FloatArray? = null
    private var activeKey: KeySpec? = null
    private var downKey: KeySpec? = null
    private var downHit: TouchHit? = null
    private var downX: Float = 0f
    private var downY: Float = 0f
    private var swipeDirection: SwipeDirection = SwipeDirection.NONE
    private var globeLongPressed: Boolean = false

    private val bgColor = Color.parseColor("#D8DEE9")
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val funcKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#C2CAD8") }
    private val pressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#93C5FD") }
    private val swipePressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#BFDBFE") }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#111827")
        textAlign = Paint.Align.CENTER
    }
    private val hintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#6B7280")
        textAlign = Paint.Align.RIGHT
    }
    private val activeHintPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#1D4ED8")
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val rect = RectF()
    private val keyMarginHPx = dp(2.5f)
    private val cornerRadiusPx = dp(6f)
    private val longPressTimeoutMs = ViewConfiguration.getLongPressTimeout().toLong()

    private val globeLongPressRunnable = Runnable {
        if (activeKey?.action == KeyAction.Globe) {
            globeLongPressed = true
            onGlobeLongPress?.invoke()
        }
    }

    private val backspaceRepeatRunnable = object : Runnable {
        override fun run() {
            if (activeKey?.action == KeyAction.Backspace) {
                onKeyAction?.invoke(KeyAction.Backspace)
                postDelayed(this, 65L)
            }
        }
    }

    fun updateMode(mode: KeyboardMode, shifted: Boolean, englishMode: Boolean = false) {
        if (this.mode == mode && this.shifted == shifted && this.englishMode == englishMode) return
        this.mode = mode
        this.shifted = shifted
        this.englishMode = englishMode
        rebuildKeys()
        invalidate()
    }

    fun updateNextKeyWeights(weights: FloatArray?) {
        nextKeyWeights = weights
    }

    fun refreshOrientation() {
        requestLayout()
        invalidate()
    }

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun screenHeightDp(): Float {
        val dm = resources.displayMetrics
        return dm.heightPixels / dm.density.coerceAtLeast(1f)
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val dims = KeyboardLayout.computeDimensions(isLandscape(), screenHeightDp())
        val desiredHeight = dp(dims.keyboardHeightDp).toInt()
        setMeasuredDimension(width, resolveSize(desiredHeight, heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildKeys()
    }

    private fun rebuildKeys() {
        keys = KeyboardLayout.buildKeys(mode, shifted, width.toFloat(), height.toFloat(), englishMode)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(bgColor)
        val landscape = isLandscape()
        val keyMarginVPx = dp(if (landscape) 2f else 3.5f)
        val charTextSize = dp(if (landscape) 16.5f else 21f)
        val funcTextSize = dp(if (landscape) 13.5f else 17f)
        val hintTextSize = dp(if (landscape) 8.5f else 10.5f)
        val hintPadH = dp(if (landscape) 3.5f else 4f)
        val hintPadV = dp(if (landscape) 1.5f else 2.5f)

        hintPaint.textSize = hintTextSize
        val hintFm = hintPaint.fontMetrics

        for (k in keys) {
            rect.set(
                k.left + keyMarginHPx,
                k.top + keyMarginVPx,
                k.right - keyMarginHPx,
                k.bottom - keyMarginVPx,
            )
            val isPressed = (k == activeKey)
            val isSwipingThis = isPressed && swipeDirection != SwipeDirection.NONE
            val paint = when {
                isSwipingThis -> swipePressedPaint
                isPressed -> pressedPaint
                k.isFunctional -> funcKeyPaint
                else -> keyPaint
            }
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, paint)

            val cx = (rect.left + rect.right) * 0.5f
            if (isSwipingThis) {
                val swipedChar = if (swipeDirection == SwipeDirection.UP) k.swipeUpChar else k.swipeDownChar
                if (swipedChar != null) {
                    activeHintPaint.textSize = charTextSize * 1.05f
                    val afm = activeHintPaint.fontMetrics
                    val cy = (rect.top + rect.bottom) * 0.5f - (afm.ascent + afm.descent) * 0.5f
                    canvas.drawText(swipedChar.toString(), cx, cy, activeHintPaint)
                    continue
                }
            }

            labelPaint.textSize = if (k.isFunctional || k.label.length > 1) funcTextSize else charTextSize
            val fm = labelPaint.fontMetrics
            val baselineOffset = -(fm.ascent + fm.descent) * 0.5f
            val cy = (rect.top + rect.bottom) * 0.5f + baselineOffset
            canvas.drawText(k.label, cx, cy, labelPaint)

            k.swipeUpChar?.let { upCh ->
                val yTop = rect.top + hintPadV - hintFm.ascent
                canvas.drawText(upCh.toString(), rect.right - hintPadH, yTop, hintPaint)
            }
            k.swipeDownChar?.let { downCh ->
                val yBot = rect.bottom - hintPadV - hintFm.descent
                canvas.drawText(downCh.toString(), rect.right - hintPadH, yBot, hintPaint)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val swipeThresholdPx = dp(if (isLandscape()) 16f else 22f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelPendingRunnables()
                globeLongPressed = false
                downX = event.x
                downY = event.y
                swipeDirection = SwipeDirection.NONE
                val touchHit = KeyboardLayout.hitTestWithTouch(keys, event.x, event.y, nextKeyWeights)
                val hit = touchHit?.key
                downHit = touchHit
                downKey = hit
                activeKey = hit
                when (activeKey?.action) {
                    KeyAction.Globe -> postDelayed(globeLongPressRunnable, longPressTimeoutMs)
                    KeyAction.Backspace -> postDelayed(backspaceRepeatRunnable, longPressTimeoutMs)
                    else -> Unit
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                val dk = downKey
                if (dk != null && (dk.swipeUpChar != null || dk.swipeDownChar != null)) {
                    val dir = KeyboardLayout.detectSwipe(dk, event.x - downX, event.y - downY, swipeThresholdPx)
                    if (dir != swipeDirection || activeKey != dk) {
                        swipeDirection = dir
                        activeKey = dk
                        invalidate()
                    }
                    return true
                }
                val moved = KeyboardLayout.hitTest(keys, event.x, event.y)
                if (moved != activeKey) {
                    cancelPendingRunnables()
                    activeKey = moved
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                cancelPendingRunnables()
                val dk = downKey
                val dh = downHit
                val dir = swipeDirection
                val releasedHit = if (dk != null && (dk.swipeUpChar != null || dk.swipeDownChar != null)) {
                    dh
                } else {
                    KeyboardLayout.hitTestWithTouch(keys, event.x, event.y, nextKeyWeights) ?: dh
                }
                val released = releasedHit?.key ?: activeKey
                val skipGlobeTap = globeLongPressed && released?.action == KeyAction.Globe
                activeKey = null
                downKey = null
                downHit = null
                swipeDirection = SwipeDirection.NONE
                globeLongPressed = false
                invalidate()

                if (dk != null && dir == SwipeDirection.UP && dk.swipeUpChar != null) {
                    onKeyAction?.invoke(KeyAction.DirectChar(dk.swipeUpChar))
                } else if (dk != null && dir == SwipeDirection.DOWN && dk.swipeDownChar != null) {
                    onKeyAction?.invoke(KeyAction.DirectChar(dk.swipeDownChar))
                } else if (released != null && !skipGlobeTap) {
                    val act = released.action
                    if (act is KeyAction.CharKey && releasedHit != null && releasedHit.altChar != null) {
                        onKeyAction?.invoke(KeyAction.CharKey(act.ch, releasedHit.altChar, releasedHit.altRatio))
                    } else {
                        onKeyAction?.invoke(act)
                    }
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelPendingRunnables()
                activeKey = null
                downKey = null
                downHit = null
                swipeDirection = SwipeDirection.NONE
                globeLongPressed = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun cancelPendingRunnables() {
        removeCallbacks(globeLongPressRunnable)
        removeCallbacks(backspaceRepeatRunnable)
    }

    private fun dp(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
}
