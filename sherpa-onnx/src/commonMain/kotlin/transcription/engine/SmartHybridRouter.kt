package transcription.engine

import transcription.model.TranscriptionConfig
import transcription.model.TranscriptionEngineType

/**
 * Smart Hybrid Router that dynamically classifies spoken language via SLID (Whisper SLID)
 * and switches to the best engine:
 * - Parakeet for English and 25 supported European languages (ultra-fast, monotonic)
 * - SenseVoice for Cantonese (yue / zh-HK), Mandarin, Japanese, Korean
 * - Whisper for all other 99+ languages (with Local Agreement & prompt chaining)
 * - Online Streaming Zipformer when selected
 * - Cloud API when configured
 */
class SmartHybridRouter(
    private val config: TranscriptionConfig,
    private val parakeetEngine: AsrEngine,
    private val whisperEngine: AsrEngine,
    private val senseVoiceEngine: AsrEngine? = null,
    private val cloudEngine: AsrEngine? = null,
    private val languageIdentifier: LanguageIdentifier? = null
) {
    private var resolvedEngine: AsrEngine? = null
    private var detectedLanguage: String? = null
    private val preDecisionBuffer = mutableListOf<Float>()
    private var isResolved = false

    fun getSenseVoiceEngine(): AsrEngine? = senseVoiceEngine

    init {
        when (config.engineType) {
            TranscriptionEngineType.PARAKEET_ONNX -> {
                resolvedEngine = parakeetEngine
                if (!config.autoDetectLanguage && config.language.isNotBlank() && config.language != "auto") {
                    detectedLanguage = config.language
                }
                isResolved = true
            }
            TranscriptionEngineType.WHISPER_ONNX -> {
                resolvedEngine = whisperEngine
                if (!config.autoDetectLanguage && config.language.isNotBlank() && config.language != "auto") {
                    detectedLanguage = config.language
                }
                isResolved = true
            }
            TranscriptionEngineType.SENSE_VOICE_ONNX -> {
                resolvedEngine = senseVoiceEngine ?: whisperEngine
                if (!config.autoDetectLanguage && config.language.isNotBlank() && config.language != "auto") {
                    detectedLanguage = config.language
                }
                isResolved = true
            }
            TranscriptionEngineType.ONLINE_STREAMING -> {
                resolvedEngine = parakeetEngine
                detectedLanguage = config.language.takeIf { it != "auto" } ?: "en"
                isResolved = true
            }
            TranscriptionEngineType.CLOUD_API -> {
                resolvedEngine = cloudEngine ?: whisperEngine
                isResolved = true
            }
            TranscriptionEngineType.AUTO_ROUTER -> {
                if (!config.autoDetectLanguage && config.language.isNotBlank() && config.language != "auto") {
                    detectedLanguage = config.language
                    resolvedEngine = resolveEngineForLanguage(config.language)
                    isResolved = true
                }
            }
        }
    }

    fun resolveEngineForLanguage(lang: String): AsrEngine {
        return when (config.engineType) {
            TranscriptionEngineType.PARAKEET_ONNX -> parakeetEngine
            TranscriptionEngineType.WHISPER_ONNX -> whisperEngine
            TranscriptionEngineType.SENSE_VOICE_ONNX -> senseVoiceEngine ?: whisperEngine
            TranscriptionEngineType.CLOUD_API -> cloudEngine ?: whisperEngine
            TranscriptionEngineType.ONLINE_STREAMING -> parakeetEngine
            TranscriptionEngineType.AUTO_ROUTER -> {
                val clean = normalizeLangCode(lang)
                when {
                    clean == "yue" || clean == "zh" || clean == "ja" || clean == "ko" -> {
                        senseVoiceEngine ?: whisperEngine
                    }
                    config.parakeetSupportedLanguages.contains(clean) -> {
                        parakeetEngine
                    }
                    else -> {
                        whisperEngine
                    }
                }
            }
        }
    }

    fun isEngineResolved(): Boolean = isResolved

    fun getResolvedEngine(): AsrEngine? = resolvedEngine

    fun getDetectedLanguage(): String? = detectedLanguage

    suspend fun feedAudioForRouting(samples: FloatArray): RoutingDecision {
        if (isResolved) {
            return RoutingDecision.Resolved(
                engine = resolvedEngine ?: parakeetEngine,
                language = detectedLanguage ?: config.language,
                bufferedSamples = samples
            )
        }

        preDecisionBuffer.addAll(samples.toList())

        val minSamplesForSlid = (config.sampleRate * 0.9f).toInt()
        if (preDecisionBuffer.size >= minSamplesForSlid) {
            val audioSlice = preDecisionBuffer.toFloatArray()
            val detected = languageIdentifier?.identifyLanguage(audioSlice, config.sampleRate) ?: "en"
            detectedLanguage = normalizeLangCode(detected)

            val selected = resolveEngineForLanguage(detectedLanguage!!)
            resolvedEngine = selected
            isResolved = true

            val allBuffered = preDecisionBuffer.toFloatArray()
            preDecisionBuffer.clear()

            return RoutingDecision.Resolved(
                engine = selected,
                language = detectedLanguage!!,
                bufferedSamples = allBuffered
            )
        }

        return RoutingDecision.Buffering(accumulatedSamples = preDecisionBuffer.size)
    }

    fun reset() {
        if (config.engineType == TranscriptionEngineType.AUTO_ROUTER && config.autoDetectLanguage) {
            resolvedEngine = null
            detectedLanguage = null
            isResolved = false
        }
        preDecisionBuffer.clear()
    }

    companion object {
        fun normalizeLangCode(raw: String): String {
            val clean = raw.trim().lowercase()
            return when (clean) {
                "zh-hk", "zh_hk", "cantonese", "yue" -> "yue"
                "english" -> "en"
                "french" -> "fr"
                "german" -> "de"
                "spanish" -> "es"
                "italian" -> "it"
                "portuguese" -> "pt"
                "arabic" -> "ar"
                "chinese", "mandarin" -> "zh"
                "japanese" -> "ja"
                "korean" -> "ko"
                else -> clean
            }
        }
    }
}

sealed class RoutingDecision {
    data class Buffering(val accumulatedSamples: Int) : RoutingDecision()
    data class Resolved(
        val engine: AsrEngine,
        val language: String,
        val bufferedSamples: FloatArray
    ) : RoutingDecision()
}
