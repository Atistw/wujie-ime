package com.shanjie.ime

import kotlin.math.abs
import kotlin.math.hypot

enum class KeyboardMode {
    ALPHA,
    SYMBOLS,
}

enum class SwipeDirection {
    NONE,
    UP,
    DOWN,
}

data class KeyboardDimensions(
    val keyboardHeightDp: Float,
    val candidateBarHeightDp: Int,
    val extraBottomBufferDp: Float,
)

sealed interface KeyAction {
    data class CharKey(val ch: Char, val altCh: Char? = null, val altRatio: Float = 0f) : KeyAction
    data class DirectChar(val ch: Char) : KeyAction
    data object Shift : KeyAction
    data object Backspace : KeyAction
    data object ToggleMode : KeyAction
    data object Globe : KeyAction
    data object Space : KeyAction
    data object Enter : KeyAction
}

data class KeySpec(
    val label: String,
    val action: KeyAction,
    val left: Float,
    val top: Float,
    val right: Float,
    val bottom: Float,
    val isFunctional: Boolean = false,
    val swipeUpChar: Char? = null,
    val swipeDownChar: Char? = null,
) {
    fun contains(x: Float, y: Float): Boolean =
        x >= left && x < right && y >= top && y < bottom
}

data class TouchHit(
    val key: KeySpec,
    val altChar: Char? = null,
    val altRatio: Float = 0f,
)

object KeyboardLayout {
    private val alphaRow1 = listOf('q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p')
    private val alphaRow2 = listOf('a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l')
    private val alphaRow3 = listOf('z', 'x', 'c', 'v', 'b', 'n', 'm')

    private val row1SwipeUp = listOf('1', '2', '3', '4', '5', '6', '7', '8', '9', '0')
    private val row1SwipeDown = listOf('!', '@', '#', '$', '%', '^', '&', '*', '(', ')')
    private val row2SwipeDown = listOf('，', '。', '、', '？', '！', '：', '；', '「', '」')
    private val row3SwipeDown = listOf('-', '_', '+', '=', '/', '"', '\'')

    private val symRow1 = listOf('1', '2', '3', '4', '5', '6', '7', '8', '9', '0')
    private val symRow2 = listOf('，', '。', '、', '？', '！', '：', '；', '「', '」', '-')
    private val symRow3 = listOf('/', '@', '#', '(', ')', '+', '*')

    private data class WeightedKey(
        val label: String,
        val action: KeyAction,
        val weight: Float = 1f,
        val isFunctional: Boolean = false,
        val swipeUpChar: Char? = null,
        val swipeDownChar: Char? = null,
    )

    fun computeDimensions(isLandscape: Boolean, screenHeightDp: Float): KeyboardDimensions {
        if (!isLandscape) {
            return KeyboardDimensions(
                keyboardHeightDp = 276f,
                candidateBarHeightDp = 48,
                extraBottomBufferDp = 40f,
            )
        }
        val kbHeight = (screenHeightDp * 0.38f).coerceIn(124f, 160f)
        val extraBottom = if (screenHeightDp >= 500f) 28f else 12f
        return KeyboardDimensions(
            keyboardHeightDp = kbHeight,
            candidateBarHeightDp = 34,
            extraBottomBufferDp = extraBottom,
        )
    }

    fun detectSwipe(
        key: KeySpec,
        dx: Float,
        dy: Float,
        thresholdPx: Float,
    ): SwipeDirection {
        if (abs(dy) < thresholdPx || abs(dy) < abs(dx)) return SwipeDirection.NONE
        return when {
            dy <= -thresholdPx && key.swipeUpChar != null -> SwipeDirection.UP
            dy >= thresholdPx && key.swipeDownChar != null -> SwipeDirection.DOWN
            else -> SwipeDirection.NONE
        }
    }

    fun buildKeys(
        mode: KeyboardMode,
        shifted: Boolean,
        widthPx: Float,
        heightPx: Float,
        englishMode: Boolean = false,
    ): List<KeySpec> {
        if (widthPx <= 0f || heightPx <= 0f) return emptyList()
        val rows: List<List<WeightedKey>> = when (mode) {
            KeyboardMode.ALPHA -> listOf(
                alphaRow1.mapIndexed { idx, c ->
                    val display = if (shifted) c.uppercaseChar() else c
                    WeightedKey(
                        label = display.toString(),
                        action = KeyAction.CharKey(display),
                        swipeUpChar = row1SwipeUp[idx],
                        swipeDownChar = row1SwipeDown[idx],
                    )
                },
                alphaRow2.mapIndexed { idx, c ->
                    val display = if (shifted) c.uppercaseChar() else c
                    WeightedKey(
                        label = display.toString(),
                        action = KeyAction.CharKey(display),
                        swipeDownChar = row2SwipeDown[idx],
                    )
                },
                buildList {
                    add(WeightedKey(if (shifted) "⇧" else "shift", KeyAction.Shift, weight = 1.5f, isFunctional = true))
                    alphaRow3.forEachIndexed { idx, c ->
                        val display = if (shifted) c.uppercaseChar() else c
                        add(
                            WeightedKey(
                                label = display.toString(),
                                action = KeyAction.CharKey(display),
                                swipeDownChar = row3SwipeDown[idx],
                            ),
                        )
                    }
                    add(WeightedKey("⌫", KeyAction.Backspace, weight = 1.5f, isFunctional = true))
                },
                listOf(
                    WeightedKey("123", KeyAction.ToggleMode, weight = 1.55f, isFunctional = true),
                    WeightedKey(",", KeyAction.CharKey(','), weight = 1.15f),
                    WeightedKey(if (englishMode) "ENG" else "空白", KeyAction.Space, weight = 4.5f),
                    WeightedKey(".", KeyAction.CharKey('.'), weight = 1.15f),
                    WeightedKey("↵", KeyAction.Enter, weight = 1.65f, isFunctional = true),
                ),
            )
            KeyboardMode.SYMBOLS -> listOf(
                symRow1.map { c -> WeightedKey(c.toString(), KeyAction.CharKey(c)) },
                symRow2.map { c -> WeightedKey(c.toString(), KeyAction.CharKey(c)) },
                buildList {
                    add(WeightedKey("'", KeyAction.CharKey('\''), weight = 1.25f))
                    symRow3.forEach { c -> add(WeightedKey(c.toString(), KeyAction.CharKey(c))) }
                    add(WeightedKey("⌫", KeyAction.Backspace, weight = 1.75f, isFunctional = true))
                },
                listOf(
                    WeightedKey("ABC", KeyAction.ToggleMode, weight = 1.55f, isFunctional = true),
                    WeightedKey(",", KeyAction.CharKey(','), weight = 1.15f),
                    WeightedKey("空白", KeyAction.Space, weight = 4.5f),
                    WeightedKey(".", KeyAction.CharKey('.'), weight = 1.15f),
                    WeightedKey("↵", KeyAction.Enter, weight = 1.65f, isFunctional = true),
                ),
            )
        }

        val rowHeight = heightPx / rows.size
        val result = ArrayList<KeySpec>(40)
        rows.forEachIndexed { rowIdx, row ->
            val top = rowIdx * rowHeight
            val bottom = if (rowIdx == rows.lastIndex) heightPx else (rowIdx + 1) * rowHeight
            val totalWeight = row.sumOf { it.weight.toDouble() }.toFloat()
            val inset = if (mode == KeyboardMode.ALPHA && rowIdx == 1) widthPx * 0.05f else 0f
            val usableWidth = widthPx - inset * 2f
            var x = inset
            row.forEachIndexed { colIdx, item ->
                val w = usableWidth * (item.weight / totalWeight)
                val right = if (colIdx == row.lastIndex) widthPx - inset else x + w
                result.add(
                    KeySpec(
                        label = item.label,
                        action = item.action,
                        left = x,
                        top = top,
                        right = right,
                        bottom = bottom,
                        isFunctional = item.isFunctional,
                        swipeUpChar = item.swipeUpChar,
                        swipeDownChar = item.swipeDownChar,
                    ),
                )
                x = right
            }
        }
        return result
    }

    const val LIU_ROOT_KEYS = "abcdefghijklmnopqrstuvwxyz,.'[]"
    private const val MAX_HITBOX_BOOST = 0.35f
    private const val DEAD_CENTER_RATIO = 0.25f
    private const val AMBIGUOUS_ZONE_RATIO = 0.30f
    private const val ALT_RATIO_MIN = 0.45f

    fun rootKeyIndex(ch: Char): Int = LIU_ROOT_KEYS.indexOf(ch.lowercaseChar())

    fun hitTest(keys: List<KeySpec>, x: Float, y: Float): KeySpec? =
        hitTestWithTouch(keys, x, y, null)?.key

    fun hitTestWithTouch(
        keys: List<KeySpec>,
        x: Float,
        y: Float,
        nextKeyWeights: FloatArray? = null,
    ): TouchHit? {
        if (keys.isEmpty()) return null
        val geo = keys.firstOrNull { it.contains(x, y) } ?: keys.minByOrNull { k ->
            val cx = (k.left + k.right) * 0.5f
            val cy = (k.top + k.bottom) * 0.5f
            val dx = x - cx
            val dy = y - cy
            dx * dx + dy * dy
        } ?: return null

        val hasWeights = nextKeyWeights != null &&
            nextKeyWeights.size == LIU_ROOT_KEYS.length &&
            nextKeyWeights.any { it > 0f }

        val primary = if (hasWeights && geo.action is KeyAction.CharKey) {
            applyDynamicHitbox(keys, geo, x, y, nextKeyWeights!!)
        } else {
            geo
        }

        val pAction = primary.action
        if (pAction !is KeyAction.CharKey) {
            return TouchHit(primary)
        }
        val pw = (primary.right - primary.left).coerceAtLeast(1f)
        val ph = (primary.bottom - primary.top).coerceAtLeast(1f)
        val pcx = (primary.left + primary.right) * 0.5f
        val pcy = (primary.top + primary.bottom) * 0.5f
        val normDist = hypot((x - pcx) / pw, (y - pcy) / ph)
        if (normDist <= AMBIGUOUS_ZONE_RATIO) {
            return TouchHit(primary)
        }

        val dPrimary = hypot(x - pcx, y - pcy)
        var bestAltChar: Char? = null
        var bestAltDist = Float.MAX_VALUE
        for (k in keys) {
            if (k === primary) continue
            val act = k.action as? KeyAction.CharKey ?: continue
            if (act.ch.lowercaseChar() == pAction.ch.lowercaseChar()) continue
            val cx = (k.left + k.right) * 0.5f
            val cy = (k.top + k.bottom) * 0.5f
            val d = hypot(x - cx, y - cy)
            if (d < bestAltDist) {
                bestAltDist = d
                bestAltChar = act.ch
            }
        }
        if (bestAltChar != null && bestAltDist > 0f && bestAltDist <= pw * 1.45f) {
            val ratio = (dPrimary / bestAltDist).coerceIn(0f, 1f)
            if (ratio >= ALT_RATIO_MIN) {
                return TouchHit(primary, altChar = bestAltChar, altRatio = ratio)
            }
        }
        return TouchHit(primary)
    }

    private fun applyDynamicHitbox(
        keys: List<KeySpec>,
        geo: KeySpec,
        x: Float,
        y: Float,
        weights: FloatArray,
    ): KeySpec {
        val gw = (geo.right - geo.left).coerceAtLeast(1f)
        val gh = (geo.bottom - geo.top).coerceAtLeast(1f)
        val gcx = (geo.left + geo.right) * 0.5f
        val gcy = (geo.top + geo.bottom) * 0.5f
        val geoChar = (geo.action as? KeyAction.CharKey)?.ch ?: return geo
        val geoIdx = rootKeyIndex(geoChar)
        val geoWeight = if (geoIdx >= 0) weights[geoIdx].coerceIn(0f, 1f) else 0f

        val inDeadCenter = abs(x - gcx) <= gw * DEAD_CENTER_RATIO && abs(y - gcy) <= gh * DEAD_CENTER_RATIO
        // Never override a deliberate dead-center tap on a legal continuation key.
        if (inDeadCenter && geoWeight > 0f) {
            return geo
        }

        var bestKey = geo
        var bestEffDist = hypot(x - gcx, y - gcy) - gw * MAX_HITBOX_BOOST * geoWeight
        val maxReach = gw * 1.25f

        for (k in keys) {
            val act = k.action as? KeyAction.CharKey ?: continue
            val idx = rootKeyIndex(act.ch)
            if (idx < 0) continue
            val w = weights[idx].coerceIn(0f, 1f)
            if (w <= 0f) continue
            val cx = (k.left + k.right) * 0.5f
            val cy = (k.top + k.bottom) * 0.5f
            val rawDist = hypot(x - cx, y - cy)
            if (rawDist > maxReach) continue
            val effDist = rawDist - gw * MAX_HITBOX_BOOST * w
            if (effDist < bestEffDist) {
                bestEffDist = effDist
                bestKey = k
            }
        }
        return bestKey
    }
}
