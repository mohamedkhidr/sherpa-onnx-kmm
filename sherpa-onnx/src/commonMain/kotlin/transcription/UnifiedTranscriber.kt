package transcription

import transcription.engine.AsrEngine
import transcription.engine.LanguageIdentifier
import transcription.engine.SmartHybridRouter
import transcription.engine.SpeakerDiarizer
import transcription.engine.SpeakerIdentifier
import transcription.engine.SpeechEnhancer
import transcription.engine.StreamingAsrEngine
import transcription.engine.VoiceActivityDetector
import transcription.model.RealtimeStrategyType
import transcription.model.TranscriptionConfig
import transcription.model.TranscriptionResult
import transcription.model.TranscriptionSegment
import transcription.pipeline.ParagraphGrouper
import transcription.pipeline.SentenceProcessor
import transcription.pipeline.TranscriptCleaner
import transcription.strategy.FileTranscriptionStrategy
import transcription.strategy.LocalAgreementRealtimeStrategy
import transcription.strategy.NativeStreamingRealtimeStrategy
import transcription.strategy.RealtimeTranscriptionStrategy
import transcription.strategy.SlidingWindowRealtimeStrategy
import transcription.strategy.VADGatedDictationStrategy

/**
 * Unified Transcription Service coordinating:
 * - Multi-format Media File Transcription (Audio & Video)
 * - Real-Time Dictation (VAD Re-decoding, Local Agreement, Sliding Window, Native Streaming)
 * - Spoken Language Identification (SLID) & Smart Hybrid Routing
 * - Speaker Diarization & Enrolled Speaker Identification
 * - Neural Speech Enhancement (GTCRN) & Silero VAD
 * - Cloud API fallback
 */
class UnifiedTranscriber(
    val config: TranscriptionConfig = TranscriptionConfig(),
    val parakeetEngine: AsrEngine,
    val whisperEngine: AsrEngine,
    val senseVoiceEngine: AsrEngine? = null,
    val streamingEngine: StreamingAsrEngine? = null,
    val cloudEngine: AsrEngine? = null,
    val languageIdentifier: LanguageIdentifier? = null,
    val vad: VoiceActivityDetector? = null,
    val speechEnhancer: SpeechEnhancer? = null,
    val speakerDiarizer: SpeakerDiarizer? = null,
    val speakerIdentifier: SpeakerIdentifier? = null,
    val modelManager: transcription.manager.ModelManager? = null,
    val sentenceProcessor: SentenceProcessor = SentenceProcessor(),
    val cleaner: TranscriptCleaner = TranscriptCleaner(),
    val paragraphGrouper: ParagraphGrouper = ParagraphGrouper(),
    val parakeetEuroEngine: AsrEngine? = null,
    val languageSpecificResolver: ((normalizedLang: String) -> AsrEngine?)? = null
) {
    val router = SmartHybridRouter(
        config = config,
        parakeetEngine = parakeetEngine,
        whisperEngine = whisperEngine,
        senseVoiceEngine = senseVoiceEngine,
        cloudEngine = cloudEngine,
        languageIdentifier = languageIdentifier,
        parakeetEuroEngine = parakeetEuroEngine,
        languageSpecificResolver = languageSpecificResolver
    )

    private val fileStrategy = FileTranscriptionStrategy(
        config = config,
        router = router,
        vad = vad,
        cleaner = cleaner,
        paragraphGrouper = paragraphGrouper,
        speechEnhancer = speechEnhancer,
        speakerDiarizer = speakerDiarizer,
        speakerIdentifier = speakerIdentifier
    )

    /**
     * Transcribes already-decoded PCM float chunks pushed by the host platform's audio decoder.
     * The :sherpa-onnx module never decodes media files directly.
     */
    suspend fun transcribeAudioStream(
        fileName: String = "audio.wav",
        language: String? = null,
        onProgress: ((progressPercent: Int, interimLine: String) -> Unit)? = null,
        onSegment: ((segment: TranscriptionSegment, progress: Int) -> Unit)? = null,
        streamAudio: suspend (emitChunk: suspend (chunk: FloatArray, totalAudioSec: Float) -> Unit) -> Unit
    ): TranscriptionResult {
        return try {
            fileStrategy.transcribeAudioStream(
                fileName = fileName,
                streamAudio = streamAudio,
                language = language,
                onProgress = onProgress,
                onSegment = onSegment
            )
        } catch (e: Exception) {
            TranscriptionResult.Error(
                message = e.message ?: "Failed to transcribe audio stream",
                errorType = transcription.model.TranscriptionErrorType.AUDIO_DECODE_FAILED,
                cause = e
            )
        }
    }

    suspend fun transcribeSamples(
        samples: FloatArray,
        fileName: String = "audio.wav",
        language: String? = null,
        onProgress: ((progressPercent: Int, interimLine: String) -> Unit)? = null,
        onSegment: ((segment: TranscriptionSegment, progress: Int) -> Unit)? = null
    ): TranscriptionResult {
        return try {
            fileStrategy.transcribeAudio(
                samples = samples,
                fileName = fileName,
                language = language,
                onProgress = onProgress,
                onSegment = onSegment
            )
        } catch (e: Exception) {
            TranscriptionResult.Error(
                message = e.message ?: "Failed to transcribe audio samples",
                errorType = transcription.model.TranscriptionErrorType.UNKNOWN,
                cause = e
            )
        }
    }

    fun createDictationSession(
        strategyOverride: RealtimeStrategyType = config.realtimeStrategy
    ): RealtimeDictationSession {
        val strategy: RealtimeTranscriptionStrategy = when (strategyOverride) {
            RealtimeStrategyType.VAD_REDECODING -> VADGatedDictationStrategy(
                config = config,
                router = router,
                vad = vad,
                cleaner = cleaner,
                speechEnhancer = speechEnhancer
            )
            RealtimeStrategyType.LOCAL_AGREEMENT -> LocalAgreementRealtimeStrategy(
                config = config,
                router = router,
                cleaner = cleaner,
                speechEnhancer = speechEnhancer
            )
            RealtimeStrategyType.SLIDING_WINDOW -> SlidingWindowRealtimeStrategy(
                config = config,
                router = router,
                cleaner = cleaner,
                speechEnhancer = speechEnhancer
            )
            RealtimeStrategyType.NATIVE_STREAMING -> {
                if (streamingEngine != null) {
                    NativeStreamingRealtimeStrategy(
                        streamingEngine = streamingEngine,
                        config = config,
                        cleaner = cleaner,
                        speechEnhancer = speechEnhancer
                    )
                } else {
                    VADGatedDictationStrategy(
                        config = config,
                        router = router,
                        vad = vad,
                        cleaner = cleaner,
                        speechEnhancer = speechEnhancer
                    )
                }
            }
        }
        return RealtimeDictationSession(strategy)
    }
}

class RealtimeDictationSession(
    private val strategy: RealtimeTranscriptionStrategy
) {
    suspend fun feedAudio(
        samples: FloatArray,
        onInterimResult: (TranscriptionResult.Interim) -> Unit
    ) {
        strategy.processAudioChunk(samples, onInterimResult)
    }

    suspend fun finish(): String = strategy.finish()

    fun reset() = strategy.reset()
}
