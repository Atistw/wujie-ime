package com.shanjie.ime

object VoiceResultBus {
    private const val RESULT_TTL_MS = 30_000L

    @Volatile private var pendingText: String? = null
    @Volatile private var pendingAtMs: Long = 0L
    @Volatile var proxyActive: Boolean = false
    @Volatile var onResultAvailable: (() -> Unit)? = null
    @Volatile var onProxyFinished: (() -> Unit)? = null
    @Volatile var lastDiagnostic: String = "尚未執行語音輸入"

    fun postResult(text: String, nowMs: Long = System.currentTimeMillis()) {
        val cleaned = text.trim()
        if (cleaned.isEmpty()) return
        pendingText = cleaned
        pendingAtMs = nowMs
        onResultAvailable?.invoke()
    }

    fun peekResult(nowMs: Long = System.currentTimeMillis()): String? {
        val text = pendingText ?: return null
        val age = nowMs - pendingAtMs
        if (age !in 0..RESULT_TTL_MS) {
            pendingText = null
            pendingAtMs = 0L
            return null
        }
        return text
    }

    fun consumeResult(nowMs: Long = System.currentTimeMillis()): String? {
        val text = pendingText ?: return null
        val age = nowMs - pendingAtMs
        pendingText = null
        pendingAtMs = 0L
        return if (age in 0..RESULT_TTL_MS) text else null
    }

    fun notifyProxyFinished() {
        proxyActive = false
        onProxyFinished?.invoke()
    }
}
