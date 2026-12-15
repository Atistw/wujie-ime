package com.shanjie.ime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class VoiceInputResolverTest {
    @Test
    fun prefersGoogleTtsOverGoogleAppAndThirdParty() {
        val services = listOf(
            VoiceServiceCandidate("com.iflytek.vflynote", "com.iflytek.VoiceSvc"),
            VoiceServiceCandidate("com.google.android.googlequicksearchbox", "com.google.VoiceSvc"),
            VoiceServiceCandidate("com.google.android.tts", "com.google.android.apps.speech.tts.googletts.service.GoogleTTSRecognitionService"),
        )
        val picked = VoiceInputResolver.pickPreferredService(services)
        assertEquals("com.google.android.tts", picked?.packageName)
    }

    @Test
    fun skipsSelfPackage() {
        val services = listOf(
            VoiceServiceCandidate("io.github.atistw.wujie.ime", "io.github.atistw.wujie.ime.Fake"),
            VoiceServiceCandidate("com.lenovo.voice", "com.lenovo.voice.Svc"),
        )
        val picked = VoiceInputResolver.pickPreferredService(services)
        assertEquals("com.lenovo.voice", picked?.packageName)
    }

    @Test
    fun resolvesInImeRecognizerWhenServiceAndMicPermissionPresent() {
        val svc = VoiceServiceCandidate("com.google.android.tts", "Svc")
        val route = VoiceInputResolver.resolveRoute(
            services = listOf(svc),
            hasMicPermission = true,
            voiceImes = emptyList(),
            hasRecognizeIntent = true,
        )
        assertEquals(VoiceRoute.InImeRecognizer(svc), route)
    }

    @Test
    fun requestsMicPermissionWhenServiceExistsWithoutPermission() {
        val svc = VoiceServiceCandidate("com.google.android.tts", "Svc")
        val route = VoiceInputResolver.resolveRoute(
            services = listOf(svc),
            hasMicPermission = false,
            voiceImes = listOf(VoiceImeCandidate("gboard/voice", 1, "Google 語音")),
            hasRecognizeIntent = true,
        )
        assertEquals(VoiceRoute.RequestMicPermission(svc), route)
    }

    @Test
    fun fallsBackToVoiceImeThenIntentThenUnavailable() {
        val ime = VoiceImeCandidate("gboard/voice", 42, "Google 語音")
        assertEquals(
            VoiceRoute.SwitchVoiceIme(ime),
            VoiceInputResolver.resolveRoute(emptyList(), false, listOf(ime), true),
        )
        assertEquals(
            VoiceRoute.LaunchRecognizerIntent,
            VoiceInputResolver.resolveRoute(emptyList(), false, emptyList(), true),
        )
        assertEquals(
            VoiceRoute.Unavailable,
            VoiceInputResolver.resolveRoute(emptyList(), false, emptyList(), false),
        )
    }

    @Test
    fun voiceResultBusConsumesOnceAndRespectsTtl() {
        VoiceResultBus.consumeResult(nowMs = 1_000L)
        VoiceResultBus.postResult("早安你好", nowMs = 10_000L)
        assertEquals("早安你好", VoiceResultBus.consumeResult(nowMs = 12_000L))
        assertNull(VoiceResultBus.consumeResult(nowMs = 12_001L))

        VoiceResultBus.postResult("過期測試", nowMs = 10_000L)
        assertNull(VoiceResultBus.consumeResult(nowMs = 45_000L))
    }

    @Test
    fun voiceResultBusPeekDoesNotConsumeUntilCommitted() {
        VoiceResultBus.consumeResult(nowMs = 1_000L)
        VoiceResultBus.proxyActive = true
        var notified = false
        VoiceResultBus.onProxyFinished = { notified = true }
        VoiceResultBus.postResult("測試上字", nowMs = 10_000L)
        assertEquals("測試上字", VoiceResultBus.peekResult(nowMs = 11_000L))
        assertEquals("測試上字", VoiceResultBus.peekResult(nowMs = 12_000L))
        VoiceResultBus.notifyProxyFinished()
        assertFalse(VoiceResultBus.proxyActive)
        assertTrue(notified)
        assertEquals("測試上字", VoiceResultBus.consumeResult(nowMs = 12_500L))
        assertNull(VoiceResultBus.peekResult(nowMs = 12_600L))
        VoiceResultBus.onProxyFinished = null
    }

    @Test
    fun controllerVoiceFlowRespectsSimplifiedMode() {
        val committed = mutableListOf<String>()
        var voiceStarted = 0
        val host = object : ImeHost {
            override fun commitText(text: String) { committed.add(text) }
            override fun setComposingText(text: String) {}
            override fun deleteSurroundingChar() {}
            override fun sendEnter() {}
            override fun switchToNextIme() {}
            override fun showImePicker() {}
            override fun openImportSettings() {}
            override fun getLeftContext(maxChars: Int): String = ""
            override fun startVoiceInput() { voiceStarted++ }
            override fun onUiStateChanged(state: UiState) {}
        }
        val controller = ImeController(host)
        controller.onVoiceClick()
        assertEquals(1, voiceStarted)

        controller.setVoiceListening(true)
        assertTrue(controller.currentState().voiceListening)
        controller.setVoiceListening(false)
        assertFalse(controller.currentState().voiceListening)

        controller.setSimplified(true)
        controller.onVoiceResult("這是語音測試")
        assertEquals(listOf("这是语音测试"), committed)
    }

    @Test
    fun ordersServicesWithGooglePackagesFirst() {
        val services = listOf(
            VoiceServiceCandidate("com.lenovo.voice", "SvcL"),
            VoiceServiceCandidate("com.google.android.as", "SvcAs"),
            VoiceServiceCandidate("com.google.android.googlequicksearchbox", "SvcG"),
            VoiceServiceCandidate("com.google.android.tts", "SvcTts"),
        )
        val ordered = VoiceInputResolver.orderServices(services)
        assertEquals(
            listOf(
                "com.google.android.tts",
                "com.google.android.googlequicksearchbox",
                "com.google.android.as",
                "com.lenovo.voice",
            ),
            ordered.map { it.packageName },
        )
    }

    @Test
    fun resolvesInImeRecognizerWhenOnlyDefaultOrOnDeviceRecognizerAvailable() {
        val route = VoiceInputResolver.resolveRoute(
            services = emptyList(),
            hasMicPermission = true,
            voiceImes = emptyList(),
            hasRecognizeIntent = false,
            hasDefaultRecognizer = true,
        )
        assertEquals(VoiceRoute.InImeRecognizer(null), route)

        val onDeviceRoute = VoiceInputResolver.resolveRoute(
            services = emptyList(),
            hasMicPermission = false,
            voiceImes = emptyList(),
            hasRecognizeIntent = false,
            hasOnDeviceRecognizer = true,
        )
        assertEquals(VoiceRoute.RequestMicPermission(null), onDeviceRoute)
    }

    @Test
    fun excludesClaudeAndRespectsPreferRecognizeIntent() {
        val services = listOf(
            VoiceServiceCandidate("com.anthropic.claude", "com.anthropic.claude.VoiceSvc"),
            VoiceServiceCandidate("com.google.android.tts", "com.google.TtsSvc"),
        )
        val ordered = VoiceInputResolver.orderServices(services)
        assertEquals(listOf("com.google.android.tts"), ordered.map { it.packageName })

        val route = VoiceInputResolver.resolveRoute(
            services = services,
            hasMicPermission = true,
            voiceImes = emptyList(),
            hasRecognizeIntent = true,
            preferRecognizeIntent = true,
        )
        assertEquals(VoiceRoute.LaunchRecognizerIntent, route)
    }
}
