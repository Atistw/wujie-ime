package com.shanjie.ime

import java.io.BufferedInputStream
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.io.Writer
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

sealed interface ImportResult {
    data class Success(val entryCount: Int) : ImportResult
    data object InvalidFormat : ImportResult
}

class LiuTableStore(privateDir: File) {
    private val table = File(privateDir, "liu/liu.cin")

    fun tableFile(): File = table

    fun isImported(): Boolean = Files.isRegularFile(table.toPath(), NOFOLLOW_LINKS) && table.length() > 0

    /** Closes [input]. Format errors return [ImportResult.InvalidFormat]; I/O errors propagate. */
    fun importFromStream(input: InputStream): ImportResult = BufferedInputStream(input).use { stream ->
        try {
            var entryCount = 0
            writeAtomically(table.toPath()) { temp ->
                InputStreamReader(stream, Charsets.UTF_8.newDecoder()).use { reader ->
                    Files.newBufferedWriter(temp, Charsets.UTF_8).use { writer ->
                        entryCount = countEntries(copyLines(reader, writer))
                    }
                }
                if (entryCount == 0) throw InvalidCin()
            }
            ImportResult.Success(entryCount)
        } catch (_: CharacterCodingException) {
            ImportResult.InvalidFormat
        } catch (_: InvalidCin) {
            ImportResult.InvalidFormat
        }
    }

    fun clear() {
        Files.deleteIfExists(table.toPath())
    }

    private class InvalidCin : RuntimeException()

    // Keep original line endings on disk and split only on LF, like the Rust parser.
    private fun copyLines(reader: Reader, writer: Writer): Sequence<String> = sequence {
        val buffer = CharArray(DEFAULT_BUFFER_SIZE)
        val line = StringBuilder()
        var first = true
        while (true) {
            val size = reader.read(buffer)
            if (size < 0) break
            val start = if (first && buffer[0] == '\uFEFF') 1 else 0
            first = false
            writer.write(buffer, start, size - start)
            for (i in start until size) {
                if (buffer[i] == '\n') {
                    yield(line.toString())
                    line.setLength(0)
                } else {
                    line.append(buffer[i])
                }
            }
        }
        if (line.isNotEmpty()) yield(line.toString())
    }

    private fun countEntries(lines: Sequence<String>): Int {
        // ponytail: Keep the longest line and unique entries in memory; use a disk-backed index if needed.
        val entries = HashSet<Pair<String, String>>()
        val separators = charArrayOf(' ', '\t')
        var inCharDef = false
        for (raw in lines) {
            if ('\u0000' in raw) return 0 // The JNI session rejects NUL anywhere in the table.
            val line = raw.trim()
            when (line) {
                "%chardef begin" -> {
                    if (inCharDef) return 0
                    inCharDef = true
                }
                "%chardef end" -> {
                    if (!inCharDef) return 0
                    inCharDef = false
                }
                else -> {
                    if (!inCharDef || line.startsWith('#') || line.startsWith('%')) continue
                    val split = line.indexOfAny(separators)
                    if (split <= 0) continue
                    val code = line.substring(0, split)
                    val candidate = line.substring(split + 1).trimStart()
                    if (code.any { it.isWhitespace() || it.isISOControl() } || candidate.isEmpty() ||
                        candidate.any { it != '\t' && it.isISOControl() }
                    ) continue
                    entries.add(code.lowercase() to candidate)
                }
            }
        }
        return if (inCharDef) 0 else entries.size
    }
}
