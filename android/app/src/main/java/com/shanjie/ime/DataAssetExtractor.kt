package com.shanjie.ime

import android.content.res.AssetManager
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

interface AssetSource {
    /** Slash-separated file paths relative to the bundle root. */
    fun listPaths(): List<String>
    fun open(path: String): InputStream
}

class AndroidAssetSource(private val assets: AssetManager) : AssetSource {
    private val root = "shanjie-data"

    override fun listPaths(): List<String> = buildList {
        fun visit(path: String) {
            val children = assets.list(if (path.isEmpty()) root else "$root/$path").orEmpty()
            if (children.isEmpty() && path.isNotEmpty()) add(path)
            for (child in children) visit(if (path.isEmpty()) child else "$path/$child")
        }
        visit("")
    }

    override fun open(path: String): InputStream = assets.open("$root/$path")
}

enum class ExtractResult { Extracted, AlreadyUpToDate }

object DataAssetExtractor {
    private const val VERSION_FILE = "bundle.version"

    /**
     * 解壓標記：[schema]（資料格式代號）加 App 的 versionCode。
     * 標記只看這個字串，所以綁 versionCode 才能保證每次升版都重解，不靠人記得改字串。
     */
    fun bundleVersionFor(schema: String, versionCode: Int): String {
        require(schema.isNotBlank()) { "Missing bundle schema" }
        require(versionCode > 0) { "Invalid versionCode: $versionCode" }
        return "$schema+vc$versionCode"
    }

    /** Use a dedicated app-private directory, separate from the user's table store. */
    @Synchronized
    fun ensureExtracted(targetDir: File, bundleVersion: String, source: AssetSource): ExtractResult {
        require(bundleVersion.isNotBlank()) { "Missing bundle version" }
        require(!Files.isSymbolicLink(targetDir.toPath())) { "Linked bundle root" }
        val root = targetDir.canonicalFile.toPath()
        val marker = checkedPath(root, VERSION_FILE)
        // ponytail: The engine requires lexicon/; models and packs can be absent.
        val lexicon = checkedPath(root, "lexicon")
        val version = bundleVersion.toByteArray(Charsets.UTF_8)
        if (Files.isDirectory(lexicon) && Files.isRegularFile(marker) &&
            Files.readAllBytes(marker).contentEquals(version)
        ) return ExtractResult.AlreadyUpToDate

        val files = source.listPaths().toSortedSet().associateWith { path ->
            require(!path.substringBefore('/').equals(VERSION_FILE, ignoreCase = true)) {
                "Reserved bundle path: $path"
            }
            checkedPath(root, path)
        }
        if (files.values.none { it != lexicon && it.startsWith(lexicon) }) {
            throw IOException("Bundle has no lexicon assets")
        }
        val targets = files.values.toSet()
        for (target in targets) {
            require(bundleParents(root, target).none { it in targets }) {
                "Bundle path is both a file and a directory: ${root.relativize(target)}"
            }
        }

        // Invalidate the old version before changing any files, so a failed update can be retried.
        Files.deleteIfExists(marker)
        // ponytail: Remove only type conflicts; migrate the bundle directory if stale assets must be pruned.
        for ((path, target) in files) {
            for (parent in bundleParents(root, target)) {
                if (Files.isRegularFile(parent, NOFOLLOW_LINKS)) Files.delete(parent)
            }
            writeAtomically(target) { temp ->
                source.open(path).use { input -> Files.newOutputStream(temp).use { input.copyTo(it) } }
                if (Files.isDirectory(target, NOFOLLOW_LINKS)) {
                    // Walk without following links; delete children before their directories.
                    Files.walk(target).use { paths ->
                        paths.sorted(Comparator.reverseOrder()).forEach { Files.delete(it) }
                    }
                }
            }
        }
        writeAtomically(marker) { Files.write(it, version) }
        return ExtractResult.Extracted
    }

    private fun bundleParents(root: Path, target: Path): Sequence<Path> =
        generateSequence(target.parent) { it.parent }.takeWhile { it != root }

    private fun checkedPath(root: Path, relative: String): Path {
        val parts = relative.split('/')
        require(".." !in relative && parts.all { part ->
            part.isNotEmpty() && !part.endsWith('.') && !part.endsWith(' ') &&
                part.none { it == '\\' || it == ':' || it.isISOControl() }
        }) { "Invalid bundle path: $relative" }
        var target = root
        for (part in parts) {
            target = target.resolve(part)
            require(!Files.isSymbolicLink(target)) { "Linked bundle path: $relative" }
        }
        val canonical = target.toFile().canonicalFile.toPath()
        require(canonical != root && canonical.startsWith(root)) { "Outside bundle root: $relative" }
        return target
    }
}
