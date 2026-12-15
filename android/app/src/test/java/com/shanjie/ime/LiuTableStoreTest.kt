package com.shanjie.ime

import java.io.IOException
import java.io.InputStream
import java.io.SequenceInputStream
import java.util.Enumeration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LiuTableStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val valid = "%chardef begin\nix 我\n%chardef end\n"

    @Test fun importsReplacesAndClearsUsersTable() {
        val store = LiuTableStore(folder.root)
        assertEquals(folder.root.resolve("liu").resolve("liu.cin"), store.tableFile())
        assertFalse(store.isImported())
        store.clear()

        assertEquals(ImportResult.Success(1), store.importFromStream(valid.byteInputStream()))
        assertTrue(store.isImported())
        assertEquals(valid, store.tableFile().readText())

        val replacement = "%gen_inp\r\n%chardef begin\r\nIX\t  我\r\n# a comment\r\nix 我\r\nix 自己\r\n%chardef end\r\nx 外\r\n"
        assertEquals(ImportResult.Success(2), store.importFromStream("\uFEFF$replacement".byteInputStream()))
        assertEquals(replacement, store.tableFile().readText())
        assertEquals(listOf("liu.cin"), folder.root.resolve("liu").list()?.toList())
        store.clear()
        assertFalse(store.isImported())
        assertFalse(store.tableFile().exists())
    }

    @Test fun spoolsLargeTableBeforeReplacingExistingTable() {
        val store = LiuTableStore(folder.root)
        assertEquals(ImportResult.Success(1), store.importFromStream(valid.byteInputStream()))
        val tableDir = folder.root.resolve("liu")
        val comments = "# 碼表註解\r\n".repeat(4096).toByteArray()
        val chunkCount = 64
        val replacement = "%chardef begin\r\nix 自己\r\n%chardef end"
        val chunks = object : Enumeration<InputStream> {
            private var index = 0

            override fun hasMoreElements(): Boolean = index <= chunkCount

            override fun nextElement(): InputStream {
                if (index == chunkCount / 2) {
                    assertTrue(tableDir.listFiles().orEmpty().any {
                        it.extension == "tmp" && it.length() > 0
                    })
                    assertEquals(valid, store.tableFile().readText())
                }
                return if (index++ < chunkCount) comments.inputStream() else replacement.byteInputStream()
            }
        }

        assertEquals(ImportResult.Success(1), store.importFromStream(SequenceInputStream(chunks)))
        val expectedSize = comments.size.toLong() * chunkCount + replacement.toByteArray().size
        assertEquals(expectedSize, store.tableFile().length())
        assertEquals(listOf("liu.cin"), tableDir.list()?.toList())
    }

    @Test fun rejectsInvalidDataWithoutReplacingExistingTable() {
        val store = LiuTableStore(folder.root)
        assertEquals(ImportResult.InvalidFormat, store.importFromStream("".byteInputStream()))
        assertFalse(store.tableFile().exists())
        assertEquals(ImportResult.Success(1), store.importFromStream(valid.byteInputStream()))

        val invalidTables = listOf(
            "ix 我\n%chardef end\n",
            "%chardef begin\nix 我\n",
            "%chardef end\n%chardef begin\nix 我\n",
            valid.replace('\n', '\r'),
            "ix 我\n%chardef begin\n# code candidate\n%other directive\nix\t \n%chardef end\n",
            "$valid\u0000",
        ).map { it.toByteArray() } + listOf(valid.toByteArray() + byteArrayOf(0xc3.toByte(), 0x28))

        for (invalid in invalidTables) {
            assertEquals(ImportResult.InvalidFormat, store.importFromStream(invalid.inputStream()))
            assertTrue(store.isImported())
            assertEquals(valid, store.tableFile().readText())
            assertEquals(listOf("liu.cin"), folder.root.resolve("liu").list()?.toList())
        }
    }

    @Test fun readFailurePreservesExistingTableAndClosesInput() {
        val store = LiuTableStore(folder.root)
        store.importFromStream(valid.byteInputStream())
        val broken = object : InputStream() {
            var closed = false
            override fun read(): Int = throw IOException("read failed")
            override fun close() { closed = true }
        }
        assertThrows(IOException::class.java) { store.importFromStream(broken) }
        assertTrue(broken.closed)
        assertEquals(valid, store.tableFile().readText())
    }
}
