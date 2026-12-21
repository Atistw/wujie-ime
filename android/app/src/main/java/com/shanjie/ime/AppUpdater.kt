package com.shanjie.ime

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

data class ReleaseInfo(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val htmlUrl: String,
    val apkName: String?,
    val apkDownloadUrl: String?,
    val apkSizeBytes: Long,
    // URL of the `<apkName>.sha256` release asset, when the release publishes one.
    // When present, downloadApk verifies the APK against it and fails closed on mismatch.
    val apkSha256Url: String? = null,
)

sealed class UpdateCheckResult {
    data class UpdateAvailable(
        val currentVersion: String,
        val release: ReleaseInfo,
    ) : UpdateCheckResult()

    data class UpToDate(
        val currentVersion: String,
        val latestVersion: String,
        val releaseUrl: String,
    ) : UpdateCheckResult()

    data class Error(val message: String) : UpdateCheckResult()
}

sealed class ApkInstallResult {
    data object NeedsInstallPermission : ApkInstallResult()
    data object PromptLaunched : ApkInstallResult()
    data class Error(val message: String) : ApkInstallResult()
}

object UpdateStatusBus {
    @Volatile
    var lastInstallStatus: String = ""

    @Volatile
    var onInstallStatusChanged: ((String) -> Unit)? = null

    fun postStatus(message: String) {
        lastInstallStatus = message
        onInstallStatusChanged?.invoke(message)
    }
}

object AppUpdater {
    const val GITHUB_OWNER = "Atistw"
    const val GITHUB_REPO = "wujie-ime"
    // List endpoint (newest first), not /releases/latest: the latest release may be
    // a desktop-only one with no APK, and Android updates must fall back to the
    // newest release that actually ships an APK. per_page=100 (the API maximum)
    // keeps a single request enough for the realistic release history.
    const val LATEST_RELEASE_API = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases?per_page=100"
    const val RELEASES_PAGE_URL = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases"
    const val PREF_AUTO_CHECK_UPDATE = "auto_check_update_enabled"
    const val PREF_LAST_UPDATE_CHECK_MS = "last_update_check_ms"
    const val DEFAULT_AUTO_CHECK_UPDATE = true
    const val AUTO_CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 20_000

    private val TRUSTED_DOWNLOAD_HOSTS = setOf(
        "github.com",
        "api.github.com",
        "objects.githubusercontent.com",
        "media.githubusercontent.com",
        "codeload.github.com",
    )

    fun getCurrentVersionName(context: Context): String {
        return runCatching {
            val pm = context.packageManager
            val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(
                    context.packageName,
                    android.content.pm.PackageManager.PackageInfoFlags.of(0),
                )
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(context.packageName, 0)
            }
            info.versionName?.takeIf { it.isNotBlank() } ?: "1.0.0"
        }.getOrDefault("1.0.0")
    }

    fun shouldAutoCheck(
        enabled: Boolean,
        lastCheckMs: Long,
        nowMs: Long,
        intervalMs: Long = AUTO_CHECK_INTERVAL_MS,
    ): Boolean {
        if (!enabled) return false
        if (lastCheckMs <= 0L) return true
        return (nowMs - lastCheckMs) >= intervalMs
    }

    /**
     * Compare two semantic version strings (e.g. "v1.0.0", "1.2.3", "1.0.0-beta.1").
     * Returns negative if a < b, 0 if equal, positive if a > b.
     */
    fun compareVersions(a: String, b: String): Int {
        val parsedA = parseVersion(a)
        val parsedB = parseVersion(b)
        val maxLen = maxOf(parsedA.numbers.size, parsedB.numbers.size)
        for (i in 0 until maxLen) {
            val va = parsedA.numbers.getOrElse(i) { 0 }
            val vb = parsedB.numbers.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return when {
            parsedA.preRelease == null && parsedB.preRelease == null -> 0
            parsedA.preRelease == null -> 1
            parsedB.preRelease == null -> -1
            else -> parsedA.preRelease.compareTo(parsedB.preRelease)
        }
    }

    private fun extractVersionName(tag: String): String {
        // Prefer a `v`-prefixed version (`v1.0.1`, `android-v1.0.2`): a bare number
        // elsewhere in the tag (e.g. `build-2026-...`) must not win over it.
        val match = Regex("""v(\d+(?:\.\d+)*)(?:-([0-9A-Za-z.-]+))?""").find(tag)
            ?: Regex("""(\d+(?:\.\d+)*)(?:-([0-9A-Za-z.-]+))?""").find(tag)
            ?: return tag
        val pre = match.groups[2]?.value?.takeIf { it.isNotBlank() }
        return if (pre != null) "${match.groups[1]!!.value}-$pre" else match.groups[1]!!.value
    }

    private data class ParsedVersion(val numbers: List<Int>, val preRelease: String?)

    private fun parseVersion(raw: String): ParsedVersion {
        val cleaned = raw.trim().removePrefix("v").removePrefix("V")
        val dashIdx = cleaned.indexOf('-')
        val core = if (dashIdx >= 0) cleaned.substring(0, dashIdx) else cleaned
        val pre = if (dashIdx >= 0) cleaned.substring(dashIdx + 1).ifBlank { null } else null
        val nums = core.split('.').map { part ->
            part.takeWhile { it.isDigit() }.toIntOrNull() ?: 0
        }.ifEmpty { listOf(0) }
        return ParsedVersion(nums, pre)
    }

    fun evaluateRelease(currentVersion: String, release: ReleaseInfo): UpdateCheckResult {
        return if (compareVersions(release.versionName, currentVersion) > 0) {
            UpdateCheckResult.UpdateAvailable(currentVersion = currentVersion, release = release)
        } else {
            UpdateCheckResult.UpToDate(
                currentVersion = currentVersion,
                latestVersion = release.versionName,
                releaseUrl = release.htmlUrl.ifBlank { RELEASES_PAGE_URL },
            )
        }
    }

    fun checkLatestRelease(
        currentVersion: String,
        apiUrl: String = LATEST_RELEASE_API,
    ): UpdateCheckResult {
        if (!isTrustedDownloadUrl(apiUrl)) {
            return UpdateCheckResult.Error("更新檢查網址不受信任，拒絕連線。")
        }
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(apiUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "WujieIME-Android/$currentVersion")
            }
            val code = conn.responseCode
            when (code) {
                200 -> {
                    val body = conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
                    val releases = parseReleasesJson(body)
                        ?: return UpdateCheckResult.Error("無法解析 GitHub 發佈資訊。")
                    when (val candidate = selectUpdateCandidate(releases, currentVersion)) {
                        is UpdateCandidate.Available ->
                            UpdateCheckResult.UpdateAvailable(currentVersion = currentVersion, release = candidate.release)
                        is UpdateCandidate.UpToDate -> evaluateRelease(currentVersion, candidate.latest)
                        UpdateCandidate.NoAndroidBuild ->
                            UpdateCheckResult.Error("尚未發佈 Android 版本（最新發佈中沒有 APK）。")
                        UpdateCandidate.Empty -> UpdateCheckResult.Error("尚未發佈任何版本（GitHub 發佈清單為空）。")
                    }
                }
                404 -> UpdateCheckResult.Error("GitHub 尚未發佈正式版本（HTTP 404）。")
                403 -> UpdateCheckResult.Error("GitHub API 查詢次數暫時受限（HTTP 403），請稍後再試。")
                else -> UpdateCheckResult.Error("檢查更新失敗（HTTP $code）。")
            }
        } catch (e: Exception) {
            UpdateCheckResult.Error("無法連線檢查更新：${e.message ?: e.javaClass.simpleName}")
        } finally {
            conn?.disconnect()
        }
    }

    fun parseLatestReleaseJson(json: String): ReleaseInfo? {
        val root = MiniJson.parse(json) as? Map<*, *> ?: return null
        return parseReleaseObject(root)
    }

    sealed class UpdateCandidate {
        /** Highest-version APK-bearing release newer than [currentVersion]. */
        data class Available(val release: ReleaseInfo) : UpdateCandidate()
        /** Nothing newer; [latest] is the highest-version APK-bearing release. */
        data class UpToDate(val latest: ReleaseInfo) : UpdateCandidate()
        /** Releases exist, but none ships an APK: never report a desktop release as an Android update. */
        data object NoAndroidBuild : UpdateCandidate()
        /** No usable releases at all (empty or unparseable list). */
        data object Empty : UpdateCandidate()
    }

    /**
     * Pick the update candidate from a parsed `releases` list. List order is publication
     * order, not version order, so selection compares versions: a maintenance release
     * published after a newer major release must not shadow it.
     */
    fun selectUpdateCandidate(releases: List<ReleaseInfo>, currentVersion: String): UpdateCandidate {
        val apkReleases = releases.filter { it.apkDownloadUrl != null }
        if (apkReleases.isEmpty()) {
            return if (releases.isEmpty()) UpdateCandidate.Empty else UpdateCandidate.NoAndroidBuild
        }
        val newest = apkReleases.maxWithOrNull(Comparator { a, b -> compareVersions(a.versionName, b.versionName) })
            ?: return UpdateCandidate.Empty
        return if (compareVersions(newest.versionName, currentVersion) > 0) {
            UpdateCandidate.Available(newest)
        } else {
            UpdateCandidate.UpToDate(newest)
        }
    }

    /**
     * Parse a `releases` list response, newest first, dropping drafts and prereleases.
     * Returns null when the document is not a JSON array at all (unparseable or wrong
     * shape), so a valid empty list stays distinguishable from a parse failure.
     */
    fun parseReleasesJson(json: String): List<ReleaseInfo>? {
        val arr = MiniJson.parse(json) as? List<*> ?: return null
        return arr.mapNotNull { (it as? Map<*, *>)?.let { parseReleaseObject(it) } }
    }

    private fun parseReleaseObject(root: Map<*, *>): ReleaseInfo? {
        // `releases/latest` never returns drafts or prereleases; mirror that here.
        if (root["draft"] == true || root["prerelease"] == true) return null
        val tagName = (root["tag_name"] as? String)?.trim().orEmpty()
        if (tagName.isEmpty()) return null
        // Tags are not always `vX.Y.Z`: the Android release is `android-v1.0.2`.
        // Stripping a leading `v` leaves `android-v1.0.2`, which parseVersion
        // reads as version [0] and wrongly reports as up to date. Extract the
        // dotted number (and any `-prerelease` suffix) wherever it appears.
        val versionName = extractVersionName(tagName)
        val htmlUrl = (root["html_url"] as? String)?.trim().orEmpty().ifEmpty { RELEASES_PAGE_URL }
        val body = (root["body"] as? String)?.trim().orEmpty()

        data class RawAsset(val name: String, val url: String, val size: Long)
        val allAssets = (root["assets"] as? List<*>)?.mapNotNull { item ->
            val obj = item as? Map<*, *> ?: return@mapNotNull null
            val name = (obj["name"] as? String)?.trim().orEmpty()
            val url = (obj["browser_download_url"] as? String)?.trim().orEmpty()
            // Untrusted hosts never enter the candidate set: an untrusted APK
            // must not shadow a lower but downloadable one in version selection.
            if (name.isEmpty() || !isTrustedDownloadUrl(url)) return@mapNotNull null
            RawAsset(name = name, url = url, size = (obj["size"] as? Number)?.toLong() ?: 0L)
        }.orEmpty()

        val apkAssets = allAssets.filter { it.name.lowercase().endsWith(".apk") }
            .map { asset ->
                val lower = asset.name.lowercase()
                val priority = when {
                    lower.contains("wujie") && lower.contains("release") -> 0
                    lower.contains("wujie") && !lower.contains("debug") -> 1
                    lower.contains("wujie") -> 2
                    !lower.contains("debug") -> 3
                    else -> 4
                }
                asset to priority
            }.sortedBy { it.second }

        val bestApk = apkAssets.firstOrNull()?.first
        // Only the checksum asset that belongs to the chosen APK counts; a
        // `.sha256` for a different build must not be mistaken for its proof.
        val sha256Asset = bestApk?.let { apk ->
            allAssets.firstOrNull { it.name.lowercase() == apk.name.lowercase() + ".sha256" }
        }
        return ReleaseInfo(
            tagName = tagName,
            versionName = versionName,
            releaseNotes = body,
            htmlUrl = htmlUrl,
            apkName = bestApk?.name,
            apkDownloadUrl = bestApk?.url,
            apkSizeBytes = bestApk?.size ?: 0L,
            apkSha256Url = sha256Asset?.url,
        )
    }

    /**
     * Only HTTPS URLs on GitHub's own hosts may be fetched for update checks or
     * downloads. `browser_download_url` comes from a JSON payload, so never trust
     * its host implicitly; the OS still verifies the APK signature at install time,
     * this check guards what gets downloaded and prompted for in the first place.
     */
    fun isTrustedDownloadUrl(rawUrl: String): Boolean {
        return try {
            val url = URL(rawUrl)
            url.protocol.equals("https", ignoreCase = true) &&
                url.host.lowercase() in TRUSTED_DOWNLOAD_HOSTS
        } catch (e: Exception) {
            false
        }
    }

    private fun sha256Hex(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(32 * 1024)
            while (true) {
                val read = input.read(buf)
                if (read < 0) break
                digest.update(buf, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /**
     * Accepts a bare hex digest or a `sha256sum` line (`<hex>  <filename>`).
     * Fails closed on malformed input.
     */
    fun verifySha256Content(file: File, expected: String): Boolean {
        val token = expected.trim().split(Regex("\\s+")).firstOrNull()?.lowercase().orEmpty()
        if (token.length != 64 || token.any { it !in '0'..'9' && it !in 'a'..'f' }) return false
        return runCatching { sha256Hex(file) == token }.getOrDefault(false)
    }

    private fun downloadText(url: String): String {
        if (!isTrustedDownloadUrl(url)) {
            throw IllegalStateException("下載網址不受信任，拒絕下載。")
        }
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = READ_TIMEOUT_MS
                setRequestProperty("User-Agent", "WujieIME-Android")
            }
            val code = conn.responseCode
            if (code !in 200..299) throw IllegalStateException("下載雜湊檔失敗（HTTP $code)。")
            // Checksum files are a few hundred bytes; cap the read regardless.
            val bytes = conn.inputStream.use { it.readNBytes(4096) }
            return String(bytes, Charsets.UTF_8)
        } finally {
            conn?.disconnect()
        }
    }

    fun isValidApkHeader(file: File): Boolean {
        if (!file.isFile || file.length() < 4L) return false
        val header = ByteArray(4)
        FileInputStream(file).use { input ->
            if (input.read(header) != 4) return false
        }
        return header[0] == 0x50.toByte() &&
            header[1] == 0x4B.toByte() &&
            header[2] == 0x03.toByte() &&
            header[3] == 0x04.toByte()
    }

    fun downloadApk(
        context: Context,
        release: ReleaseInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit,
    ): File {
        val url = release.apkDownloadUrl
            ?: throw IllegalStateException("此版本未附帶 Android 安裝檔（.apk）。")
        if (!isTrustedDownloadUrl(url)) {
            throw IllegalStateException("下載網址不受信任，拒絕下載。")
        }
        val safeName = (release.apkName ?: "wujie-ime-${release.versionName}.apk")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Clean stale cached APKs to avoid wasting storage
        updatesDir.listFiles()?.forEach { old ->
            if (old.isFile && old.name != safeName) old.delete()
        }
        val target = File(updatesDir, safeName)
        val tmp = File(updatesDir, "$safeName.part")

        var conn: HttpURLConnection? = null
        try {
            conn = (URL(url).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                instanceFollowRedirects = true
                connectTimeout = CONNECT_TIMEOUT_MS
                readTimeout = 60_000
                setRequestProperty("User-Agent", "WujieIME-Android/${getCurrentVersionName(context)}")
            }
            val code = conn.responseCode
            if (code !in 200..299) {
                throw IllegalStateException("下載安裝檔失敗（HTTP $code）。")
            }
            val total = conn.contentLengthLong.takeIf { it > 0L } ?: release.apkSizeBytes
            var downloaded = 0L
            var lastNotifyMs = 0L
            BufferedInputStream(conn.inputStream).use { input ->
                FileOutputStream(tmp).use { output ->
                    val buf = ByteArray(32 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        val now = System.currentTimeMillis()
                        if (now - lastNotifyMs >= 200L) {
                            lastNotifyMs = now
                            onProgress(downloaded, total)
                        }
                    }
                    output.flush()
                }
            }
            onProgress(downloaded, total)
            if (!isValidApkHeader(tmp)) {
                tmp.delete()
                throw IllegalStateException("下載的檔案不是有效的 APK 安裝檔。")
            }
            // When the release publishes a `.sha256` for this APK, the download
            // must match it; a missing or mismatching checksum aborts the update
            // rather than installing an unverified file. Releases without one
            // keep the previous behaviour (OS signature check only).
            val sha256Url = release.apkSha256Url
            if (sha256Url != null) {
                val expected = downloadText(sha256Url)
                if (!verifySha256Content(tmp, expected)) {
                    tmp.delete()
                    throw IllegalStateException("下載的安裝檔雜湊不符（SHA-256），已捨棄，請重新下載。")
                }
            }
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            return target
        } catch (e: Exception) {
            tmp.delete()
            throw e
        } finally {
            conn?.disconnect()
        }
    }

    fun installApk(context: Context, apkFile: File): ApkInstallResult {
        if (!apkFile.isFile || !isValidApkHeader(apkFile)) {
            return ApkInstallResult.Error("安裝檔遺失或已損毀，請重新下載。")
        }
        if (!context.packageManager.canRequestPackageInstalls()) {
            return ApkInstallResult.NeedsInstallPermission
        }
        return try {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
                setAppPackageName(context.packageName)
            }
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                FileInputStream(apkFile).use { input ->
                    session.openWrite("wujie-ime-update.apk", 0, apkFile.length()).use { out ->
                        input.copyTo(out, bufferSize = 32 * 1024)
                        session.fsync(out)
                    }
                }
                val callbackIntent = Intent(context, UpdateInstallReceiver::class.java)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                val pendingIntent = PendingIntent.getBroadcast(context, sessionId, callbackIntent, flags)
                session.commit(pendingIntent.intentSender)
            }
            ApkInstallResult.PromptLaunched
        } catch (e: Exception) {
            ApkInstallResult.Error("啟動安裝程式失敗：${e.message ?: e.javaClass.simpleName}")
        }
    }

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "未知大小"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1.0) String.format(java.util.Locale.US, "%.1f MB", mb)
        else String.format(java.util.Locale.US, "%.0f KB", bytes / 1024.0)
    }

    /**
     * Minimal zero-dependency RFC 8259 JSON parser so unit tests work on pure JVM
     * without AndroidX or Robolectric stubs.
     */
    internal object MiniJson {
        /** A truncated or malformed container must reject the whole document, never yield a partial result. */
        private class ParseFailure : Exception()

        fun parse(src: String): Any? {
            val parser = Parser(src)
            return try {
                val result = parser.parseValue()
                if (parser.atEnd()) result else null // trailing content after the root value
            } catch (e: ParseFailure) {
                null
            }
        }

        private class Parser(private val s: String) {
            private var i = 0

            fun skipWs() {
                while (i < s.length && s[i] in " \t\r\n") i++
            }

            fun atEnd(): Boolean {
                skipWs()
                return i >= s.length
            }

            fun parseValue(): Any? {
                skipWs()
                if (i >= s.length) return null
                return when (s[i]) {
                    '{' -> parseObject()
                    '[' -> parseArray()
                    '"' -> parseString()
                    't' -> if (s.startsWith("true", i)) { i += 4; true } else null
                    'f' -> if (s.startsWith("false", i)) { i += 5; false } else null
                    'n' -> if (s.startsWith("null", i)) { i += 4; null } else null
                    '-', in '0'..'9' -> parseNumber()
                    else -> throw ParseFailure()
                }
            }

            private fun parseObject(): Map<String, Any?> {
                val map = LinkedHashMap<String, Any?>()
                i++ // '{'
                skipWs()
                if (i < s.length && s[i] == '}') { i++; return map }
                while (true) {
                    skipWs()
                    if (i >= s.length || s[i] != '"') throw ParseFailure()
                    val key = parseString()
                    skipWs()
                    if (i >= s.length || s[i] != ':') throw ParseFailure()
                    i++
                    map[key] = parseValue()
                    skipWs()
                    when {
                        i < s.length && s[i] == ',' -> i++
                        i < s.length && s[i] == '}' -> { i++; return map }
                        else -> throw ParseFailure()
                    }
                }
            }

            private fun parseArray(): List<Any?> {
                val list = ArrayList<Any?>()
                i++ // '['
                skipWs()
                if (i < s.length && s[i] == ']') { i++; return list }
                while (true) {
                    list.add(parseValue())
                    skipWs()
                    when {
                        i < s.length && s[i] == ',' -> i++
                        i < s.length && s[i] == ']' -> { i++; return list }
                        else -> throw ParseFailure()
                    }
                }
            }

            private fun parseString(): String {
                i++ // '"'
                val sb = StringBuilder()
                var closed = false
                while (i < s.length) {
                    val c = s[i++]
                    if (c == '"') { closed = true; break }
                    if (c == '\\' && i < s.length) {
                        when (val esc = s[i++]) {
                            '"' -> sb.append('"')
                            '\\' -> sb.append('\\')
                            '/' -> sb.append('/')
                            'b' -> sb.append('\b')
                            'f' -> sb.append('\u000C')
                            'n' -> sb.append('\n')
                            'r' -> sb.append('\r')
                            't' -> sb.append('\t')
                            'u' -> {
                                if (i + 4 > s.length) throw ParseFailure()
                                val code = s.substring(i, i + 4).toIntOrNull(16) ?: throw ParseFailure()
                                sb.append(code.toChar())
                                i += 4
                            }
                            else -> sb.append(esc)
                        }
                    } else {
                        sb.append(c)
                    }
                }
                if (!closed) throw ParseFailure()
                return sb.toString()
            }

            private fun parseNumber(): Number {
                val start = i
                if (s[i] == '-') i++
                var isFloat = false
                while (i < s.length && s[i] in "0123456789.eE+-") {
                    if (s[i] == '.' || s[i] == 'e' || s[i] == 'E') isFloat = true
                    i++
                }
                val token = s.substring(start, i)
                return if (isFloat) token.toDoubleOrNull() ?: 0.0 else token.toLongOrNull() ?: 0L
            }
        }
    }
}
