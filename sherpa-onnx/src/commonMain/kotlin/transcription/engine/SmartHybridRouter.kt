package transcription.engine

import transcription.manager.ModelManager
import transcription.model.TranscriptionConfig
import transcription.model.TranscriptionEngineType

/**
 * Smart Hybrid Router that dynamically classifies spoken language via SLID (Whisper SLID)
 * and routes to the best-fit engine:
 * 1. Language-specific model when available for the language (e.g. SenseVoice for Cantonese `yue`, `zh`, `ja`, `ko`, or custom language-specific models)
 * 2. Parakeet for English (`en` -> [parakeetEngine]) and 24 European languages ([parakeetEuroEngine] or [parakeetEngine])
 * 3. Whisper ([whisperEngine]) for all other 99+ languages
 * - Online Streaming Zipformer when selected
 * - Cloud API when configured
 */
class SmartHybridRouter(
    private val config: TranscriptionConfig,
    private val parakeetEngine: AsrEngine,
    private val whisperEngine: AsrEngine,
    private val senseVoiceEngine: AsrEngine? = null,
    private val cloudEngine: AsrEngine? = null,
    private val languageIdentifier: LanguageIdentifier? = null,
    private val parakeetEuroEngine: AsrEngine? = null,
    private val languageSpecificResolver: ((normalizedLang: String) -> AsrEngine?)? = null
) {
    private var resolvedEngine: AsrEngine? = null
    private var detectedLanguage: String? = null
    private val preDecisionBuffer = mutableListOf<Float>()
    private var isResolved = false

    fun getSenseVoiceEngine(): AsrEngine? = senseVoiceEngine

    init {
        when (config.engineType) {
            TranscriptionEngineType.PARAKEET_ONNX -> {
                val targetLang = config.language.takeIf { it.isNotBlank() && it != "auto" }
                val clean = targetLang?.let { normalizeLangCode(it) }
                resolvedEngine = if (clean != null && clean != "en" && clean in config.parakeetSupportedLanguages) {
                    parakeetEuroEngine ?: parakeetEngine
                } else {
                    parakeetEngine
                }
                if (targetLang != null && !config.autoDetectLanguage) {
                    detectedLanguage = clean
                }
                isResolved = true
            }
            TranscriptionEngineType.WHISPER_ONNX -> {
                resolvedEngine = whisperEngine
                if (!config.autoDetectLanguage && config.language.isNotBlank() && config.language != "auto") {
                    detectedLanguage = normalizeLangCode(config.language)
                }
                isResolved = true
            }
            TranscriptionEngineType.SENSE_VOICE_ONNX -> {
                resolvedEngine = senseVoiceEngine ?: whisperEngine
                if (!config.autoDetectLanguage && config.language.isNotBlank() && config.language != "auto") {
                    detectedLanguage = normalizeLangCode(config.language)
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
                    detectedLanguage = normalizeLangCode(config.language)
                    resolvedEngine = resolveEngineForLanguage(detectedLanguage!!)
                    isResolved = true
                }
            }
        }
    }

    fun resolveEngineForLanguage(lang: String): AsrEngine {
        return when (config.engineType) {
            TranscriptionEngineType.PARAKEET_ONNX -> {
                val clean = normalizeLangCode(lang)
                if (clean != "en" && clean in config.parakeetSupportedLanguages) {
                    parakeetEuroEngine ?: parakeetEngine
                } else {
                    parakeetEngine
                }
            }
            TranscriptionEngineType.WHISPER_ONNX -> whisperEngine
            TranscriptionEngineType.SENSE_VOICE_ONNX -> senseVoiceEngine ?: whisperEngine
            TranscriptionEngineType.CLOUD_API -> cloudEngine ?: whisperEngine
            TranscriptionEngineType.ONLINE_STREAMING -> parakeetEngine
            TranscriptionEngineType.AUTO_ROUTER -> {
                val clean = normalizeLangCode(lang)
                languageSpecificResolver?.invoke(clean)?.let { return it }

                when {
                    clean == "yue" || clean == "zh" || clean == "ja" || clean == "ko" -> {
                        senseVoiceEngine ?: whisperEngine
                    }
                    clean == "en" -> {
                        parakeetEngine
                    }
                    config.parakeetSupportedLanguages.contains(clean) -> {
                        parakeetEuroEngine ?: parakeetEngine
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
        fun normalizeLangCode(raw: String): String = ModelManager.normalizeLanguage(raw)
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
