package com.shanjie.ime

import java.io.File
import java.nio.charset.StandardCharsets

data class PhraseSuggestion(
    val display: String,
    val completion: String,
)

class PhrasePredictor(
    userPhrases: List<String> = emptyList(),
    lexiconIndex: Map<String, List<String>> = emptyMap(),
) {
    companion object {
        private const val MAX_PER_PREFIX = 16
        private const val MAX_LEXICON_WORD_LEN = 4

        /**
         * Built-in everyday Traditional Chinese phrases so prediction works immediately
         * even before the full lexicon finishes loading.
         */
        val BUILTIN_PHRASES: List<String> = listOf(
            "早安", "早餐", "早點", "早上", "早起", "早就", "早期", "早班", "早報",
            "午安", "午餐", "午休", "午飯", "下午",
            "晚安", "晚餐", "晚上", "晚點", "晚會",
            "你好", "您好", "你們", "謝謝", "感謝", "不客氣", "對不起", "不好意思", "沒關係",
            "請問", "麻煩", "辛苦了", "沒問題", "好的", "收到", "了解", "確認", "完成",
            "今天", "明天", "昨天", "今年", "明年", "去年", "目前", "現在", "之後", "以前",
            "時間", "地點", "會議", "報告", "專案", "進度", "處理", "安排", "準備", "討論",
            "問題", "方案", "建議", "系統", "資料", "檔案", "設定", "功能", "測試", "更新",
            "可以", "需要", "應該", "已經", "沒有", "不是", "這個", "那個", "什麼", "怎麼",
            "因為", "所以", "但是", "如果", "雖然", "而且", "或者", "另外", "以及", "關於",
            "大家", "我們", "他們", "自己", "一起", "一下", "一點", "一定", "一直", "一般",
            "公司", "部門", "同事", "客戶", "主管", "老闆", "團隊", "合作", "支援", "協助",
            "電話", "手機", "電腦", "網路", "訊息", "郵件", "簡訊", "附件", "連結", "密碼",
            "天氣", "吃飯", "喝水", "咖啡", "休息", "回家", "出門", "上班", "下班", "加油",
        )

        /**
         * Build a prefix index from the extracted mcbpmf-data.txt lexicon file.
         * Format per line: "<bopomofo> <word> <log_prob>"
         */
        fun loadLexiconIndex(mcbpmfFile: File): Map<String, List<String>> {
            if (!mcbpmfFile.isFile) return emptyMap()
            val scoredByPrefix = HashMap<String, MutableList<Pair<String, Float>>>(8192)
            val seenWords = HashSet<String>(65536)

            runCatching {
                mcbpmfFile.bufferedReader(StandardCharsets.UTF_8).useLines { lines ->
                    for (line in lines) {
                        val sp1 = line.indexOf(' ')
                        if (sp1 <= 0) continue
                        val sp2 = line.indexOf(' ', sp1 + 1)
                        if (sp2 <= sp1 + 1) continue
                        val word = line.substring(sp1 + 1, sp2)
                        if (word.length < 2 || word.length > MAX_LEXICON_WORD_LEN) continue
                        if (!isCjkWord(word)) continue
                        val prob = line.substring(sp2 + 1).trim().toFloatOrNull() ?: continue
                        if (prob < -6.2f) continue
                        if (!seenWords.add(word)) continue

                        val p1 = word.substring(0, 1)
                        scoredByPrefix.getOrPut(p1) { ArrayList(8) }.add(word to prob)
                        if (word.length >= 3) {
                            val p2 = word.substring(0, 2)
                            scoredByPrefix.getOrPut(p2) { ArrayList(4) }.add(word to prob)
                        }
                    }
                }
            }

            val result = HashMap<String, List<String>>(scoredByPrefix.size)
            for ((prefix, list) in scoredByPrefix) {
                list.sortByDescending { it.second }
                val top = list.take(MAX_PER_PREFIX).map { it.first }
                result[prefix] = top
            }
            return result
        }

        private fun isCjkWord(word: String): Boolean {
            for (ch in word) {
                val code = ch.code
                val isCjk = (code in 0x4E00..0x9FFF) || (code in 0x3400..0x4DBF)
                if (!isCjk) return false
            }
            return true
        }
    }

    @Volatile
    private var userIndex: Map<String, List<String>> = buildIndex(userPhrases)

    private val builtinIndex: Map<String, List<String>> = buildIndex(BUILTIN_PHRASES)

    @Volatile
    private var lexiconIndex: Map<String, List<String>> = lexiconIndex

    fun updateUserPhrases(phrases: List<String>) {
        userIndex = buildIndex(phrases)
    }

    fun updateLexiconIndex(index: Map<String, List<String>>) {
        lexiconIndex = index
    }

    /**
     * Predict follow-up phrases given the text immediately before cursor (e.g. just committed "早").
     * Checks 2-char suffix first, then 1-char suffix. User phrases always rank first.
     */
    fun predict(contextText: String, maxResults: Int = 12): List<PhraseSuggestion> {
        if (contextText.isEmpty() || maxResults <= 0) return emptyList()
        val trimmed = contextText.trimEnd()
        if (trimmed.isEmpty()) return emptyList()

        val out = ArrayList<PhraseSuggestion>(maxResults)
        val seenDisplay = HashSet<String>(maxResults * 2)

        val prefixes = buildList {
            if (trimmed.length >= 2) add(trimmed.takeLast(2))
            add(trimmed.takeLast(1))
        }

        val sources = listOf(userIndex, builtinIndex, lexiconIndex)
        for (prefix in prefixes) {
            for (src in sources) {
                val hits = src[prefix] ?: continue
                for (word in hits) {
                    if (word.length <= prefix.length) continue
                    if (seenDisplay.add(word)) {
                        out.add(
                            PhraseSuggestion(
                                display = word,
                                completion = word.substring(prefix.length),
                            ),
                        )
                        if (out.size >= maxResults) return out
                    }
                }
            }
        }
        return out
    }

    private fun buildIndex(phrases: List<String>): Map<String, List<String>> {
        if (phrases.isEmpty()) return emptyMap()
        val map = HashMap<String, MutableList<String>>()
        for (raw in phrases) {
            val word = raw.trim()
            if (word.length < 2) continue
            val maxPrefix = minOf(2, word.length - 1)
            for (len in 1..maxPrefix) {
                val prefix = word.substring(0, len)
                val bucket = map.getOrPut(prefix) { ArrayList() }
                if (word !in bucket) bucket.add(word)
            }
        }
        return map
    }
}
