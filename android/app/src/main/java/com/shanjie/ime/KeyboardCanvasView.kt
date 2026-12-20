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

data class TouchDispatchSnapshot(
    val hit: TouchHit?,
    val downX: Float,
    val downY: Float,
    val upX: Float,
    val upY: Float,
    val swipeDir: SwipeDirection,
)

class KeyboardCanvasView(context: Context) : View(context) {
    var onKeyAction: ((KeyAction) -> Unit)? = null
    var onTouchAction: ((KeyAction, TouchDispatchSnapshot) -> Unit)? = null
    var onPointerOverlap: ((activeLabel: String, secondLabel: String, x: Float, y: Float) -> Unit)? = null
    var onGlobeLongPress: (() -> Unit)? = null
    var onCalibrationTap: ((rawX: Float, rawY: Float, keys: List<KeySpec>) -> Unit)? = null

    private var mode: KeyboardMode = KeyboardMode.ALPHA
    private var shifted: Boolean = false
    private var englishMode: Boolean = false
    private var keys: List<KeySpec> = emptyList()
    private var nextKeyWeights: FloatArray? = null
    private var hitboxScale: Float = 1f
    private var calibration: TouchCalibration? = null
    private var highlightedChar: Char? = null

    private var activePointerId: Int = MotionEvent.INVALID_POINTER_ID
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
    private val highlightPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#2563EB") }
    private val highlightLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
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

    private fun dispatchAction(action: KeyAction, snapshot: TouchDispatchSnapshot) {
        val cb = onTouchAction
        if (cb != null) {
            cb.invoke(action, snapshot)
        } else {
            onKeyAction?.invoke(action)
        }
    }

    private val backspaceRepeatRunnable = object : Runnable {
        override fun run() {
            if (activeKey?.action == KeyAction.Backspace) {
                dispatchAction(
                    KeyAction.Backspace,
                    TouchDispatchSnapshot(downHit, downX, downY, downX, downY, SwipeDirection.NONE),
                )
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

    fun updateHitboxScale(scale: Float) {
        hitboxScale = scale.coerceIn(0f, 1f)
    }

    fun updateCalibration(cal: TouchCalibration?) {
        calibration = cal
    }

    fun setHighlightedChar(ch: Char?) {
        if (highlightedChar == ch) return
        highlightedChar = ch
        invalidate()
    }

    fun currentKeys(): List<KeySpec> = keys

    fun refreshOrientation() {
        requestLayout()
        invalidate()
    }

    private fun activeCalibration(): TouchCalibration? =
        if (mode == KeyboardMode.ALPHA) calibration else null

    private fun isLandscape(): Boolean =
        resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    private fun screenHeightDp(): Float {
        val dm = resources.displayMetrics
        return dm.heightPixels / dm.density.coerceAtLeast(1f)
    }

    var heightScale: Float = 1f
        set(v) { val n = v.coerceIn(0.6f, 1.8f); if (n != field) { field = n; requestLayout() } }

    fun baseHeightPx(): Int = dp(KeyboardLayout.computeDimensions(isLandscape(), screenHeightDp()).keyboardHeightDp).toInt()

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val dims = KeyboardLayout.computeDimensions(isLandscape(), screenHeightDp())
        val desiredHeight = (dp(dims.keyboardHeightDp) * heightScale).toInt()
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
        val hl = highlightedChar?.lowercaseChar()

        for (k in keys) {
            rect.set(
                k.left + keyMarginHPx,
                k.top + keyMarginVPx,
                k.right - keyMarginHPx,
                k.bottom - keyMarginVPx,
            )
            val isPressed = (k == activeKey)
            val isSwipingThis = isPressed && swipeDirection != SwipeDirection.NONE
            val isHighlighted = hl != null && (k.action as? KeyAction.CharKey)?.ch?.lowercaseChar() == hl
            val paint = when {
                isSwipingThis -> swipePressedPaint
                isPressed -> pressedPaint
                isHighlighted -> highlightPaint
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

            val textPaint = if (isHighlighted && !isPressed) highlightLabelPaint else labelPaint
            textPaint.textSize = if (k.isFunctional || k.label.length > 1) funcTextSize else charTextSize
            val fm = textPaint.fontMetrics
            val baselineOffset = -(fm.ascent + fm.descent) * 0.5f
            val cy = (rect.top + rect.bottom) * 0.5f + baselineOffset
            canvas.drawText(k.label, cx, cy, textPaint)

            if (!isHighlighted) {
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
    }

    private fun beginPointerPress(pointerId: Int, x: Float, y: Float) {
        cancelPendingRunnables()
        activePointerId = pointerId
        globeLongPressed = false
        downX = x
        downY = y
        swipeDirection = SwipeDirection.NONE
        val touchHit = KeyboardLayout.hitTestWithTouch(
            keys = keys,
            rawX = x,
            rawY = y,
            nextKeyWeights = nextKeyWeights,
            hitboxScale = hitboxScale,
            calibration = activeCalibration(),
        )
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
    }

    private fun clearPointerState() {
        cancelPendingRunnables()
        activePointerId = MotionEvent.INVALID_POINTER_ID
        activeKey = null
        downKey = null
        downHit = null
        swipeDirection = SwipeDirection.NONE
        globeLongPressed = false
        invalidate()
    }

    private fun commitActivePointer(upX: Float, upY: Float) {
        cancelPendingRunnables()
        val dk = downKey
        val dh = downHit
        val dir = swipeDirection
        val startX = downX
        val startY = downY
        val cal = activeCalibration()
        val releasedHit = if (dk != null && (dk.swipeUpChar != null || dk.swipeDownChar != null)) {
            dh
        } else {
            KeyboardLayout.hitTestWithTouch(
                keys = keys,
                rawX = upX,
                rawY = upY,
                nextKeyWeights = nextKeyWeights,
                hitboxScale = hitboxScale,
                calibration = cal,
            ) ?: dh
        }
        val released = releasedHit?.key ?: activeKey
        val skipGlobeTap = globeLongPressed && released?.action == KeyAction.Globe
        activePointerId = MotionEvent.INVALID_POINTER_ID
        activeKey = null
        downKey = null
        downHit = null
        swipeDirection = SwipeDirection.NONE
        globeLongPressed = false
        invalidate()

        val calCb = onCalibrationTap
        if (calCb != null) {
            calCb.invoke(startX, startY, keys)
            return
        }

        val snap = TouchDispatchSnapshot(
            hit = releasedHit,
            downX = startX,
            downY = startY,
            upX = upX,
            upY = upY,
            swipeDir = dir,
        )
        if (dk != null && dir == SwipeDirection.UP && dk.swipeUpChar != null) {
            dispatchAction(KeyAction.DirectChar(dk.swipeUpChar), snap)
        } else if (dk != null && dir == SwipeDirection.DOWN && dk.swipeDownChar != null) {
            dispatchAction(KeyAction.DirectChar(dk.swipeDownChar), snap)
        } else if (released != null && !skipGlobeTap) {
            val act = released.action
            if (act is KeyAction.CharKey && releasedHit != null && releasedHit.altChar != null) {
                dispatchAction(KeyAction.CharKey(act.ch, releasedHit.altChar, releasedHit.altRatio), snap)
            } else {
                dispatchAction(act, snap)
            }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val swipeThresholdPx = dp(if (isLandscape()) 16f else 22f)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                beginPointerPress(event.getPointerId(0), event.x, event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (activePointerId == MotionEvent.INVALID_POINTER_ID) return true
                val idx = event.findPointerIndex(activePointerId)
                if (idx < 0) return true
                val mx = event.getX(idx)
                val my = event.getY(idx)
                val dk = downKey
                if (dk != null && (dk.swipeUpChar != null || dk.swipeDownChar != null)) {
                    val dir = KeyboardLayout.detectSwipe(dk, mx - downX, my - downY, swipeThresholdPx)
                    if (dir != swipeDirection || activeKey != dk) {
                        swipeDirection = dir
                        activeKey = dk
                        invalidate()
                    }
                    return true
                }
                val moved = KeyboardLayout.hitTestWithTouch(
                    keys = keys,
                    rawX = mx,
                    rawY = my,
                    nextKeyWeights = null,
                    hitboxScale = 0f,
                    calibration = activeCalibration(),
                )?.key
                if (moved != activeKey) {
                    cancelPendingRunnables()
                    activeKey = moved
                    invalidate()
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                val newIdx = event.actionIndex
                if (newIdx >= 0 && newIdx < event.pointerCount) {
                    val newId = event.getPointerId(newIdx)
                    val px = event.getX(newIdx)
                    val py = event.getY(newIdx)
                    val second = KeyboardLayout.hitTest(keys, px, py)
                    if (activePointerId != MotionEvent.INVALID_POINTER_ID) {
                        val prevLabel = activeKey?.label ?: downKey?.label ?: ""
                        onPointerOverlap?.invoke(prevLabel, second?.label ?: "", px, py)
                        val prevIdx = event.findPointerIndex(activePointerId)
                        val prevUpX = if (prevIdx >= 0) event.getX(prevIdx) else downX
                        val prevUpY = if (prevIdx >= 0) event.getY(prevIdx) else downY
                        // Multi-touch rollover: immediately commit first thumb and hand off to second thumb.
                        commitActivePointer(prevUpX, prevUpY)
                    }
                    beginPointerPress(newId, px, py)
                }
                return true
            }
            MotionEvent.ACTION_POINTER_UP -> {
                val upIdx = event.actionIndex
                if (upIdx >= 0 && upIdx < event.pointerCount) {
                    val upId = event.getPointerId(upIdx)
                    if (upId == activePointerId) {
                        commitActivePointer(event.getX(upIdx), event.getY(upIdx))
                    }
                }
                return true
            }
            MotionEvent.ACTION_UP -> {
                val upId = event.getPointerId(0)
                if (upId == activePointerId) {
                    commitActivePointer(event.x, event.y)
                } else {
                    clearPointerState()
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                clearPointerState()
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
