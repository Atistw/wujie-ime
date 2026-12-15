package com.shanjie.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class SettingsStatusTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun decideReloadActionHandlesImportReplaceAndClear() {
        val stamp1 = TableStamp(sizeBytes = 100, lastModifiedMs = 1000)
        val stamp2 = TableStamp(sizeBytes = 120, lastModifiedMs = 2000)

        assertEquals(EngineReloadAction.None, SettingsStatus.decideReloadAction(null, null, false, false))
        assertEquals(EngineReloadAction.Reload, SettingsStatus.decideReloadAction(stamp1, null, false, false))
        assertEquals(EngineReloadAction.None, SettingsStatus.decideReloadAction(stamp1, stamp1, false, true))
        assertEquals(EngineReloadAction.None, SettingsStatus.decideReloadAction(stamp1, stamp1, true, false))
        assertEquals(EngineReloadAction.Reload, SettingsStatus.decideReloadAction(stamp2, stamp1, true, false))
        assertEquals(EngineReloadAction.Unload, SettingsStatus.decideReloadAction(null, stamp2, true, false))
    }

    @Test
    fun readTableStampAndDataExtractionCheckWork() {
        val missing = File(tmp.root, "liu.cin")
        assertNull(SettingsStatus.readTableStamp(missing))

        missing.writeText("%chardef begin\nix 我\n%chardef end\n")
        val stamp = SettingsStatus.readTableStamp(missing)
        assertNotNull(stamp)
        assertTrue(stamp!!.sizeBytes > 0)

        val dataDir = tmp.newFolder("shanjie-data")
        assertFalse(SettingsStatus.isDataExtracted(dataDir, "and-002-v1"))
        File(dataDir, "lexicon").mkdirs()
        File(dataDir, "bundle.version").writeText("and-002-v1")
        assertTrue(SettingsStatus.isDataExtracted(dataDir, "and-002-v1"))
        assertFalse(SettingsStatus.isDataExtracted(dataDir, "and-002-v2"))
    }

    @Test
    fun formatByteSizeScalesCleanly() {
        assertEquals("512 B", SettingsStatus.formatByteSize(512))
        assertEquals("1.5 KB", SettingsStatus.formatByteSize(1536))
        assertEquals("2.0 MB", SettingsStatus.formatByteSize(2L * 1024L * 1024L))
    }
}
