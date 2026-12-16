package com.shanjie.ime

import kotlin.math.hypot
import kotlin.math.roundToInt

data class CalibrationSample(
    val targetChar: Char,
    val row: Int,
    val isRightHalf: Boolean,
    val dxNorm: Float,
    val dyNorm: Float,
)

data class TouchCalibration(
    val enabled: Boolean = false,
    val sampleCount: Int = 0,
    val row0DyNorm: Float = 0f,
    val row1DyNorm: Float = 0f,
    val row2DyNorm: Float = 0f,
    val leftDxNorm: Float = 0f,
    val rightDxNorm: Float = 0f,
    val updatedAtMs: Long = 0L,
) {
    val isActive: Boolean
        get() = enabled && sampleCount >= MIN_SAMPLES

    fun rowDy(row: Int): Float = when (row) {
        0 -> row0DyNorm
        1 -> row1DyNorm
        else -> row2DyNorm
    }

    /**
     * Compensate raw touch point (x, y) on the ALPHA keyboard using this user's
     * personal blind-typing offset profile. Functional bottom row is untouched.
     */
    fun applyToPoint(keys: List<KeySpec>, x: Float, y: Float): Pair<Float, Float> {
        if (!isActive || keys.isEmpty()) return x to y

        val rowCenters = FloatArray(3) { Float.NaN }
        var row0Top = Float.MAX_VALUE
        var row2Bottom = Float.MIN_VALUE
        var keyW = 0f
        var keyH = 0f
        var minX = Float.MAX_VALUE
        var maxX = Float.MIN_VALUE

        for (k in keys) {
            val act = k.action as? KeyAction.CharKey ?: continue
            val r = rowIndexOf(act.ch)
            if (r < 0) continue
            if (rowCenters[r].isNaN()) {
                rowCenters[r] = (k.top + k.bottom) * 0.5f
            }
            if (r == 0 && k.top < row0Top) row0Top = k.top
            if (r == 2 && k.bottom > row2Bottom) row2Bottom = k.bottom
            if (keyW == 0f) {
                keyW = (k.right - k.left).coerceAtLeast(1f)
                keyH = (k.bottom - k.top).coerceAtLeast(1f)
            }
            if (k.left < minX) minX = k.left
            if (k.right > maxX) maxX = k.right
        }

        if (keyW <= 0f || rowCenters.any { it.isNaN() }) return x to y
        // Keep the bottom functional row (Space, Enter, 123, Globe) strictly unaffected.
        if (y < row0Top - keyH * 0.15f || y >= row2Bottom) return x to y

        val dyNorm = when {
            y <= rowCenters[0] -> row0DyNorm
            y <= rowCenters[1] -> {
                val t = ((y - rowCenters[0]) / (rowCenters[1] - rowCenters[0]).coerceAtLeast(1f)).coerceIn(0f, 1f)
                row0DyNorm * (1f - t) + row1DyNorm * t
            }
            y <= rowCenters[2] -> {
                val t = ((y - rowCenters[1]) / (rowCenters[2] - rowCenters[1]).coerceAtLeast(1f)).coerceIn(0f, 1f)
                row1DyNorm * (1f - t) + row2DyNorm * t
            }
            else -> row2DyNorm
        }

        val midX = (minX + maxX) * 0.5f
        val blendHalf = ((maxX - minX) * 0.10f).coerceAtLeast(1f)
        val dxNorm = when {
            x <= midX - blendHalf -> leftDxNorm
            x >= midX + blendHalf -> rightDxNorm
            else -> {
                val t = ((x - (midX - blendHalf)) / (2f * blendHalf)).coerceIn(0f, 1f)
                leftDxNorm * (1f - t) + rightDxNorm * t
            }
        }

        val cx = (x - dxNorm * keyW).coerceIn(minX, maxX - 0.5f)
        val cy = (y - dyNorm * keyH).coerceIn(row0Top + 0.5f, row2Bottom - 0.5f)
        return cx to cy
    }

    fun formatSummary(): String {
        if (sampleCount < MIN_SAMPLES) return "尚未配適（使用預設幾何判定）"
        fun fmtY(v: Float): String {
            val pct = (v * 100f).roundToInt()
            return when {
                pct >= 2 -> "偏下 +$pct%"
                pct <= -2 -> "偏上 $pct%"
                else -> "居中"
            }
        }
        fun fmtX(v: Float): String {
            val pct = (v * 100f).roundToInt()
            return when {
                pct >= 2 -> "偏右 +$pct%"
                pct <= -2 -> "偏左 $pct%"
                else -> "居中"
            }
        }
        val state = if (enabled) "已啟用" else "已暫停"
        return "$state（$sampleCount 鍵）｜上排 ${fmtY(row0DyNorm)}・中排 ${fmtY(row1DyNorm)}・下排 ${fmtY(row2DyNorm)}｜左手 ${fmtX(leftDxNorm)}・右手 ${fmtX(rightDxNorm)}"
    }

    companion object {
        const val MIN_SAMPLES = 12
        const val MAX_OFFSET_NORM = 0.35f
        const val SHRINKAGE = 0.78f
        const val OUTLIER_MAX_RADIUS = 1.6f

        private const val ROW0 = "qwertyuiop"
        private const val ROW1 = "asdfghjkl"
        private const val ROW2 = "zxcvbnm"
        private const val RIGHT_HALF = "yuiophjklnm"

        /** 30-key balanced blind-typing sequence covering all 26 letters across both thumbs. */
        val PROMPT_SEQUENCE: List<Char> = listOf(
            'q', 'p', 'a', 'l', 'z',
            'w', 'o', 's', 'k', 'x',
            'e', 'i', 'd', 'j', 'c',
            'r', 'u', 'f', 'h', 'v',
            't', 'y', 'g', 'b', 'n',
            'm', 'q', 'o', 'a', 'p',
        )

        fun rowIndexOf(ch: Char): Int = when (ch.lowercaseChar()) {
            in ROW0 -> 0
            in ROW1 -> 1
            in ROW2 -> 2
            else -> -1
        }

        fun isRightHalf(ch: Char): Boolean = ch.lowercaseChar() in RIGHT_HALF

        fun recordSample(targetChar: Char, keys: List<KeySpec>, rawX: Float, rawY: Float): CalibrationSample? {
            val row = rowIndexOf(targetChar)
            if (row < 0) return null
            val targetKey = keys.firstOrNull { k ->
                (k.action as? KeyAction.CharKey)?.ch?.lowercaseChar() == targetChar.lowercaseChar()
            } ?: return null
            val kw = (targetKey.right - targetKey.left).coerceAtLeast(1f)
            val kh = (targetKey.bottom - targetKey.top).coerceAtLeast(1f)
            val cx = (targetKey.left + targetKey.right) * 0.5f
            val cy = (targetKey.top + targetKey.bottom) * 0.5f
            val dxNorm = (rawX - cx) / kw
            val dyNorm = (rawY - cy) / kh
            if (hypot(dxNorm, dyNorm) > OUTLIER_MAX_RADIUS) return null
            return CalibrationSample(
                targetChar = targetChar.lowercaseChar(),
                row = row,
                isRightHalf = isRightHalf(targetChar),
                dxNorm = dxNorm,
                dyNorm = dyNorm,
            )
        }

        fun fit(samples: List<CalibrationSample>, nowMs: Long = System.currentTimeMillis()): TouchCalibration? {
            val valid = samples.filter { hypot(it.dxNorm, it.dyNorm) <= OUTLIER_MAX_RADIUS }
            if (valid.size < MIN_SAMPLES) return null

            val globalDy = trimmedMean(valid.map { it.dyNorm })
            fun fitRowDy(r: Int): Float {
                val list = valid.filter { it.row == r }.map { it.dyNorm }
                val raw = if (list.size >= 3) trimmedMean(list) else globalDy
                return (raw * SHRINKAGE).coerceIn(-MAX_OFFSET_NORM, MAX_OFFSET_NORM)
            }
            fun fitHalfDx(right: Boolean): Float {
                val list = valid.filter { it.isRightHalf == right }.map { it.dxNorm }
                val raw = if (list.size >= 4) trimmedMean(list) else 0f
                return (raw * SHRINKAGE).coerceIn(-MAX_OFFSET_NORM, MAX_OFFSET_NORM)
            }

            return TouchCalibration(
                enabled = true,
                sampleCount = valid.size,
                row0DyNorm = fitRowDy(0),
                row1DyNorm = fitRowDy(1),
                row2DyNorm = fitRowDy(2),
                leftDxNorm = fitHalfDx(false),
                rightDxNorm = fitHalfDx(true),
                updatedAtMs = nowMs,
            )
        }

        private fun trimmedMean(values: List<Float>): Float {
            if (values.isEmpty()) return 0f
            val sorted = values.sorted()
            val trim = if (sorted.size >= 6) (sorted.size * 0.15f).toInt().coerceAtLeast(1) else 0
            val slice = sorted.subList(trim, sorted.size - trim)
            return if (slice.isEmpty()) sorted[sorted.size / 2] else slice.sum() / slice.size
        }
    }
}
