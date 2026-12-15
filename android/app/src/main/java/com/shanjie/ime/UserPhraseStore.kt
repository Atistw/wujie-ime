package com.shanjie.ime

import java.io.File
import java.io.InputStream
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class UserPhraseStore(private val baseDir: File) {
    companion object {
        const val PHRASES_FILENAME = "user-phrases.txt"
        private const val MAX_PHRASE_LEN = 16
        private const val MAX_TOTAL_PHRASES = 20000
    }

    fun phraseFile(): File = File(baseDir, PHRASES_FILENAME)

    fun stamp(): TableStamp? = SettingsStatus.readTableStamp(phraseFile())

    fun loadPhrases(): List<String> {
        val file = phraseFile()
        if (!file.isFile) return emptyList()
        return runCatching {
            parseLines(file.readLines(StandardCharsets.UTF_8))
        }.getOrDefault(emptyList())
    }

    /**
     * Add one or more phrases separated by newline, comma, Chinese comma, or whitespace.
     * Returns the count of newly added unique phrases.
     */
    fun addPhrases(rawInput: String): Int {
        val incoming = splitInputTokens(rawInput)
        if (incoming.isEmpty()) return 0
        val existing = loadPhrases()
        val merged = LinkedHashSet<String>(existing.size + incoming.size)
        // Put newly added phrases at the front so user additions show up first in candidates.
        for (p in incoming) {
            if (merged.size >= MAX_TOTAL_PHRASES) break
            merged.add(p)
        }
        val beforeExistingCount = existing.toSet()
        var added = 0
        for (p in incoming) {
            if (p !in beforeExistingCount) added++
        }
        for (p in existing) {
            if (merged.size >= MAX_TOTAL_PHRASES) break
            merged.add(p)
        }
        writePhrases(merged.toList())
        return added
    }

    fun importFromStream(input: InputStream): Int {
        val text = input.bufferedReader(StandardCharsets.UTF_8).use { it.readText() }
        if (text.contains('\u0000')) {
            throw IllegalArgumentException("詞庫檔案含無效字元，請確認為 UTF-8 純文字檔")
        }
        val incoming = parseLines(text.lineSequence().toList())
        if (incoming.isEmpty()) return 0
        val existing = loadPhrases()
        val existingSet = existing.toSet()
        val merged = LinkedHashSet<String>(existing.size + incoming.size)
        var added = 0
        for (p in incoming) {
            if (merged.size >= MAX_TOTAL_PHRASES) break
            if (p !in existingSet && merged.add(p)) added++
        }
        for (p in existing) {
            if (merged.size >= MAX_TOTAL_PHRASES) break
            merged.add(p)
        }
        writePhrases(merged.toList())
        return added
    }

    fun clear() {
        phraseFile().delete()
    }

    private fun writePhrases(phrases: List<String>) {
        baseDir.mkdirs()
        val payload = if (phrases.isEmpty()) "" else phrases.joinToString("\n", postfix = "\n")
        writeAtomically(phraseFile().toPath()) { tmp -> Files.write(tmp, payload.toByteArray(StandardCharsets.UTF_8)) }
    }

    internal fun parseLines(lines: List<String>): List<String> {
        val result = LinkedHashSet<String>()
        for (raw in lines) {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed.startsWith("#")) continue
            // Allow "早安" or "早安	100" or "早安 早餐"
            val token = trimmed.split('\t', ' ').firstOrNull()?.trim().orEmpty()
            val cleaned = cleanPhrase(token)
            if (cleaned != null) {
                result.add(cleaned)
                if (result.size >= MAX_TOTAL_PHRASES) break
            }
        }
        return result.toList()
    }

    private fun splitInputTokens(rawInput: String): List<String> {
        val tokens = rawInput.split('\n', '\r', ',', '，', '、', ';', '；', '\t', ' ')
        val result = LinkedHashSet<String>()
        for (t in tokens) {
            val cleaned = cleanPhrase(t.trim())
            if (cleaned != null) result.add(cleaned)
        }
        return result.toList()
    }

    private fun cleanPhrase(raw: String): String? {
        if (raw.length < 2 || raw.length > MAX_PHRASE_LEN) return null
        if (raw.any { it.isISOControl() }) return null
        return raw
    }
}
