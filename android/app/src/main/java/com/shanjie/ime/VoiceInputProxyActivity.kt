package com.shanjie.ime

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.speech.RecognizerIntent
import android.widget.Toast

class VoiceInputProxyActivity : Activity() {
    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_LANGUAGE = "language"
        const val MODE_REQUEST_MIC = "request_mic"
        const val MODE_RECOGNIZE_INTENT = "recognize_intent"

        private const val REQ_MIC_PERMISSION = 2001
        private const val REQ_SPEECH_INTENT = 2002
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VoiceResultBus.proxyActive = true
        when (intent?.getStringExtra(EXTRA_MODE)) {
            MODE_REQUEST_MIC -> handleRequestMic()
            MODE_RECOGNIZE_INTENT -> handleRecognizeIntent()
            else -> finishQuietly()
        }
    }

    override fun onDestroy() {
        VoiceResultBus.notifyProxyFinished()
        super.onDestroy()
    }

    private fun finishQuietly() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun handleRequestMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "麥克風權限已開啟，請再點一次「語音」", Toast.LENGTH_SHORT).show()
            finishQuietly()
            return
        }
        requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC_PERMISSION)
    }

    private fun handleRecognizeIntent() {
        val lang = intent?.getStringExtra(EXTRA_LANGUAGE) ?: "zh-TW"
        val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
            putExtra(RecognizerIntent.EXTRA_PROMPT, "請開始說話…")
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }
        VoiceResultBus.lastDiagnostic = "已開啟系統語音視窗，等待辨識…"
        runCatching {
            @Suppress("DEPRECATION")
            startActivityForResult(speechIntent, REQ_SPEECH_INTENT)
        }.onFailure { err ->
            VoiceResultBus.lastDiagnostic = "系統語音視窗啟動失敗：${err.javaClass.simpleName}"
            Toast.makeText(this, "無法啟動系統語音辨識視窗", Toast.LENGTH_SHORT).show()
            finishQuietly()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC_PERMISSION) {
            val granted = grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED
            if (granted) {
                Toast.makeText(this, "已取得麥克風權限，請再點一次「語音」開始說話", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "未授予麥克風權限，無法直接在鍵盤內收音", Toast.LENGTH_SHORT).show()
            }
            finishQuietly()
        }
    }

    @Deprecated("Uses platform Activity result without AndroidX dependency")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == REQ_SPEECH_INTENT) {
            if (resultCode == RESULT_OK) {
                val results = data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                val first = results?.firstOrNull()?.trim().orEmpty()
                if (first.isNotEmpty()) {
                    val preview = if (first.length > 16) first.take(16) + "…" else first
                    VoiceResultBus.lastDiagnostic = "系統語音視窗辨識成功：「$preview」（等待上字…）"
                    VoiceResultBus.postResult(first)
                } else {
                    VoiceResultBus.lastDiagnostic = "系統語音視窗未回傳文字"
                }
            } else {
                VoiceResultBus.lastDiagnostic = "系統語音視窗已取消或結束（code=$resultCode）"
            }
            finishQuietly()
        }
    }
}
