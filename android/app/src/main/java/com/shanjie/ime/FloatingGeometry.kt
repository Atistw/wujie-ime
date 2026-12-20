package com.shanjie.ime

import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

data class IRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

object FloatingGeometry {
    fun clamp(fx: Float, fy: Float): Pair<Float, Float> =
        Pair(if (fx.isFinite()) fx.coerceIn(0f, 1f) else 0.5f,
            if (fy.isFinite()) fy.coerceIn(0f, 1f) else 1f)

    fun boxRect(usable: IRect, boxW: Int, boxH: Int, fx: Float, fy: Float): IRect {
        val (x, y) = clamp(fx, fy)
        val dx = usable.width - boxW
        val dy = usable.height - boxH
        val left = usable.left + (dx * if (dx < 0) 0.5f else x).roundToInt()
        val top = usable.top + (dy * if (dy < 0) 0.5f else y).roundToInt()
        return IRect(left, top, left + boxW, top + boxH)
    }

    fun fractionFromDrag(usable: IRect, boxW: Int, boxH: Int, left: Int, top: Int): Pair<Float, Float> {
        val dx = usable.width - boxW
        val dy = usable.height - boxH
        // ponytail: Oversized axes cannot move, so use the centered fraction as for zero range.
        return clamp(if (dx <= 0) 0.5f else (left.toLong() - usable.left).toFloat() / dx,
            if (dy <= 0) 0.5f else (top.toLong() - usable.top).toFloat() / dy)
    }

    fun touchRegionRect(box: IRect): IRect = box.copy()

    fun widthFor(usableW: Int, minPx: Int, fw: Float): Int {
        val f = if (fw.isFinite()) fw.coerceIn(0.4f, 1f) else 0.86f
        return min(usableW, max(minPx, (usableW * f).roundToInt()))
    }

    fun floatWidth(usableW: Int, minPx: Int): Int =
        min(usableW, max(minPx, (usableW * 0.70f).roundToInt()))
}
