package com.shanjie.ime

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS

data class TableStamp(
    val sizeBytes: Long,
    val lastModifiedMs: Long,
)

enum class EngineReloadAction {
    None,
    Reload,
    Unload,
}

object SettingsStatus {
    fun readTableStamp(tableFile: File): TableStamp? {
        val path = tableFile.toPath()
        if (!Files.isRegularFile(path, NOFOLLOW_LINKS)) return null
        val size = tableFile.length()
        if (size <= 0L) return null
        return TableStamp(sizeBytes = size, lastModifiedMs = tableFile.lastModified())
    }

    fun decideReloadAction(
        currentStamp: TableStamp?,
        loadedStamp: TableStamp?,
        hasActiveEngine: Boolean,
        isLoading: Boolean,
    ): EngineReloadAction {
        if (currentStamp == null) {
            return if (hasActiveEngine || loadedStamp != null) EngineReloadAction.Unload else EngineReloadAction.None
        }
        if (isLoading && currentStamp == loadedStamp) return EngineReloadAction.None
        if (hasActiveEngine && currentStamp == loadedStamp) return EngineReloadAction.None
        return EngineReloadAction.Reload
    }

    fun isDataExtracted(dataDir: File, expectedVersion: String): Boolean {
        val marker = File(dataDir, "bundle.version")
        val lexicon = File(dataDir, "lexicon")
        if (!lexicon.isDirectory || !marker.isFile) return false
        return runCatching { marker.readText(Charsets.UTF_8) == expectedVersion }.getOrDefault(false)
    }

    fun formatByteSize(bytes: Long): String {
        if (bytes < 1024L) return "$bytes B"
        val kb = bytes / 1024.0
        if (kb < 1024.0) return String.format(java.util.Locale.US, "%.1f KB", kb)
        val mb = kb / 1024.0
        return String.format(java.util.Locale.US, "%.1f MB", mb)
    }
}
