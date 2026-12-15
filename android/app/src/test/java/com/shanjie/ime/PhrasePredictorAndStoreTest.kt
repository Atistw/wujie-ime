package com.shanjie.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.nio.charset.StandardCharsets

class PhrasePredictorAndStoreTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun userPhraseStoreAddImportDeduplicateAndClear() {
        val store = UserPhraseStore(tmp.root)
        assertEquals(0, store.loadPhrases().size)

        val added = store.addPhrases("早安, 早餐，早點\n單\n早安")
        assertEquals(3, added)
        assertEquals(listOf("早安", "早餐", "早點"), store.loadPhrases())

        val stream = ByteArrayInputStream("# comment\n早午餐\n早安\n早班車\t100\n".toByteArray(StandardCharsets.UTF_8))
        val imported = store.importFromStream(stream)
        assertEquals(2, imported)
        val all = store.loadPhrases()
        assertTrue(all.contains("早午餐"))
        assertTrue(all.contains("早班車"))

        store.clear()
        assertEquals(0, store.loadPhrases().size)
    }

    @Test
    fun predictorLoadsMcbpmfLexiconAndRanksUserPhrasesFirst() {
        val lexFile = tmp.newFile("mcbpmf-data.txt")
        lexFile.writeText(
            "ㄗㄠˇ-ㄅㄠˋ 早報 -5.8\n" +
                "ㄗㄠˇ-ㄉㄧㄢˇ 早點 -5.1\n" +
                "ㄗㄠˇ-ㄕㄤˋ 早上 -3.2\n",
            StandardCharsets.UTF_8,
        )
        val idx = PhrasePredictor.loadLexiconIndex(lexFile)
        val predictor = PhrasePredictor(userPhrases = listOf("早茶"), lexiconIndex = idx)
        val suggestions = predictor.predict("早")
        assertEquals("早茶", suggestions.first().display)
        assertEquals("茶", suggestions.first().completion)
        assertTrue(suggestions.any { it.display == "早點" && it.completion == "點" })
        assertTrue(suggestions.any { it.display == "早上" && it.completion == "上" })
    }

    @Test
    fun traditionalToSimplifiedFallbackConvertsCommonChars() {
        assertEquals("简体软体早点贴上", TraditionalToSimplified.convertFallback("簡體軟體早點貼上"))
        assertEquals("台湾蓝牙键盘词库", TraditionalToSimplified.convertFallback("臺灣藍牙鍵盤詞庫"))
    }
}
