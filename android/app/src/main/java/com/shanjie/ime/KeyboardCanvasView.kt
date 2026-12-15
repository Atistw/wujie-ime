package com.shanjie.ime

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration

class KeyboardCanvasView(context: Context) : View(context) {
    var onKeyAction: ((KeyAction) -> Unit)? = null
    var onGlobeLongPress: (() -> Unit)? = null

    private var mode: KeyboardMode = KeyboardMode.ALPHA
    private var shifted: Boolean = false
    private var keys: List<KeySpec> = emptyList()
    private var activeKey: KeySpec? = null
    private var globeLongPressed: Boolean = false

    private val bgColor = Color.parseColor("#D8DEE9")
    private val keyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val funcKeyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#C2CAD8") }
    private val pressedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#93C5FD") }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.parseColor("#111827")
        textAlign = Paint.Align.CENTER
    }
    private val rect = RectF()
    private val keyMarginHPx = dp(2.5f)
    private val keyMarginVPx = dp(3.5f)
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

    fun updateMode(mode: KeyboardMode, shifted: Boolean) {
        if (this.mode == mode && this.shifted == shifted) return
        this.mode = mode
        this.shifted = shifted
        rebuildKeys()
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = MeasureSpec.getSize(widthMeasureSpec)
        val desiredHeight = dp(276f).toInt()
        setMeasuredDimension(width, resolveSize(desiredHeight, heightMeasureSpec))
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        rebuildKeys()
    }

    private fun rebuildKeys() {
        keys = KeyboardLayout.buildKeys(mode, shifted, width.toFloat(), height.toFloat())
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        canvas.drawColor(bgColor)
        val charTextSize = dp(21f)
        val funcTextSize = dp(17f)

        for (k in keys) {
            rect.set(
                k.left + keyMarginHPx,
                k.top + keyMarginVPx,
                k.right - keyMarginHPx,
                k.bottom - keyMarginVPx,
            )
            val paint = when {
                k == activeKey -> pressedPaint
                k.isFunctional -> funcKeyPaint
                else -> keyPaint
            }
            canvas.drawRoundRect(rect, cornerRadiusPx, cornerRadiusPx, paint)
            labelPaint.textSize = if (k.isFunctional || k.label.length > 1) funcTextSize else charTextSize
            val fm = labelPaint.fontMetrics
            val baselineOffset = -(fm.ascent + fm.descent) * 0.5f
            val cx = (rect.left + rect.right) * 0.5f
            val cy = (rect.top + rect.bottom) * 0.5f + baselineOffset
            canvas.drawText(k.label, cx, cy, labelPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelPendingRunnables()
                globeLongPressed = false
                activeKey = KeyboardLayout.hitTest(keys, event.x, event.y)
                when (activeKey?.action) {
                    KeyAction.Globe -> postDelayed(globeLongPressRunnable, longPressTimeoutMs)
                    KeyAction.Backspace -> postDelayed(backspaceRepeatRunnable, longPressTimeoutMs)
                    else -> Unit
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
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
                val released = KeyboardLayout.hitTest(keys, event.x, event.y) ?: activeKey
                val skipGlobeTap = globeLongPressed && released?.action == KeyAction.Globe
                activeKey = null
                globeLongPressed = false
                invalidate()
                if (released != null && !skipGlobeTap) {
                    onKeyAction?.invoke(released.action)
                }
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                cancelPendingRunnables()
                activeKey = null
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
