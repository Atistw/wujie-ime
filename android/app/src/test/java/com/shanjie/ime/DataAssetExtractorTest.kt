package com.shanjie.ime

import java.io.File
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DataAssetExtractorTest {
    @get:Rule val folder = TemporaryFolder()

    private val lexiconPath = "lexicon/core.dat"
    private val modelPath = "lm/model.dat"

    @Test fun extractsOnceAndReplacesOnVersionChange() {
        val target = File(folder.root, "data")
        val source = MemoryAssets(modelPath to "model", lexiconPath to "initial", modelPath to "model")
        assertEquals(ExtractResult.Extracted, DataAssetExtractor.ensureExtracted(target, "1", source))
        assertEquals(listOf(lexiconPath, modelPath), source.opened)
        assertEquals("initial", File(target, lexiconPath).readText())
        assertEquals("model", File(target, modelPath).readText())
        assertEquals("1", File(target, "bundle.version").readText())

        val replacement = MemoryAssets(lexiconPath to "changed", modelPath to "new-model")
        assertEquals(ExtractResult.AlreadyUpToDate, DataAssetExtractor.ensureExtracted(target, "1", replacement))
        assertEquals(0, replacement.listCalls)
        assertEquals("initial", File(target, lexiconPath).readText())
        assertEquals(ExtractResult.Extracted, DataAssetExtractor.ensureExtracted(target, "2", replacement))
        assertEquals("changed", File(target, lexiconPath).readText())
        assertEquals("new-model", File(target, modelPath).readText())
        assertEquals("2", File(target, "bundle.version").readText())
    }

    @Test fun bundleVersionChangesWithEveryVersionCode() {
        assertEquals("and-002-v1+vc10101", DataAssetExtractor.bundleVersionFor("and-002-v1", 10101))
        assertNotEquals(
            DataAssetExtractor.bundleVersionFor("and-002-v1", 10100),
            DataAssetExtractor.bundleVersionFor("and-002-v1", 10101),
        )
        assertEquals("and-002-v1+vc${BuildConfig.VERSION_CODE}", ShanjieImeService.BUNDLE_VERSION)
        assertThrows(IllegalArgumentException::class.java) { DataAssetExtractor.bundleVersionFor("", 1) }
        assertThrows(IllegalArgumentException::class.java) { DataAssetExtractor.bundleVersionFor("and-002-v1", 0) }
    }

    @Test fun upgradeFromFixedMarkerReextracts() {
        // 1.1.0 and earlier wrote the fixed marker "and-002-v1": an update must not keep that old data.
        val target = File(folder.root, "data")
        DataAssetExtractor.ensureExtracted(target, "and-002-v1", MemoryAssets(lexiconPath to "old"))
        val current = DataAssetExtractor.bundleVersionFor("and-002-v1", 10101)
        assertEquals(ExtractResult.Extracted, DataAssetExtractor.ensureExtracted(target, current, MemoryAssets(lexiconPath to "new")))
        assertEquals("new", File(target, lexiconPath).readText())
        assertEquals(current, File(target, "bundle.version").readText())
    }

    @Test fun upgradesAcrossFileAndDirectoryChangesWithoutPruningUnrelatedAssets() {
        val target = folder.newFolder()
        val main = "lexicon/main"
        val core = "$main/core.dat"
        DataAssetExtractor.ensureExtracted(target, "1", MemoryAssets(main to "single file", modelPath to "keep"))

        assertEquals(ExtractResult.Extracted, DataAssetExtractor.ensureExtracted(target, "2", MemoryAssets(core to "nested file")))
        assertEquals("nested file", File(target, core).readText())
        assertEquals("2", File(target, "bundle.version").readText())

        assertEquals(ExtractResult.Extracted, DataAssetExtractor.ensureExtracted(target, "3", MemoryAssets(main to "flat again")))
        assertEquals("flat again", File(target, main).readText())
        assertFalse(File(target, core).exists())
        assertEquals("keep", File(target, modelPath).readText())
        assertEquals("3", File(target, "bundle.version").readText())
    }

    @Test fun rejectsConflictingIncomingPathsBeforeInvalidatingCurrentBundle() {
        val target = folder.newFolder()
        DataAssetExtractor.ensureExtracted(target, "1", MemoryAssets(lexiconPath to "installed"))
        val source = MemoryAssets(lexiconPath to "file", "$lexiconPath/child" to "nested file")

        assertThrows(IllegalArgumentException::class.java) {
            DataAssetExtractor.ensureExtracted(target, "2", source)
        }
        assertEquals(emptyList<String>(), source.opened)
        assertEquals("installed", File(target, lexiconPath).readText())
        assertEquals("1", File(target, "bundle.version").readText())
    }

    @Test fun repairsMissingRequiredDirectoryEvenAtSameVersion() {
        val target = folder.newFolder()
        File(target, "bundle.version").writeText("1")
        val source = MemoryAssets(lexiconPath to "recovered")
        assertEquals(ExtractResult.Extracted, DataAssetExtractor.ensureExtracted(target, "1", source))
        assertEquals("recovered", File(target, lexiconPath).readText())
    }

    @Test fun rejectsUnsafePathsBeforeWritingAnyFiles() {
        val target = File(folder.root, "data")
        val unsafePaths = listOf(
            "../evil.txt", "lexicon/../evil.txt", "/evil.txt", "C:/evil.txt", "lexicon\\evil.txt",
            "bundle.version", "", "lexicon//invalid", "lexicon/name..txt",
        )
        for (path in unsafePaths) {
            val source = MemoryAssets(lexiconPath to "valid", path to "invalid")
            assertThrows(path, IllegalArgumentException::class.java) {
                DataAssetExtractor.ensureExtracted(target, "1", source)
            }
            assertEquals(emptyList<String>(), source.opened)
        }
        assertEquals(emptyList<String>(), folder.root.list()?.toList())
    }

    @Test fun rejectsEmptyBundle() {
        val target = File(folder.root, "data")
        assertThrows(IOException::class.java) {
            DataAssetExtractor.ensureExtracted(target, "1", MemoryAssets())
        }
        assertFalse(target.exists())
    }

    @Test fun failedCopyLeavesOldFileIntactAndInvalidatesVersionUntilRetry() {
        val target = folder.newFolder()
        val original = MemoryAssets(lexiconPath to "initial", modelPath to "complete")
        DataAssetExtractor.ensureExtracted(target, "1", original)
        val broken = object : AssetSource {
            override fun listPaths() = listOf(lexiconPath, modelPath)
            override fun open(path: String): InputStream = if (path == lexiconPath) {
                "new lexicon".byteInputStream()
            } else {
                object : InputStream() {
                    private var started = false
                    override fun read(): Int {
                        if (started) throw IOException("truncated asset")
                        started = true
                        return 'x'.code
                    }
                }
            }
        }
        assertThrows(IOException::class.java) { DataAssetExtractor.ensureExtracted(target, "2", broken) }
        assertEquals("new lexicon", File(target, lexiconPath).readText())
        assertEquals("complete", File(target, modelPath).readText())
        assertFalse(File(target, "bundle.version").exists())
        assertFalse(target.walkTopDown().any { it.extension == "tmp" })
        assertEquals(ExtractResult.Extracted, DataAssetExtractor.ensureExtracted(target, "1", original))
        assertEquals("initial", File(target, lexiconPath).readText())
        assertEquals("1", File(target, "bundle.version").readText())
    }

    private class MemoryAssets(vararg files: Pair<String, String>) : AssetSource {
        private val paths = files.map { it.first }
        private val contents = files.toMap()
        val opened = mutableListOf<String>()
        var listCalls = 0

        override fun listPaths(): List<String> {
            listCalls++
            return paths
        }

        override fun open(path: String): InputStream {
            opened += path
            return contents.getValue(path).byteInputStream()
        }
    }
}
