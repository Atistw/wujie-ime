package com.shanjie.ime

data class VoiceServiceCandidate(
    val packageName: String,
    val className: String,
)

data class VoiceImeCandidate(
    val imeId: String,
    val subtypeHashCode: Int,
    val label: String,
)

sealed class VoiceRoute {
    data class InImeRecognizer(val service: VoiceServiceCandidate?) : VoiceRoute()
    data class RequestMicPermission(val service: VoiceServiceCandidate?) : VoiceRoute()
    data class SwitchVoiceIme(val ime: VoiceImeCandidate) : VoiceRoute()
    object LaunchRecognizerIntent : VoiceRoute()
    object Unavailable : VoiceRoute()
}

object VoiceInputResolver {
    private val PREFERRED_PACKAGES = listOf(
        "com.google.android.tts",
        "com.google.android.googlequicksearchbox",
        "com.google.android.as",
    )

    // Non-IME assistant apps that register RecognitionService but cannot serve general keyboard dictation.
    private val EXCLUDED_PACKAGES = setOf(
        "com.anthropic.claude",
    )

    fun orderServices(
        services: List<VoiceServiceCandidate>,
        selfPackage: String = "io.github.atistw.wujie.ime",
    ): List<VoiceServiceCandidate> {
        return services
            .filter {
                it.packageName.isNotBlank() &&
                    it.className.isNotBlank() &&
                    it.packageName != selfPackage &&
                    it.packageName !in EXCLUDED_PACKAGES
            }
            .distinct()
            .sortedBy { cand ->
                val idx = PREFERRED_PACKAGES.indexOf(cand.packageName)
                if (idx >= 0) idx else PREFERRED_PACKAGES.size
            }
    }

    fun pickPreferredService(
        services: List<VoiceServiceCandidate>,
        selfPackage: String = "io.github.atistw.wujie.ime",
    ): VoiceServiceCandidate? = orderServices(services, selfPackage).firstOrNull()

    fun resolveRoute(
        services: List<VoiceServiceCandidate>,
        hasMicPermission: Boolean,
        voiceImes: List<VoiceImeCandidate>,
        hasRecognizeIntent: Boolean,
        selfPackage: String = "io.github.atistw.wujie.ime",
        hasDefaultRecognizer: Boolean = false,
        hasOnDeviceRecognizer: Boolean = false,
        preferRecognizeIntent: Boolean = false,
    ): VoiceRoute {
        if (preferRecognizeIntent && hasRecognizeIntent) {
            return VoiceRoute.LaunchRecognizerIntent
        }
        val preferred = pickPreferredService(services, selfPackage)
        if (preferred != null || hasDefaultRecognizer || hasOnDeviceRecognizer) {
            return if (hasMicPermission) {
                VoiceRoute.InImeRecognizer(preferred)
            } else {
                VoiceRoute.RequestMicPermission(preferred)
            }
        }
        return resolveFallbackAfterRecognizerError(voiceImes, hasRecognizeIntent)
    }

    fun resolveFallbackAfterRecognizerError(
        voiceImes: List<VoiceImeCandidate>,
        hasRecognizeIntent: Boolean,
    ): VoiceRoute {
        if (voiceImes.isNotEmpty()) {
            return VoiceRoute.SwitchVoiceIme(voiceImes.first())
        }
        if (hasRecognizeIntent) {
            return VoiceRoute.LaunchRecognizerIntent
        }
        return VoiceRoute.Unavailable
    }
}
