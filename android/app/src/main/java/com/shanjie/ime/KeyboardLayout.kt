package com.shanjie.ime

enum class KeyboardMode {
    ALPHA,
    SYMBOLS,
}

sealed interface KeyAction {
    data class CharKey(val ch: Char) : KeyAction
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
) {
    fun contains(x: Float, y: Float): Boolean =
        x >= left && x < right && y >= top && y < bottom
}

object KeyboardLayout {
    private val alphaRow1 = listOf('q', 'w', 'e', 'r', 't', 'y', 'u', 'i', 'o', 'p')
    private val alphaRow2 = listOf('a', 's', 'd', 'f', 'g', 'h', 'j', 'k', 'l')
    private val alphaRow3 = listOf('z', 'x', 'c', 'v', 'b', 'n', 'm')

    private val symRow1 = listOf('1', '2', '3', '4', '5', '6', '7', '8', '9', '0')
    private val symRow2 = listOf('，', '。', '、', '？', '！', '：', '；', '「', '」', '-')
    private val symRow3 = listOf('/', '@', '#', '(', ')', '+', '*')

    private data class WeightedKey(
        val label: String,
        val action: KeyAction,
        val weight: Float = 1f,
        val isFunctional: Boolean = false,
    )

    fun buildKeys(
        mode: KeyboardMode,
        shifted: Boolean,
        widthPx: Float,
        heightPx: Float,
    ): List<KeySpec> {
        if (widthPx <= 0f || heightPx <= 0f) return emptyList()
        val rows: List<List<WeightedKey>> = when (mode) {
            KeyboardMode.ALPHA -> listOf(
                alphaRow1.map { c ->
                    val display = if (shifted) c.uppercaseChar() else c
                    WeightedKey(display.toString(), KeyAction.CharKey(display))
                },
                alphaRow2.map { c ->
                    val display = if (shifted) c.uppercaseChar() else c
                    WeightedKey(display.toString(), KeyAction.CharKey(display))
                },
                buildList {
                    add(WeightedKey(if (shifted) "⇧" else "shift", KeyAction.Shift, weight = 1.5f, isFunctional = true))
                    alphaRow3.forEach { c ->
                        val display = if (shifted) c.uppercaseChar() else c
                        add(WeightedKey(display.toString(), KeyAction.CharKey(display)))
                    }
                    add(WeightedKey("⌫", KeyAction.Backspace, weight = 1.5f, isFunctional = true))
                },
                listOf(
                    WeightedKey("123", KeyAction.ToggleMode, weight = 1.35f, isFunctional = true),
                    WeightedKey("🌐", KeyAction.Globe, weight = 1.15f, isFunctional = true),
                    WeightedKey(",", KeyAction.CharKey(','), weight = 0.9f),
                    WeightedKey("空白", KeyAction.Space, weight = 4.0f),
                    WeightedKey(".", KeyAction.CharKey('.'), weight = 0.9f),
                    WeightedKey("↵", KeyAction.Enter, weight = 1.7f, isFunctional = true),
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
                    WeightedKey("ABC", KeyAction.ToggleMode, weight = 1.35f, isFunctional = true),
                    WeightedKey("🌐", KeyAction.Globe, weight = 1.15f, isFunctional = true),
                    WeightedKey(",", KeyAction.CharKey(','), weight = 0.9f),
                    WeightedKey("空白", KeyAction.Space, weight = 4.0f),
                    WeightedKey(".", KeyAction.CharKey('.'), weight = 0.9f),
                    WeightedKey("↵", KeyAction.Enter, weight = 1.7f, isFunctional = true),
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
                    ),
                )
                x = right
            }
        }
        return result
    }

    fun hitTest(keys: List<KeySpec>, x: Float, y: Float): KeySpec? {
        if (keys.isEmpty()) return null
        keys.firstOrNull { it.contains(x, y) }?.let { return it }
        return keys.minByOrNull { k ->
            val cx = (k.left + k.right) * 0.5f
            val cy = (k.top + k.bottom) * 0.5f
            val dx = x - cx
            val dy = y - cy
            dx * dx + dy * dy
        }
    }
}
