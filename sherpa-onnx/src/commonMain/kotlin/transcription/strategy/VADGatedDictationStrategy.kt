package transcription.strategy

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import transcription.engine.AsrEngine
import transcription.engine.SmartHybridRouter
import transcription.engine.SpeechEnhancer
import transcription.engine.VoiceActivityDetector
import transcription.model.TimestampedWord
import transcription.model.TranscriptionConfig
import transcription.model.TranscriptionResult
import transcription.pipeline.TranscriptCleaner

interface RealtimeTranscriptionStrategy {
    suspend fun processAudioChunk(
        samples: FloatArray,
        onInterimResult: (TranscriptionResult.Interim) -> Unit
    )

    suspend fun finish(): String
    fun reset()
}

/**
 * Real-Time Dictation Strategy combining:
 * 1. Optional Speech Enhancement (GTCRN denoiser)
 * 2. Silero VAD speech gating (0% ASR compute during silence)
 * 3. Smart routing (Parakeet EN/Euro, SenseVoice Cantonese/CJK, Whisper multilingual)
 * 4. HypothesisBuffer Local Agreement for autoregressive models
 * 5. Automatic endpoint force-flushing on pause
 */
class VADGatedDictationStrategy(
    private val config: TranscriptionConfig,
    private val router: SmartHybridRouter,
    private val vad: VoiceActivityDetector? = null,
    private val cleaner: TranscriptCleaner? = null,
    private val speechEnhancer: SpeechEnhancer? = null
) : RealtimeTranscriptionStrategy {
    private val audioBuffer = mutableListOf<Float>()
    private val hypothesisBuffer = HypothesisBuffer()
    private val mutex = Mutex()

    private val confirmedWords = mutableListOf<TimestampedWord>()
    private var bufferTimeOffset = 0f
    private var lastPromptContext = ""
    private var isSpeechActive = false
    private var silenceSampleCount = 0

    override suspend fun processAudioChunk(
        samples: FloatArray,
        onInterimResult: (TranscriptionResult.Interim) -> Unit
    ) = mutex.withLock {
        val processedSamples = if (config.enableSpeechEnhancement && speechEnhancer != null && samples.isNotEmpty()) {
            speechEnhancer.enhance(samples, config.sampleRate).enhancedSamples
        } else {
            samples
        }

        val activeVad = if (config.enableVAD) vad else null
        activeVad?.acceptWaveform(processedSamples)
        val speechDetected = activeVad?.isSpeechDetected() ?: true

        if (!speechDetected) {
            silenceSampleCount += processedSamples.size
            val silenceDurationMs = (silenceSampleCount / (config.sampleRate / 1000.0f)).toLong()

            if (isSpeechActive && silenceDurationMs >= config.vadSilenceEndpointMs) {
                forceFlushEndpoint(onInterimResult)
                isSpeechActive = false
            } else {
                onInterimResult(
                    TranscriptionResult.Interim(
                        confirmedText = confirmedWords.joinToString(" ") { it.text },
                        inProgressText = hypothesisBuffer.getUncommittedBuffer().joinToString(" ") { it.text },
                        detectedLanguage = router.getDetectedLanguage(),
                        hardwareInfo = router.getResolvedEngine()?.hardwareInfo,
                        isSpeechActive = false,
                        debugInfo = "VAD: silence (${silenceDurationMs}ms)"
                    )
                )
            }
            return@withLock
        }

        isSpeechActive = true
        silenceSampleCount = 0
        audioBuffer.addAll(processedSamples.toList())

        val decision = router.feedAudioForRouting(processedSamples)
        val (engine, language) = when (decision) {
            is transcription.engine.RoutingDecision.Buffering -> {
                onInterimResult(
                    TranscriptionResult.Interim(
                        confirmedText = confirmedWords.joinToString(" ") { it.text },
                        inProgressText = "",
                        isSpeechActive = true,
                        debugInfo = "Buffering for language detection (${decision.accumulatedSamples} samples)..."
                    )
                )
                return@withLock
            }
            is transcription.engine.RoutingDecision.Resolved -> Pair(decision.engine, decision.language)
        }

        val currentDuration = audioBuffer.size / config.sampleRate.toFloat()
        if (currentDuration >= config.minRealtimeChunkSec) {
            runInferencePass(engine, language, onInterimResult)
        }
    }

    private suspend fun runInferencePass(
        engine: AsrEngine,
        language: String,
        onInterimResult: (TranscriptionResult.Interim) -> Unit
    ) {
        val audioArray = audioBuffer.toFloatArray()
        val duration = audioArray.size / config.sampleRate.toFloat()
        val mark = kotlin.time.TimeSource.Monotonic.markNow()

        if (engine.isMonotonic) {
            val rawText = engine.decode(audioArray, config.sampleRate, language = language)
            val cleaned = if (config.enableCleaner && cleaner != null) cleaner.clean(rawText) else rawText
            val decodeMs = mark.elapsedNow().inWholeMilliseconds

            val confirmedStr = confirmedWords.joinToString(" ") { it.text }
            onInterimResult(
                TranscriptionResult.Interim(
                    confirmedText = confirmedStr,
                    inProgressText = cleaned,
                    detectedLanguage = language,
                    hardwareInfo = engine.hardwareInfo,
                    isSpeechActive = true,
                    lastDecodeMs = decodeMs,
                    debugInfo = "VAD+Monotonic (${engine.name}) • ${decodeMs}ms"
                )
            )

            if (duration > 15f) {
                if (cleaned.isNotBlank()) {
                    confirmedWords.add(TimestampedWord(bufferTimeOffset, bufferTimeOffset + duration, cleaned))
                }
                audioBuffer.clear()
                bufferTimeOffset += duration
                lastPromptContext = cleaned.takeLast(200)
            }
        } else {
            val prompt = buildPrompt()
            val words = engine.decodeWithWords(
                samples = audioArray,
                sampleRate = config.sampleRate,
                language = language,
                prompt = prompt
            )
            val decodeMs = mark.elapsedNow().inWholeMilliseconds

            hypothesisBuffer.insert(words, bufferTimeOffset)
            val flushed = hypothesisBuffer.flush()
            if (flushed.isNotEmpty()) {
                confirmedWords.addAll(flushed)
            }

            val uncommitted = hypothesisBuffer.getUncommittedBuffer()
            val confirmedStr = confirmedWords.joinToString(" ") { it.text }
            val inProgressStr = uncommitted.joinToString(" ") { it.text }

            onInterimResult(
                TranscriptionResult.Interim(
                    confirmedText = confirmedStr,
                    inProgressText = inProgressStr,
                    latestWords = uncommitted,
                    detectedLanguage = language,
                    hardwareInfo = engine.hardwareInfo,
                    isSpeechActive = true,
                    lastDecodeMs = decodeMs,
                    debugInfo = "VAD+LocalAgreement (${engine.name}) • ${decodeMs}ms"
                )
            )

            if (duration > 15f && confirmedWords.isNotEmpty()) {
                val trimPoint = confirmedWords.last().end
                val cutSamples = ((trimPoint - bufferTimeOffset) * config.sampleRate).toInt()
                if (cutSamples in 1 until audioBuffer.size) {
                    repeat(cutSamples) { audioBuffer.removeAt(0) }
                    bufferTimeOffset = trimPoint
                    hypothesisBuffer.popCommitted(trimPoint)
                }
            }
        }
    }

    private suspend fun forceFlushEndpoint(onInterimResult: (TranscriptionResult.Interim) -> Unit) {
        val engine = router.getResolvedEngine()
        val lang = router.getDetectedLanguage() ?: config.language
        if (engine != null && engine.isMonotonic && audioBuffer.isNotEmpty()) {
            val audioArray = audioBuffer.toFloatArray()
            val rawText = engine.decode(audioArray, config.sampleRate, language = lang)
            val cleaned = if (config.enableCleaner && cleaner != null) cleaner.clean(rawText) else rawText
            if (cleaned.isNotBlank()) {
                confirmedWords.add(
                    TimestampedWord(bufferTimeOffset, bufferTimeOffset + audioArray.size / config.sampleRate.toFloat(), cleaned)
                )
            }
        } else {
            val remaining = hypothesisBuffer.complete()
            if (remaining.isNotEmpty()) {
                confirmedWords.addAll(remaining)
            }
        }

        audioBuffer.clear()
        bufferTimeOffset = hypothesisBuffer.lastCommittedTime

        val confirmedStr = confirmedWords.joinToString(" ") { it.text }
        lastPromptContext = confirmedStr.takeLast(200)

        onInterimResult(
            TranscriptionResult.Interim(
                confirmedText = confirmedStr,
                inProgressText = "",
                detectedLanguage = lang,
                hardwareInfo = engine?.hardwareInfo,
                isSpeechActive = false,
                debugInfo = "Endpoint flushed"
            )
        )
    }

    private fun buildPrompt(): String {
        return if (lastPromptContext.isNotBlank()) {
            "${config.promptContext} $lastPromptContext".trim()
        } else {
            config.promptContext
        }
    }

    override suspend fun finish(): String = mutex.withLock {
        val engine = router.getResolvedEngine()
        val lang = router.getDetectedLanguage() ?: config.language
        if (engine != null && engine.isMonotonic && audioBuffer.isNotEmpty()) {
            val audioArray = audioBuffer.toFloatArray()
            val rawText = engine.decode(audioArray, config.sampleRate, language = lang)
            val cleaned = if (config.enableCleaner && cleaner != null) cleaner.clean(rawText) else rawText
            if (cleaned.isNotBlank()) {
                confirmedWords.add(
                    TimestampedWord(bufferTimeOffset, bufferTimeOffset + audioArray.size / config.sampleRate.toFloat(), cleaned)
                )
            }
            audioBuffer.clear()
        } else {
            val remaining = hypothesisBuffer.complete()
            if (remaining.isNotEmpty()) {
                confirmedWords.addAll(remaining)
            }
        }
        val full = confirmedWords.joinToString(" ") { it.text }
        return if (config.enableCleaner && cleaner != null) cleaner.clean(full) else full
    }

    override fun reset() {
        audioBuffer.clear()
        hypothesisBuffer.reset()
        confirmedWords.clear()
        bufferTimeOffset = 0f
        lastPromptContext = ""
        isSpeechActive = false
        silenceSampleCount = 0
        vad?.reset()
        router.reset()
    }
}
