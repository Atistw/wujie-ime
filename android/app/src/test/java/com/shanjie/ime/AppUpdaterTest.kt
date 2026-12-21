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
import java.io.FileOutputStream
import java.security.MessageDigest

class AppUpdaterTest {
    @get:Rule
    val tmpFolder = TemporaryFolder()

    @Test
    fun compareVersionsHandlesSemverAndPreRelease() {
        assertTrue(AppUpdater.compareVersions("1.0.1", "1.0.0") > 0)
        assertTrue(AppUpdater.compareVersions("v1.10.0", "v1.2.0") > 0)
        assertTrue(AppUpdater.compareVersions("1.0.0", "0.9.9") > 0)
        assertTrue(AppUpdater.compareVersions("1.0.0", "1.0.0-beta.1") > 0)
        assertTrue(AppUpdater.compareVersions("1.0.0-beta.1", "1.0.0") < 0)
        assertEquals(0, AppUpdater.compareVersions("v1.0.0", "1.0.0"))
        assertEquals(0, AppUpdater.compareVersions("1.0", "1.0.0"))
    }

    @Test
    fun parseLatestReleaseJsonSelectsBestApkAndPreservesNotes() {
        val sample = """
            {
              "tag_name": "v1.1.0",
              "html_url": "https://github.com/Atistw/wujie-ime/releases/tag/v1.1.0",
              "body": "新增自動更新功能\n修正藍牙鍵盤候選列",
              "assets": [
                {
                  "name": "wujie-ime-macos.dmg",
                  "browser_download_url": "https://github.com/Atistw/wujie-ime/releases/download/v1.1.0/wujie-ime-macos.dmg",
                  "size": 12345
                },
                {
                  "name": "wujie-ime-android-debug.apk",
                  "browser_download_url": "https://github.com/Atistw/wujie-ime/releases/download/v1.1.0/wujie-ime-android-debug.apk",
                  "size": 214000000
                },
                {
                  "name": "wujie-ime-android-release.apk",
                  "browser_download_url": "https://github.com/Atistw/wujie-ime/releases/download/v1.1.0/wujie-ime-android-release.apk",
                  "size": 210000000
                }
              ]
            }
        """.trimIndent()

        val info = AppUpdater.parseLatestReleaseJson(sample)
        assertNotNull(info)
        assertEquals("v1.1.0", info!!.tagName)
        assertEquals("1.1.0", info.versionName)
        assertEquals("wujie-ime-android-release.apk", info.apkName)
        assertEquals("https://github.com/Atistw/wujie-ime/releases/download/v1.1.0/wujie-ime-android-release.apk", info.apkDownloadUrl)
        assertEquals(210000000L, info.apkSizeBytes)
        assertTrue(info.releaseNotes.contains("新增自動更新功能"))
    }

    @Test
    fun parseLatestReleaseJsonFallsBackToDebugApkWhenOnlyDebugExists() {
        val sample = """
            {
              "tag_name": "v1.0.0",
              "html_url": "https://github.com/Atistw/wujie-ime/releases/tag/v1.0.0",
              "body": "首次正式發佈",
              "assets": [
                {
                  "name": "wujie-ime-v1.0.0-android-debug.apk",
                  "browser_download_url": "https://github.com/Atistw/wujie-ime/releases/download/v1.0.0/wujie-ime-v1.0.0-android-debug.apk",
                  "size": 224500000
                }
              ]
            }
        """.trimIndent()

        val info = AppUpdater.parseLatestReleaseJson(sample)
        assertNotNull(info)
        assertEquals("wujie-ime-v1.0.0-android-debug.apk", info!!.apkName)
        assertEquals("https://github.com/Atistw/wujie-ime/releases/download/v1.0.0/wujie-ime-v1.0.0-android-debug.apk", info.apkDownloadUrl)
    }

    @Test
    fun parseLatestReleaseJsonReturnsNullOnMissingTag() {
        assertNull(AppUpdater.parseLatestReleaseJson("""{"message": "Not Found"}"""))
        assertNull(AppUpdater.parseLatestReleaseJson("not json"))
    }

    @Test
    fun evaluateReleaseDetectsUpdateVsUpToDate() {
        val rel = ReleaseInfo(
            tagName = "v1.1.0",
            versionName = "1.1.0",
            releaseNotes = "fix",
            htmlUrl = "https://github.com/Atistw/wujie-ime/releases/tag/v1.1.0",
            apkName = "wujie-ime.apk",
            apkDownloadUrl = "https://example.com/wujie-ime.apk",
            apkSizeBytes = 100L,
        )
        val avail = AppUpdater.evaluateRelease("1.0.0", rel)
        assertTrue(avail is UpdateCheckResult.UpdateAvailable)

        val same = AppUpdater.evaluateRelease("1.1.0", rel)
        assertTrue(same is UpdateCheckResult.UpToDate)

        val newerLocal = AppUpdater.evaluateRelease("1.2.0", rel)
        assertTrue(newerLocal is UpdateCheckResult.UpToDate)
    }

    @Test
    fun shouldAutoCheckRespectsToggleAndInterval() {
        val now = 1_700_000_000_000L
        assertFalse(AppUpdater.shouldAutoCheck(enabled = false, lastCheckMs = 0L, nowMs = now))
        assertTrue(AppUpdater.shouldAutoCheck(enabled = true, lastCheckMs = 0L, nowMs = now))
        assertFalse(
            AppUpdater.shouldAutoCheck(
                enabled = true,
                lastCheckMs = now - 60_000L,
                nowMs = now,
                intervalMs = 3_600_000L,
            ),
        )
        assertTrue(
            AppUpdater.shouldAutoCheck(
                enabled = true,
                lastCheckMs = now - 3_600_000L,
                nowMs = now,
                intervalMs = 3_600_000L,
            ),
        )
    }

    @Test
    fun isValidApkHeaderChecksZipMagicBytes() {
        val valid = tmpFolder.newFile("valid.apk")
        FileOutputStream(valid).use { it.write(byteArrayOf(0x50, 0x4B, 0x03, 0x04, 0x14, 0x00)) }
        assertTrue(AppUpdater.isValidApkHeader(valid))

        val invalid = tmpFolder.newFile("invalid.apk")
        invalid.writeText("<html>404</html>")
        assertFalse(AppUpdater.isValidApkHeader(invalid))
    }

    @Test
    fun parseLatestReleaseJsonPicksSha256ForChosenApkOnly() {
        val sample = """
            {
              "tag_name": "v1.2.0",
              "html_url": "https://github.com/Atistw/wujie-ime/releases/tag/v1.2.0",
              "body": "",
              "assets": [
                {
                  "name": "wujie-ime-android-debug.apk",
                  "browser_download_url": "https://github.com/Atistw/wujie-ime/releases/download/v1.2.0/debug.apk",
                  "size": 1
                },
                {
                  "name": "wujie-ime-android-debug.apk.sha256",
                  "browser_download_url": "https://github.com/Atistw/wujie-ime/releases/download/v1.2.0/debug.apk.sha256",
                  "size": 95
                },
                {
                  "name": "wujie-ime-android-release.apk",
                  "browser_download_url": "https://github.com/Atistw/wujie-ime/releases/download/v1.2.0/release.apk",
                  "size": 2
                },
                {
                  "name": "wujie-ime-android-release.apk.sha256",
                  "browser_download_url": "https://github.com/Atistw/wujie-ime/releases/download/v1.2.0/release.apk.sha256",
                  "size": 95
                }
              ]
            }
        """.trimIndent()
        val info = AppUpdater.parseLatestReleaseJson(sample)
        assertNotNull(info)
        assertEquals("wujie-ime-android-release.apk", info!!.apkName)
        assertEquals(
            "https://github.com/Atistw/wujie-ime/releases/download/v1.2.0/release.apk.sha256",
            info.apkSha256Url,
        )
    }

    @Test
    fun parseLatestReleaseJsonHandlesAndroidPrefixedTagAsUpdateFrom100() {
        // Regression: GitHub's latest release is tagged `android-v1.0.2`.
        // The old leading-`v` strip left `android-v1.0.2`, which compared as
        // version [0] and told a 1.0.0 install it was already up to date.
        val sample = """
            {
              "tag_name": "android-v1.0.2",
              "html_url": "https://github.com/Atistw/wujie-ime/releases/tag/android-v1.0.2",
              "body": "Android 1.0.2",
              "assets": [
                {
                  "name": "wujie-ime-android-1.0.2.apk",
                  "browser_download_url": "https://github.com/Atistw/wujie-ime/releases/download/android-v1.0.2/wujie-ime-android-1.0.2.apk",
                  "size": 105158883
                },
                {
                  "name": "wujie-ime-android-1.0.2.apk.sha256",
                  "browser_download_url": "https://github.com/Atistw/wujie-ime/releases/download/android-v1.0.2/wujie-ime-android-1.0.2.apk.sha256",
                  "size": 95
                }
              ]
            }
        """.trimIndent()
        val info = AppUpdater.parseLatestReleaseJson(sample)
        assertNotNull(info)
        assertEquals("1.0.2", info!!.versionName)
        assertEquals("wujie-ime-android-1.0.2.apk", info.apkName)
        assertNotNull(info.apkSha256Url)
        assertTrue(AppUpdater.evaluateRelease("1.0.0", info) is UpdateCheckResult.UpdateAvailable)
        assertTrue(AppUpdater.evaluateRelease("1.0.2", info) is UpdateCheckResult.UpToDate)
    }

    @Test
    fun parseLatestReleaseJsonLeavesSha256NullWhenOnlyOtherApkHasOne() {
        val sample = """
            {
              "tag_name": "v1.2.0",
              "html_url": "https://github.com/Atistw/wujie-ime/releases/tag/v1.2.0",
              "body": "",
              "assets": [
                {
                  "name": "wujie-ime-android-debug.apk.sha256",
                  "browser_download_url": "https://github.com/Atistw/wujie-ime/releases/download/v1.2.0/debug.apk.sha256",
                  "size": 95
                },
                {
                  "name": "wujie-ime-android-release.apk",
                  "browser_download_url": "https://github.com/Atistw/wujie-ime/releases/download/v1.2.0/release.apk",
                  "size": 2
                }
              ]
            }
        """.trimIndent()
        val info = AppUpdater.parseLatestReleaseJson(sample)
        assertNotNull(info)
        assertNull(info!!.apkSha256Url)
    }

    @Test
    fun isTrustedDownloadUrlOnlyAllowsHttpsGithubHosts() {
        assertTrue(AppUpdater.isTrustedDownloadUrl("https://github.com/Atistw/wujie-ime/releases/download/v1/apk"))
        assertTrue(AppUpdater.isTrustedDownloadUrl("https://objects.githubusercontent.com/signed/apk"))
        assertTrue(AppUpdater.isTrustedDownloadUrl("https://api.github.com/repos/Atistw/wujie-ime/releases/latest"))
        assertFalse(AppUpdater.isTrustedDownloadUrl("http://github.com/Atistw/wujie-ime/releases/download/v1/apk"))
        assertFalse(AppUpdater.isTrustedDownloadUrl("https://evil.example.com/apk"))
        assertFalse(AppUpdater.isTrustedDownloadUrl("https://github.com.evil.example.com/apk"))
        assertFalse(AppUpdater.isTrustedDownloadUrl("not a url"))
    }

    @Test
    fun parseReleasesJsonSkipsDraftAndPrereleaseKeepingOrder() {
        val sample = """
            [
              {"tag_name": "v1.0.3", "html_url": "https://example.com/v1.0.3", "assets": []},
              {"tag_name": "v9.9.9", "html_url": "https://example.com/v9.9.9", "draft": true, "assets": []},
              {"tag_name": "v9.9.8", "html_url": "https://example.com/v9.9.8", "prerelease": true, "assets": []},
              {"tag_name": "android-v1.0.2", "html_url": "https://example.com/android-v1.0.2", "assets": [
                {"name": "wujie-ime-android-1.0.2.apk", "browser_download_url": "https://github.com/Atistw/wujie-ime/releases/download/android-v1.0.2/wujie-ime-android-1.0.2.apk", "size": 1}
              ]}
            ]
        """.trimIndent()
        val releases = AppUpdater.parseReleasesJson(sample)!!
        assertEquals(listOf("1.0.3", "1.0.2"), releases.map { it.versionName })
        assertNull(releases[0].apkDownloadUrl)
        assertNotNull(releases[1].apkDownloadUrl)
    }

    private fun apkRelease(version: String): ReleaseInfo = ReleaseInfo(
        tagName = "android-v$version",
        versionName = version,
        releaseNotes = "",
        htmlUrl = "https://example.com/$version",
        apkName = "wujie-ime-android-$version.apk",
        apkDownloadUrl = "https://github.com/Atistw/wujie-ime/releases/download/android-v$version/wujie-ime-android-$version.apk",
        apkSizeBytes = 1L,
    )

    private fun desktopRelease(version: String): ReleaseInfo = ReleaseInfo(
        tagName = "v$version",
        versionName = version,
        releaseNotes = "",
        htmlUrl = "https://example.com/v$version",
        apkName = null,
        apkDownloadUrl = null,
        apkSizeBytes = 0L,
    )

    @Test
    fun selectUpdateCandidatePicksHighestApkVersionNotFirstInList() {
        // Publication order is not version order: a 1.9.1 maintenance release
        // published after 2.0.0 must not shadow it.
        val releases = listOf(apkRelease("1.9.1"), apkRelease("2.0.0"), desktopRelease("3.0.0"))
        val candidate = AppUpdater.selectUpdateCandidate(releases, "1.8.0")
        assertTrue(candidate is AppUpdater.UpdateCandidate.Available)
        assertEquals("2.0.0", (candidate as AppUpdater.UpdateCandidate.Available).release.versionName)
    }

    @Test
    fun selectUpdateCandidateNeverReportsDesktopReleaseAsUpdate() {
        val releases = listOf(desktopRelease("1.0.3"), apkRelease("1.0.2"))
        val candidate = AppUpdater.selectUpdateCandidate(releases, "1.0.0")
        assertTrue(candidate is AppUpdater.UpdateCandidate.Available)
        assertEquals("1.0.2", (candidate as AppUpdater.UpdateCandidate.Available).release.versionName)
        assertTrue(AppUpdater.selectUpdateCandidate(listOf(desktopRelease("1.0.3")), "1.0.0") is AppUpdater.UpdateCandidate.NoAndroidBuild)
    }

    @Test
    fun selectUpdateCandidateReportsUpToDateWithNewestApkRelease() {
        val candidate = AppUpdater.selectUpdateCandidate(listOf(desktopRelease("9.9.9"), apkRelease("1.0.2"), apkRelease("1.0.1")), "1.0.2")
        assertTrue(candidate is AppUpdater.UpdateCandidate.UpToDate)
        assertEquals("1.0.2", (candidate as AppUpdater.UpdateCandidate.UpToDate).latest.versionName)
        assertTrue(AppUpdater.selectUpdateCandidate(emptyList(), "1.0.2") is AppUpdater.UpdateCandidate.Empty)
    }

    @Test
    fun parseRejectsTruncatedAndTrailingGarbageDocuments() {
        // A truncated container must reject the whole document, never yield a partial result.
        assertNull(AppUpdater.parseReleasesJson("[{\"tag_name\": \"v1.0.0\""))
        assertNull(AppUpdater.parseReleasesJson("[{\"tag_name\": \"v1.0.0]")) // unterminated string swallows the bracket
        assertNull(AppUpdater.parseLatestReleaseJson("{\"tag_name\": \"v1.0.0\""))
        assertNull(AppUpdater.parseReleasesJson("[] garbage"))
        assertNull(AppUpdater.parseLatestReleaseJson("{\"tag_name\": \"v1.0.0\"} xyz"))
    }

    @Test
    fun parseReleasesJsonReturnsNullOnNonArrayButEmptyListOnBareArray() {
        assertNull(AppUpdater.parseReleasesJson("{\"message\": \"Not Found\"}"))
        assertNull(AppUpdater.parseReleasesJson("not json"))
        assertTrue(AppUpdater.parseReleasesJson("[]")!!.isEmpty())
        assertNull(AppUpdater.parseReleasesJson("[{\"tag_name\":\"v1.0.0\"},]")) // trailing comma
    }

    @Test
    fun extractVersionNamePrefersVPrefixedVersionOverBareNumbers() {
        val info = AppUpdater.parseLatestReleaseJson(
            """{"tag_name": "build-2026-android-v1.0.2", "assets": []}"""
        )
        assertEquals("1.0.2", info?.versionName)
    }

    @Test
    fun untrustedApkUrlsNeverBecomeCandidates() {
        val sample = """
            {
              "tag_name": "android-v2.0.0",
              "html_url": "https://example.com/2.0.0",
              "assets": [
                {"name": "wujie-ime-android-2.0.0.apk", "browser_download_url": "https://evil.example.com/2.0.0.apk", "size": 1},
                {"name": "wujie-ime-android-2.0.0.apk", "browser_download_url": "https://github.com/Atistw/wujie-ime/releases/download/android-v2.0.0/wujie-ime-android-2.0.0.apk", "size": 2}
              ]
            }
        """.trimIndent()
        val info = AppUpdater.parseLatestReleaseJson(sample)
        assertNotNull(info)
        assertEquals(
            "https://github.com/Atistw/wujie-ime/releases/download/android-v2.0.0/wujie-ime-android-2.0.0.apk",
            info!!.apkDownloadUrl,
        )
        // A release whose only APK is untrusted has no candidate at all.
        val onlyEvil = AppUpdater.parseLatestReleaseJson(
            """{"tag_name": "android-v2.0.0", "assets": [{"name": "x.apk", "browser_download_url": "https://evil.example.com/x.apk"}]}"""
        )
        assertNull(onlyEvil?.apkDownloadUrl)
    }

    @Test
    fun verifySha256ContentAcceptsBareDigestAndSha256sumLine() {
        val file: File = tmpFolder.newFile("payload.apk")
        val content = byteArrayOf(0x50, 0x4B, 0x03, 0x04, 1, 2, 3, 4)
        FileOutputStream(file).use { it.write(content) }
        val hex = MessageDigest.getInstance("SHA-256").digest(content)
            .joinToString("") { "%02x".format(it) }
        assertTrue(AppUpdater.verifySha256Content(file, hex))
        assertTrue(AppUpdater.verifySha256Content(file, "$hex  payload.apk\n"))
        assertTrue(AppUpdater.verifySha256Content(file, hex.uppercase()))
        assertFalse(AppUpdater.verifySha256Content(file, "0".repeat(64)))
        assertFalse(AppUpdater.verifySha256Content(file, "not-a-digest"))
        assertFalse(AppUpdater.verifySha256Content(file, ""))
    }
}
