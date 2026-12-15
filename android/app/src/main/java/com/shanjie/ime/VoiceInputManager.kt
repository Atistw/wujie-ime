package com.shanjie.ime

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import android.view.inputmethod.InputMethodManager
import android.widget.Toast

data class VoiceCapabilities(
    val hasMicPermission: Boolean,
    val hasDefaultRecognizer: Boolean,
    val hasOnDeviceRecognizer: Boolean,
    val services: List<VoiceServiceCandidate>,
    val voiceImes: List<VoiceImeCandidate>,
    val hasRecognizeIntent: Boolean,
) {
    val preferredService: VoiceServiceCandidate?
        get() = VoiceInputResolver.pickPreferredService(services)

    fun summaryLines(): List<String> = listOf(
        "麥克風權限：${if (hasMicPermission) "已授權" else "未授權（請點下方開啟）"}",
        "系統預設語音：${if (hasDefaultRecognizer) "可用" else "不可用"}｜離線裝置辨識：${if (hasOnDeviceRecognizer) "可用" else "不可用"}",
        "系統語音引擎：${
            if (services.isEmpty()) "未偵測到（需在 Play 商店安裝「Google 語音服務」）"
            else services.joinToString(", ") { it.packageName }
        }",
        "語音輸入法：${
            if (voiceImes.isEmpty()) "無已啟用的語音輸入法"
            else voiceImes.joinToString(", ") { it.label }
        }",
        "系統語音視窗：${if (hasRecognizeIntent) "可用" else "不可用"}",
        "最近一次紀錄：${VoiceResultBus.lastDiagnostic}",
    )
}

private sealed class RecognizerAttempt(val label: String) {
    object DefaultSystem : RecognizerAttempt("系統預設語音")
    object OnDevice : RecognizerAttempt("裝置離線語音")
    data class ExplicitService(val service: VoiceServiceCandidate) : RecognizerAttempt(service.packageName)
}

class VoiceInputManager(
    private val context: Context,
    private val onListeningChanged: (Boolean) -> Unit,
    private val onTextRecognized: (String) -> Unit,
    private val onSwitchVoiceIme: (imeId: String, subtypeHashCode: Int) -> Boolean,
    private val onStatusMessage: (String) -> Unit = {},
) {
    companion object {
        private const val TAG = "ShanjieVoice"
        private const val STARTUP_TIMEOUT_MS = 3_500L
        private val VOICE_IME_PACKAGES = setOf(
            "com.google.android.tts",
            "com.google.android.googlequicksearchbox",
        )

        fun probeCapabilities(context: Context): VoiceCapabilities {
            val pm = context.packageManager
            val hasMic = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED

            val hasDefault = runCatching {
                SpeechRecognizer.isRecognitionAvailable(context)
            }.getOrDefault(false)

            val hasOnDevice = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching {
                    SpeechRecognizer.isOnDeviceRecognitionAvailable(context)
                }.getOrDefault(false)
            } else {
                false
            }

            val services = runCatching {
                pm.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0)
                    .mapNotNull { ri ->
                        val si = ri.serviceInfo ?: return@mapNotNull null
                        VoiceServiceCandidate(si.packageName, si.name)
                    }
                    .distinct()
            }.getOrDefault(emptyList())

            val voiceImes = runCatching {
                val imm = context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager
                val list = mutableListOf<VoiceImeCandidate>()
                imm?.enabledInputMethodList?.forEach { imi ->
                    if (imi.packageName == context.packageName) return@forEach
                    var added = false
                    for (i in 0 until imi.subtypeCount) {
                        val sub = imi.getSubtypeAt(i)
                        if (sub.mode.equals("voice", ignoreCase = true)) {
                            val label = imi.loadLabel(pm)?.toString().orEmpty().ifBlank { imi.packageName }
                            list.add(VoiceImeCandidate(imi.id, sub.hashCode(), label))
                            added = true
                            break
                        }
                    }
                    if (!added && imi.packageName in VOICE_IME_PACKAGES) {
                        val label = imi.loadLabel(pm)?.toString().orEmpty().ifBlank { imi.packageName }
                        list.add(VoiceImeCandidate(imi.id, 0, label))
                    }
                }
                list
            }.getOrDefault(emptyList())

            val hasIntent = runCatching {
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).resolveActivity(pm) != null
            }.getOrDefault(false)

            return VoiceCapabilities(
                hasMicPermission = hasMic,
                hasDefaultRecognizer = hasDefault,
                hasOnDeviceRecognizer = hasOnDevice,
                services = services,
                voiceImes = voiceImes,
                hasRecognizeIntent = hasIntent,
            )
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private var startupTimeoutRunnable: Runnable? = null
    private var recognizer: SpeechRecognizer? = null
    private var listening: Boolean = false
    private var lastSimplified: Boolean = false
    private var activeAttemptToken: Int = 0
    private val attemptTrace = mutableListOf<String>()

    fun toggle(simplified: Boolean) {
        if (listening) {
            stopListening()
            return
        }
        lastSimplified = simplified
        attemptTrace.clear()
        val caps = probeCapabilities(context)
        val preferIntent = context.getSharedPreferences(ShanjieImeService.PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(ShanjieImeService.PREF_VOICE_USE_INTENT, ShanjieImeService.DEFAULT_VOICE_USE_INTENT)
        val route = VoiceInputResolver.resolveRoute(
            services = caps.services,
            hasMicPermission = caps.hasMicPermission,
            voiceImes = caps.voiceImes,
            hasRecognizeIntent = caps.hasRecognizeIntent,
            selfPackage = context.packageName,
            hasDefaultRecognizer = caps.hasDefaultRecognizer,
            hasOnDeviceRecognizer = caps.hasOnDeviceRecognizer,
            preferRecognizeIntent = preferIntent,
        )
        executeRoute(route, caps, simplified)
    }

    fun launchSystemVoiceDialog(simplified: Boolean) {
        cancelStartupTimeout()
        releaseRecognizer()
        setListening(false)
        val caps = probeCapabilities(context)
        if (!caps.hasRecognizeIntent) {
            reportNotice("此裝置無可用系統語音視窗")
            return
        }
        VoiceResultBus.lastDiagnostic = "手動開啟系統語音視窗"
        onStatusMessage("開啟系統語音視窗…")
        launchProxy(VoiceInputProxyActivity.MODE_RECOGNIZE_INTENT, simplified)
    }

    fun stopListening() {
        cancelStartupTimeout()
        val rec = recognizer
        if (rec != null) {
            runCatching { rec.stopListening() }
        }
        setListening(false)
    }

    fun destroy() {
        activeAttemptToken++
        cancelStartupTimeout()
        releaseRecognizer()
        setListening(false)
    }

    private fun cancelStartupTimeout() {
        startupTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        startupTimeoutRunnable = null
    }

    private fun recordTrace(entry: String) {
        attemptTrace.add(entry)
        VoiceResultBus.lastDiagnostic = attemptTrace.joinToString(" → ")
    }

    private fun reportNotice(msg: String) {
        VoiceResultBus.lastDiagnostic = if (attemptTrace.isEmpty()) msg else "${attemptTrace.joinToString(" → ")}｜$msg"
        onStatusMessage(msg)
        Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
    }

    private fun executeRoute(route: VoiceRoute, caps: VoiceCapabilities, simplified: Boolean) {
        when (route) {
            is VoiceRoute.InImeRecognizer -> {
                val attempts = buildAttempts(caps)
                if (attempts.isEmpty()) {
                    fallbackAfterError(caps, simplified, "未偵測到可用語音引擎")
                } else {
                    tryNextAttempt(attempts, 0, caps, simplified)
                }
            }
            is VoiceRoute.RequestMicPermission -> {
                VoiceResultBus.lastDiagnostic = "尚未開啟麥克風權限，嘗試開啟授權視窗"
                onStatusMessage("需開啟麥克風權限（若未彈窗請進嘸界輸入法設定授權）")
                launchProxy(VoiceInputProxyActivity.MODE_REQUEST_MIC, simplified)
            }
            is VoiceRoute.SwitchVoiceIme -> {
                VoiceResultBus.lastDiagnostic = "切換至語音輸入法：${route.ime.label}"
                if (!onSwitchVoiceIme(route.ime.imeId, route.ime.subtypeHashCode)) {
                    if (caps.hasRecognizeIntent) {
                        launchProxy(VoiceInputProxyActivity.MODE_RECOGNIZE_INTENT, simplified)
                    } else {
                        showUnavailableHint()
                    }
                }
            }
            VoiceRoute.LaunchRecognizerIntent -> {
                VoiceResultBus.lastDiagnostic = "啟動系統語音辨識視窗"
                onStatusMessage("開啟系統語音視窗…")
                launchProxy(VoiceInputProxyActivity.MODE_RECOGNIZE_INTENT, simplified)
            }
            VoiceRoute.Unavailable -> showUnavailableHint()
        }
    }

    private fun buildAttempts(caps: VoiceCapabilities): List<RecognizerAttempt> {
        val list = mutableListOf<RecognizerAttempt>()
        val orderedServices = VoiceInputResolver.orderServices(caps.services, context.packageName)
        if (caps.hasDefaultRecognizer) {
            list.add(RecognizerAttempt.DefaultSystem)
        }
        if (caps.hasOnDeviceRecognizer && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            list.add(RecognizerAttempt.OnDevice)
        }
        orderedServices.forEach { svc ->
            list.add(RecognizerAttempt.ExplicitService(svc))
        }
        return list
    }

    private fun createRecognizer(attempt: RecognizerAttempt): SpeechRecognizer? {
        return runCatching {
            when (attempt) {
                RecognizerAttempt.DefaultSystem -> SpeechRecognizer.createSpeechRecognizer(context)
                RecognizerAttempt.OnDevice -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                    } else {
                        null
                    }
                }
                is RecognizerAttempt.ExplicitService -> {
                    val component = ComponentName(attempt.service.packageName, attempt.service.className)
                    SpeechRecognizer.createSpeechRecognizer(context, component)
                }
            }
        }.onFailure { err ->
            Log.e(TAG, "createRecognizer failed for ${attempt.label}", err)
        }.getOrNull()
    }

    private fun tryNextAttempt(
        attempts: List<RecognizerAttempt>,
        index: Int,
        caps: VoiceCapabilities,
        simplified: Boolean,
    ) {
        cancelStartupTimeout()
        if (index >= attempts.size) {
            fallbackAfterError(caps, simplified, "背景語音引擎皆無法啟動")
            return
        }
        val attempt = attempts[index]
        val token = ++activeAttemptToken
        releaseRecognizer()
        val rec = createRecognizer(attempt)
        if (rec == null) {
            recordTrace("${attempt.label}:建立失敗")
            tryNextAttempt(attempts, index + 1, caps, simplified)
            return
        }

        val lang = if (simplified) "zh-CN" else "zh-TW"
        recognizer = rec
        VoiceResultBus.lastDiagnostic = (attemptTrace + "啟動收音中（${attempt.label}）").joinToString(" → ")
        onStatusMessage("連線語音中…（${attempt.label}）")

        var ready = false

        rec.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                if (token != activeAttemptToken) return
                ready = true
                cancelStartupTimeout()
                VoiceResultBus.lastDiagnostic = "已就緒，請說話（${attempt.label}）"
                onStatusMessage("請說話…（${attempt.label}）")
                setListening(true)
            }

            override fun onBeginningOfSpeech() {
                if (token != activeAttemptToken) return
                ready = true
                cancelStartupTimeout()
            }

            override fun onRmsChanged(rmsdB: Float) {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() {
                if (token != activeAttemptToken) return
                setListening(false)
            }

            override fun onError(error: Int) {
                if (token != activeAttemptToken) return
                cancelStartupTimeout()
                Log.w(TAG, "SpeechRecognizer error=$error attempt=${attempt.label}")
                releaseRecognizer()
                setListening(false)
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT,
                    -> {
                        if (ready) {
                            reportNotice("沒辨識到語音，請再說一次")
                        } else {
                            recordTrace("${attempt.label}:未就緒錯誤($error)")
                            tryNextAttempt(attempts, index + 1, caps, simplified)
                        }
                    }
                    SpeechRecognizer.ERROR_AUDIO ->
                        reportNotice("麥克風收音失敗，請確認未被其他程式佔用")
                    else -> {
                        recordTrace("${attempt.label}:錯誤($error)")
                        if (index + 1 < attempts.size) {
                            tryNextAttempt(attempts, index + 1, caps, simplified)
                        } else if (error == SpeechRecognizer.ERROR_NETWORK || error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT) {
                            reportNotice("語音辨識網路連線失敗($error)，請檢查網路或 VPN")
                        } else {
                            fallbackAfterError(caps, simplified, "${attempt.label} 回傳錯誤($error)")
                        }
                    }
                }
            }

            override fun onResults(results: Bundle?) {
                if (token != activeAttemptToken) return
                cancelStartupTimeout()
                val best = results
                    ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()
                    ?.trim()
                    .orEmpty()
                releaseRecognizer()
                setListening(false)
                if (best.isNotEmpty()) {
                    VoiceResultBus.lastDiagnostic = "辨識成功（${attempt.label}）"
                    onStatusMessage("")
                    onTextRecognized(best)
                } else {
                    reportNotice("沒辨識到文字")
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {}
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang)
            putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
        }

        val timeoutTask = Runnable {
            if (token != activeAttemptToken || ready) return@Runnable
            Log.w(TAG, "SpeechRecognizer startup timeout for ${attempt.label}")
            releaseRecognizer()
            setListening(false)
            recordTrace("${attempt.label}:逾時(3.5s)")
            tryNextAttempt(attempts, index + 1, caps, simplified)
        }
        startupTimeoutRunnable = timeoutTask
        mainHandler.postDelayed(timeoutTask, STARTUP_TIMEOUT_MS)

        setListening(true)
        runCatching {
            rec.startListening(intent)
        }.onFailure { err ->
            Log.e(TAG, "startListening failed for ${attempt.label}", err)
            cancelStartupTimeout()
            releaseRecognizer()
            setListening(false)
            recordTrace("${attempt.label}:例外(${err.javaClass.simpleName})")
            tryNextAttempt(attempts, index + 1, caps, simplified)
        }
    }

    private fun fallbackAfterError(caps: VoiceCapabilities, simplified: Boolean, reason: String) {
        val next = VoiceInputResolver.resolveFallbackAfterRecognizerError(
            voiceImes = caps.voiceImes,
            hasRecognizeIntent = caps.hasRecognizeIntent,
        )
        when (next) {
            is VoiceRoute.SwitchVoiceIme -> {
                recordTrace("改切語音輸入法(${next.ime.label})")
                if (!onSwitchVoiceIme(next.ime.imeId, next.ime.subtypeHashCode)) {
                    if (caps.hasRecognizeIntent) {
                        recordTrace("改開系統語音視窗")
                        launchProxy(VoiceInputProxyActivity.MODE_RECOGNIZE_INTENT, simplified)
                    } else {
                        reportNotice("$reason，請進嘸界輸入法設定頁查看語音診斷")
                    }
                }
            }
            VoiceRoute.LaunchRecognizerIntent -> {
                recordTrace("改開系統語音視窗")
                onStatusMessage("背景引擎無回應，改開系統語音視窗…")
                launchProxy(VoiceInputProxyActivity.MODE_RECOGNIZE_INTENT, simplified)
            }
            else -> reportNotice("$reason，請至嘸界輸入法設定頁查看語音診斷")
        }
    }

    private fun launchProxy(mode: String, simplified: Boolean) {
        val lang = if (simplified) "zh-CN" else "zh-TW"
        val intent = Intent(context, VoiceInputProxyActivity::class.java).apply {
            putExtra(VoiceInputProxyActivity.EXTRA_MODE, mode)
            putExtra(VoiceInputProxyActivity.EXTRA_LANGUAGE, lang)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION or Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS)
        }
        runCatching {
            context.startActivity(intent)
        }.onFailure { err ->
            Log.e(TAG, "Failed to launch VoiceInputProxyActivity", err)
            reportNotice("無法開啟語音視窗，請進嘸界輸入法設定頁授權並測試")
        }
    }

    private fun showUnavailableHint() {
        reportNotice("未偵測到語音引擎，請進嘸界輸入法設定頁安裝「Google 語音服務」")
    }

    private fun releaseRecognizer() {
        val rec = recognizer
        recognizer = null
        if (rec != null) {
            runCatching { rec.cancel() }
            runCatching { rec.destroy() }
        }
    }

    private fun setListening(active: Boolean) {
        if (listening != active) {
            listening = active
            onListeningChanged(active)
        }
    }
}
