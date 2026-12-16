package com.shanjie.ime

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.HandlerThread
import android.text.InputType
import android.view.inputmethod.EditorInfo
import java.io.File
import java.io.FileOutputStream
import java.util.Locale

data class TelemetryStats(
    val lineCount: Int,
    val sizeBytes: Long,
)

data class TouchTapEvent(
    val ts: Long,
    val action: String,
    val geoLabel: String,
    val hitLabel: String,
    val hitboxShifted: Boolean,
    val dxNorm: Float,
    val dyNorm: Float,
    val downX: Int,
    val downY: Int,
    val upX: Int,
    val upY: Int,
    val keyW: Int,
    val keyH: Int,
    val altChar: Char?,
    val altRatio: Float,
    val nearestAltChar: Char?,
    val nearestAltRatio: Float,
    val geoWeight: Float,
    val primaryWeight: Float,
    val preBefore: String,
    val preAfter: String,
    val candidates: List<String>,
    val isPrediction: Boolean,
    val committed: String,
    val leftContext: String,
)

class TouchTelemetryLogger(
    private val context: Context,
) {
    companion object {
        const val FILE_NAME = "touch_telemetry.jsonl"
        const val PREF_ENABLED = "touch_telemetry_enabled"
        const val DEFAULT_ENABLED = false
        private const val MAX_FILE_BYTES = 4L * 1024L * 1024L

        fun isDebuggable(context: Context): Boolean =
            (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

        fun isEnabled(context: Context): Boolean {
            if (!isDebuggable(context)) return false
            return context.getSharedPreferences(ShanjieImeService.PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(PREF_ENABLED, DEFAULT_ENABLED)
        }

        fun setEnabled(context: Context, enabled: Boolean) {
            if (!isDebuggable(context)) return
            context.getSharedPreferences(ShanjieImeService.PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(PREF_ENABLED, enabled)
                .apply()
        }

        fun logFile(context: Context): File = File(context.filesDir, FILE_NAME)

        fun readStats(context: Context): TelemetryStats {
            val f = logFile(context)
            if (!f.isFile) return TelemetryStats(0, 0L)
            val bytes = f.length()
            val lines = runCatching {
                f.bufferedReader(Charsets.UTF_8).use { br ->
                    var count = 0
                    while (br.readLine() != null) count++
                    count
                }
            }.getOrDefault(0)
            return TelemetryStats(lines, bytes)
        }

        fun clear(context: Context) {
            val f = logFile(context)
            if (f.exists()) f.delete()
            val prev = File(context.filesDir, "touch_telemetry.prev.jsonl")
            if (prev.exists()) prev.delete()
        }

        fun isSensitiveField(info: EditorInfo?): Boolean {
            if (info == null) return false
            val inputType = info.inputType
            val klass = inputType and InputType.TYPE_MASK_CLASS
            val variation = inputType and InputType.TYPE_MASK_VARIATION
            if (klass == InputType.TYPE_CLASS_TEXT) {
                return variation == InputType.TYPE_TEXT_VARIATION_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD ||
                    variation == InputType.TYPE_TEXT_VARIATION_WEB_PASSWORD
            }
            if (klass == InputType.TYPE_CLASS_NUMBER) {
                return variation == InputType.TYPE_NUMBER_VARIATION_PASSWORD
            }
            return false
        }

        internal fun jsonStr(s: String): String {
            val sb = StringBuilder(s.length + 2)
            sb.append('"')
            for (ch in s) {
                when (ch) {
                    '\\' -> sb.append("\\\\")
                    '"' -> sb.append("\\\"")
                    '\n' -> sb.append("\\n")
                    '\r' -> sb.append("\\r")
                    '\t' -> sb.append("\\t")
                    else -> if (ch.code < 0x20) {
                        sb.append(String.format(Locale.US, "\\u%04x", ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
            sb.append('"')
            return sb.toString()
        }

        internal fun r3(v: Float): String = String.format(Locale.US, "%.3f", v)

        internal fun formatTapLine(e: TouchTapEvent): String {
            val sb = StringBuilder(256)
            sb.append("{\"ev\":\"tap\"")
            sb.append(",\"ts\":").append(e.ts)
            sb.append(",\"act\":").append(jsonStr(e.action))
            sb.append(",\"geo\":").append(jsonStr(e.geoLabel))
            sb.append(",\"hit\":").append(jsonStr(e.hitLabel))
            sb.append(",\"shifted\":").append(e.hitboxShifted)
            sb.append(",\"dx\":").append(r3(e.dxNorm))
            sb.append(",\"dy\":").append(r3(e.dyNorm))
            sb.append(",\"down\":[").append(e.downX).append(',').append(e.downY).append(']')
            sb.append(",\"up\":[").append(e.upX).append(',').append(e.upY).append(']')
            sb.append(",\"keySize\":[").append(e.keyW).append(',').append(e.keyH).append(']')
            if (e.altChar != null) {
                sb.append(",\"alt\":").append(jsonStr(e.altChar.toString()))
                sb.append(",\"altR\":").append(r3(e.altRatio))
            }
            if (e.nearestAltChar != null) {
                sb.append(",\"nearAlt\":").append(jsonStr(e.nearestAltChar.toString()))
                sb.append(",\"nearR\":").append(r3(e.nearestAltRatio))
            }
            if (e.geoWeight > 0f || e.primaryWeight > 0f) {
                sb.append(",\"geoW\":").append(r3(e.geoWeight))
                sb.append(",\"hitW\":").append(r3(e.primaryWeight))
            }
            sb.append(",\"pre0\":").append(jsonStr(e.preBefore))
            sb.append(",\"pre1\":").append(jsonStr(e.preAfter))
            sb.append(",\"cands\":[")
            e.candidates.take(5).forEachIndexed { idx, c ->
                if (idx > 0) sb.append(',')
                sb.append(jsonStr(c))
            }
            sb.append(']')
            if (e.isPrediction) sb.append(",\"pred\":true")
            if (e.committed.isNotEmpty()) sb.append(",\"out\":").append(jsonStr(e.committed))
            if (e.leftContext.isNotEmpty()) sb.append(",\"ctx\":").append(jsonStr(e.leftContext.takeLast(4)))
            sb.append('}')
            return sb.toString()
        }

        internal fun formatPickLine(
            ts: Long,
            index: Int,
            isPrediction: Boolean,
            preBefore: String,
            committed: String,
            candidatesBefore: List<String>,
            leftContext: String,
        ): String {
            val sb = StringBuilder(192)
            sb.append("{\"ev\":\"pick\"")
            sb.append(",\"ts\":").append(ts)
            sb.append(",\"idx\":").append(index)
            sb.append(",\"pred\":").append(isPrediction)
            sb.append(",\"pre0\":").append(jsonStr(preBefore))
            sb.append(",\"out\":").append(jsonStr(committed))
            sb.append(",\"cands\":[")
            candidatesBefore.take(5).forEachIndexed { i, c ->
                if (i > 0) sb.append(',')
                sb.append(jsonStr(c))
            }
            sb.append(']')
            if (leftContext.isNotEmpty()) sb.append(",\"ctx\":").append(jsonStr(leftContext.takeLast(4)))
            sb.append('}')
            return sb.toString()
        }

        internal fun formatMultiTouchLine(
            ts: Long,
            activeKey: String,
            secondKey: String,
            x: Int,
            y: Int,
            preedit: String,
        ): String {
            val sb = StringBuilder(128)
            sb.append("{\"ev\":\"multi_touch\"")
            sb.append(",\"ts\":").append(ts)
            sb.append(",\"active\":").append(jsonStr(activeKey))
            sb.append(",\"second\":").append(jsonStr(secondKey))
            sb.append(",\"pt\":[").append(x).append(',').append(y).append(']')
            sb.append(",\"pre\":").append(jsonStr(preedit))
            sb.append('}')
            return sb.toString()
        }
    }

    private val workerThread = HandlerThread("wujie-touch-telemetry").apply { start() }
    private val workerHandler = Handler(workerThread.looper)

    @Volatile
    private var pausedForPassword: Boolean = false

    fun updateInputField(info: EditorInfo?) {
        pausedForPassword = isSensitiveField(info)
    }

    private fun shouldRecord(): Boolean =
        !pausedForPassword && isEnabled(context)

    fun logTap(event: TouchTapEvent) {
        if (!shouldRecord()) return
        val line = formatTapLine(event)
        enqueueLine(line)
    }

    fun logCandidatePick(
        index: Int,
        isPrediction: Boolean,
        preBefore: String,
        committed: String,
        candidatesBefore: List<String>,
        leftContext: String,
    ) {
        if (!shouldRecord()) return
        val line = formatPickLine(
            ts = System.currentTimeMillis(),
            index = index,
            isPrediction = isPrediction,
            preBefore = preBefore,
            committed = committed,
            candidatesBefore = candidatesBefore,
            leftContext = leftContext,
        )
        enqueueLine(line)
    }

    fun logMultiTouch(activeKey: String, secondKey: String, x: Int, y: Int, preedit: String) {
        if (!shouldRecord()) return
        val line = formatMultiTouchLine(
            ts = System.currentTimeMillis(),
            activeKey = activeKey,
            secondKey = secondKey,
            x = x,
            y = y,
            preedit = preedit,
        )
        enqueueLine(line)
    }

    private fun enqueueLine(line: String) {
        workerHandler.post {
            runCatching {
                val f = logFile(context)
                if (f.isFile && f.length() > MAX_FILE_BYTES) {
                    val backup = File(context.filesDir, "touch_telemetry.prev.jsonl")
                    if (backup.exists()) backup.delete()
                    f.renameTo(backup)
                }
                FileOutputStream(f, true).use { fos ->
                    fos.write(line.toByteArray(Charsets.UTF_8))
                    fos.write('\n'.code)
                }
            }
        }
    }

    fun close() {
        workerThread.quitSafely()
    }
}
