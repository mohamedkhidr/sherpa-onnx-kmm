package transcription.engine

import transcription.model.DiarizedSegment
import transcription.model.HardwareExecutionInfo
import transcription.model.LanguageDetectionResult
import transcription.model.SpeakerIdentificationResult
import transcription.model.SpeakerProfile
import transcription.model.SpeechEnhancementResult
import transcription.model.TimestampedWord

/**
 * Common ASR Engine contract implemented by Parakeet (ONNX), Whisper (ONNX),
 * SenseVoice (ONNX), Online Streaming Zipformer, and Cloud APIs.
 */
interface AsrEngine {
    val name: String
    val isMonotonic: Boolean // true for Parakeet (CTC/TDT) & SenseVoice, false for autoregressive Whisper
    val hardwareInfo: HardwareExecutionInfo?
        get() = null

    suspend fun decode(
        samples: FloatArray,
        sampleRate: Int = 16000,
        language: String? = null,
        prompt: String? = null
    ): String

    suspend fun decodeWithWords(
        samples: FloatArray,
        sampleRate: Int = 16000,
        language: String? = null,
        prompt: String? = null
    ): List<TimestampedWord> {
        val text = decode(samples, sampleRate, language, prompt).trim()
        if (text.isBlank()) return emptyList()

        val words = text.split("\\s+".toRegex()).filter { it.isNotBlank() }
        val duration = samples.size / sampleRate.toFloat()
        val totalChars = words.sumOf { it.length }.coerceAtLeast(1)
        var current = 0f
        val result = mutableListOf<TimestampedWord>()

        for (word in words) {
            val wordDur = duration * (word.length.toFloat() / totalChars)
            val end = (current + wordDur).coerceAtMost(duration)
            result.add(TimestampedWord(start = current, end = end, text = word))
            current = end
        }
        return result
    }

    suspend fun reset() {}
    suspend fun release() {}
}

/**
 * Native forward-only streaming ASR session contract (OnlineRecognizer).
 */
interface StreamingAsrEngine {
    val name: String
    val hardwareInfo: HardwareExecutionInfo?
        get() = null

    fun acceptWaveform(samples: FloatArray, sampleRate: Int = 16000)
    fun decodeReady(): String
    fun isEndpoint(): Boolean
    fun resetStream()
    fun release()
}

/**
 * Spoken Language Identification (SLID) engine (e.g. Whisper SLID).
 */
interface LanguageIdentifier {
    val hardwareInfo: HardwareExecutionInfo?
        get() = null

    suspend fun identifyLanguage(samples: FloatArray, sampleRate: Int = 16000): String?

    suspend fun identifyLanguageDetailed(
        samples: FloatArray,
        sampleRate: Int = 16000
    ): LanguageDetectionResult? {
        val mark = kotlin.time.TimeSource.Monotonic.markNow()
        val code = identifyLanguage(samples, sampleRate) ?: return null
        val elapsed = mark.elapsedNow().inWholeMilliseconds
        return LanguageDetectionResult(
            languageCode = code,
            displayName = code,
            latencyMs = elapsed,
            hardwareInfo = hardwareInfo
        )
    }

    fun release() {}
}

/**
 * Voice Activity Detector contract (e.g. Silero VAD).
 */
interface VoiceActivityDetector {
    val hardwareInfo: HardwareExecutionInfo?
        get() = null

    fun reset()
    fun acceptWaveform(samples: FloatArray)
    fun isSpeechDetected(): Boolean
    fun computeProbability(samples: FloatArray): Float = if (isSpeechDetected()) 1.0f else 0.0f
    fun empty(): Boolean
    fun front(): FloatArray
    fun pop()
    fun release() {}
}

/**
 * Speech Enhancement / Denoising contract (e.g. GTCRN or DPDFNet via Sherpa-ONNX).
 */
interface SpeechEnhancer {
    val name: String
    val targetSampleRate: Int
    val hardwareInfo: HardwareExecutionInfo?
        get() = null

    suspend fun enhance(samples: FloatArray, sampleRate: Int = 16000): SpeechEnhancementResult
    fun release()
}

/**
 * Speaker Diarization contract (Pyannote Segmentation + Speaker Embedding + FastClustering).
 */
interface SpeakerDiarizer {
    val expectedSampleRate: Int
    val hardwareInfo: HardwareExecutionInfo?
        get() = null

    suspend fun diarize(
        samples: FloatArray,
        sampleRate: Int = 16000,
        numSpeakers: Int = -1,
        threshold: Float = 0.5f,
        onProgress: ((Float) -> Unit)? = null
    ): List<DiarizedSegment>

    fun release()
}

/**
 * Speaker Identification & Verification contract (SpeakerEmbeddingExtractor + SpeakerEmbeddingManager).
 */
interface SpeakerIdentifier {
    val embeddingDim: Int
    val hardwareInfo: HardwareExecutionInfo?
        get() = null

    suspend fun computeEmbedding(samples: FloatArray, sampleRate: Int = 16000): FloatArray
    suspend fun registerSpeaker(name: String, samplesList: List<FloatArray>, sampleRate: Int = 16000): Boolean
    suspend fun registerSpeakerEmbedding(name: String, embeddings: List<FloatArray>): Boolean
    suspend fun identifySpeaker(
        samples: FloatArray,
        sampleRate: Int = 16000,
        threshold: Float = 0.5f
    ): SpeakerIdentificationResult

    suspend fun verifySpeaker(
        name: String,
        samples: FloatArray,
        sampleRate: Int = 16000,
        threshold: Float = 0.5f
    ): Boolean

    fun removeSpeaker(name: String): Boolean
    fun containsSpeaker(name: String): Boolean
    fun getRegisteredSpeakerNames(): List<String>
    fun getProfiles(): List<SpeakerProfile>
    fun restoreProfiles(profiles: List<SpeakerProfile>)
    fun release()
}
