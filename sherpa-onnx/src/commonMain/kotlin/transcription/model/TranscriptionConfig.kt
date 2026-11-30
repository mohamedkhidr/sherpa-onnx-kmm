package transcription.model

import kotlinx.serialization.Serializable

@Serializable
data class TranscriptionConfig(
    val mode: TranscriptionMode = TranscriptionMode.REALTIME_DICTATION,
    val engineType: TranscriptionEngineType = TranscriptionEngineType.AUTO_ROUTER,
    val hardwareAccelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
    val numThreads: Int = 2,
    val cloudProvider: CloudProvider = CloudProvider.NONE,
    val cloudApiKey: String = "",
    val cloudBaseUrl: String = "",
    val language: String = "auto",
    val autoDetectLanguage: Boolean = true,
    val parakeetSupportedLanguages: Set<String> = DEFAULT_PARAKEET_EURO_LANGUAGES,
    val enableVAD: Boolean = true,
    val vadThreshold: Float = 0.5f,
    val vadMinSilenceSec: Float = 0.25f,
    val vadMinSpeechSec: Float = 0.25f,
    val enableSpeechEnhancement: Boolean = false,
    val enableDiarization: Boolean = false,
    val diarizationNumSpeakers: Int = -1,
    val diarizationThreshold: Float = 0.5f,
    val enableCleaner: Boolean = true,
    val enableSentenceStructuring: Boolean = true,
    val realtimeStrategy: RealtimeStrategyType = RealtimeStrategyType.VAD_REDECODING,
    val promptContext: String = "",
    val sampleRate: Int = 16000,
    val minRealtimeChunkSec: Float = 1.0f,
    val vadSilenceEndpointMs: Long = 500L,
    val maxFileChunkSec: Int = 28
) {
    companion object {
        /**
         * 25 European languages supported by NVIDIA Parakeet TDT 0.6B v3.
         */
        val DEFAULT_PARAKEET_EURO_LANGUAGES = setOf(
            "bg", "hr", "cs", "da", "nl", "en", "et", "fi", "fr", "de",
            "el", "hu", "it", "lv", "lt", "mt", "pl", "pt", "ro", "sk",
            "sl", "es", "sv", "ru", "uk"
        )
    }
}
