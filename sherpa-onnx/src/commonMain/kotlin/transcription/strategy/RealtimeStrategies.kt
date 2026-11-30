package transcription.strategy

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import transcription.engine.SmartHybridRouter
import transcription.engine.SpeechEnhancer
import transcription.engine.StreamingAsrEngine
import transcription.model.TranscriptionConfig
import transcription.model.TranscriptionResult
import transcription.pipeline.TranscriptCleaner

/**
 * Local Agreement (N=2 consensus) strategy without VAD dependency.
 */
class LocalAgreementRealtimeStrategy(
    private val config: TranscriptionConfig,
    private val router: SmartHybridRouter,
    private val cleaner: TranscriptCleaner? = null,
    private val speechEnhancer: SpeechEnhancer? = null,
    private val minConsensus: Int = 2
) : RealtimeTranscriptionStrategy {
    private val mutex = Mutex()
    private val buffer = mutableListOf<Float>()
    private val committedWords = mutableListOf<String>()
    private var prevHypothesisWords: List<String> = emptyList()
    private var consensusCounts: MutableList<Int> = mutableListOf()
    private var inProgress = ""

    override suspend fun processAudioChunk(
        samples: FloatArray,
        onInterimResult: (TranscriptionResult.Interim) -> Unit
    ) = mutex.withLock {
        val processed = if (config.enableSpeechEnhancement && speechEnhancer != null && samples.isNotEmpty()) {
            speechEnhancer.enhance(samples, config.sampleRate).enhancedSamples
        } else samples

        if (processed.isNotEmpty()) buffer.addAll(processed.toList())

        val decision = router.feedAudioForRouting(processed)
        val (engine, lang) = when (decision) {
            is transcription.engine.RoutingDecision.Buffering -> return@withLock
            is transcription.engine.RoutingDecision.Resolved -> Pair(decision.engine, decision.language)
        }

        if (buffer.size < (config.sampleRate * config.minRealtimeChunkSec).toInt()) return@withLock

        val mark = kotlin.time.TimeSource.Monotonic.markNow()
        val raw = engine.decode(buffer.toFloatArray(), config.sampleRate, language = lang).trim()
        val currentText = if (config.enableCleaner && cleaner != null) cleaner.clean(raw) else raw
        val decodeMs = mark.elapsedNow().inWholeMilliseconds

        if (currentText.isNotBlank()) {
            val currentWords = currentText.split(Regex("\\s+")).filter { it.isNotBlank() }
            val uncommittedWords = if (currentWords.size > committedWords.size) {
                currentWords.subList(committedWords.size, currentWords.size)
            } else emptyList()

            val newConsensus = mutableListOf<Int>()
            for (i in uncommittedWords.indices) {
                if (i < prevHypothesisWords.size && uncommittedWords[i].equals(prevHypothesisWords[i], ignoreCase = true)) {
                    val prev = consensusCounts.getOrElse(i) { 1 }
                    newConsensus.add(prev + 1)
                } else {
                    newConsensus.add(1)
                }
            }

            var commitCount = 0
            while (commitCount < newConsensus.size && newConsensus[commitCount] >= minConsensus) {
                commitCount++
            }

            if (commitCount > 0) {
                committedWords.addAll(uncommittedWords.subList(0, commitCount))
                val remaining = uncommittedWords.subList(commitCount, uncommittedWords.size)
                prevHypothesisWords = remaining
                consensusCounts = newConsensus.subList(commitCount, newConsensus.size).toMutableList()
                inProgress = remaining.joinToString(" ")
            } else {
                prevHypothesisWords = uncommittedWords
                consensusCounts = newConsensus
                inProgress = uncommittedWords.joinToString(" ")
            }
        }

        onInterimResult(
            TranscriptionResult.Interim(
                confirmedText = committedWords.joinToString(" "),
                inProgressText = inProgress,
                detectedLanguage = lang,
                hardwareInfo = engine.hardwareInfo,
                isSpeechActive = true,
                lastDecodeMs = decodeMs,
                debugInfo = "LocalAgreement: ${committedWords.size} committed • ${decodeMs}ms"
            )
        )
    }

    override suspend fun finish(): String = mutex.withLock {
        if (inProgress.isNotBlank()) {
            committedWords.addAll(inProgress.split(Regex("\\s+")).filter { it.isNotBlank() })
            inProgress = ""
        }
        committedWords.joinToString(" ")
    }

    override fun reset() {
        buffer.clear()
        committedWords.clear()
        prevHypothesisWords = emptyList()
        consensusCounts.clear()
        inProgress = ""
        router.reset()
    }
}

/**
 * Sliding Window fixed-chunk strategy (2.0s window, 1.5s hop).
 */
class SlidingWindowRealtimeStrategy(
    private val config: TranscriptionConfig,
    private val router: SmartHybridRouter,
    private val cleaner: TranscriptCleaner? = null,
    private val speechEnhancer: SpeechEnhancer? = null,
    windowDurationSec: Float = 2.0f,
    hopDurationSec: Float = 1.5f
) : RealtimeTranscriptionStrategy {
    private val mutex = Mutex()
    private val buffer = mutableListOf<Float>()
    private val windowSamples = (windowDurationSec * config.sampleRate).toInt()
    private val hopSamples = (hopDurationSec * config.sampleRate).toInt()
    private val finalized = mutableListOf<String>()
    private var inProgress = ""

    override suspend fun processAudioChunk(
        samples: FloatArray,
        onInterimResult: (TranscriptionResult.Interim) -> Unit
    ) = mutex.withLock {
        val processed = if (config.enableSpeechEnhancement && speechEnhancer != null && samples.isNotEmpty()) {
            speechEnhancer.enhance(samples, config.sampleRate).enhancedSamples
        } else samples

        if (processed.isNotEmpty()) buffer.addAll(processed.toList())

        val decision = router.feedAudioForRouting(processed)
        val (engine, lang) = when (decision) {
            is transcription.engine.RoutingDecision.Buffering -> return@withLock
            is transcription.engine.RoutingDecision.Resolved -> Pair(decision.engine, decision.language)
        }

        val mark = kotlin.time.TimeSource.Monotonic.markNow()
        while (buffer.size >= windowSamples) {
            val chunk = buffer.subList(0, windowSamples).toFloatArray()
            val raw = engine.decode(chunk, config.sampleRate, language = lang).trim()
            val text = if (config.enableCleaner && cleaner != null) cleaner.clean(raw) else raw
            if (text.isNotBlank()) finalized.add(text)
            repeat(hopSamples.coerceAtMost(buffer.size)) { buffer.removeAt(0) }
        }

        if (buffer.size >= (config.sampleRate * 0.5f).toInt()) {
            val raw = engine.decode(buffer.toFloatArray(), config.sampleRate, language = lang).trim()
            inProgress = if (config.enableCleaner && cleaner != null) cleaner.clean(raw) else raw
        }
        val decodeMs = mark.elapsedNow().inWholeMilliseconds

        onInterimResult(
            TranscriptionResult.Interim(
                confirmedText = finalized.joinToString(" "),
                inProgressText = inProgress,
                detectedLanguage = lang,
                hardwareInfo = engine.hardwareInfo,
                isSpeechActive = true,
                lastDecodeMs = decodeMs,
                debugInfo = "SlidingWindow: ${buffer.size}/$windowSamples samples • ${decodeMs}ms"
            )
        )
    }

    override suspend fun finish(): String = mutex.withLock {
        val engine = router.getResolvedEngine()
        val lang = router.getDetectedLanguage() ?: config.language
        if (engine != null && buffer.isNotEmpty()) {
            val raw = engine.decode(buffer.toFloatArray(), config.sampleRate, language = lang).trim()
            val text = if (config.enableCleaner && cleaner != null) cleaner.clean(raw) else raw
            if (text.isNotBlank()) finalized.add(text)
            buffer.clear()
        }
        inProgress = ""
        finalized.joinToString(" ")
    }

    override fun reset() {
        buffer.clear()
        finalized.clear()
        inProgress = ""
        router.reset()
    }
}

/**
 * Native O(N) forward-only streaming strategy using OnlineRecognizer when available.
 */
class NativeStreamingRealtimeStrategy(
    private val streamingEngine: StreamingAsrEngine,
    private val config: TranscriptionConfig,
    private val cleaner: TranscriptCleaner? = null,
    private val speechEnhancer: SpeechEnhancer? = null
) : RealtimeTranscriptionStrategy {
    private val mutex = Mutex()
    private val finalizedLines = mutableListOf<String>()
    private var currentLine = ""

    override suspend fun processAudioChunk(
        samples: FloatArray,
        onInterimResult: (TranscriptionResult.Interim) -> Unit
    ) = mutex.withLock {
        val processed = if (config.enableSpeechEnhancement && speechEnhancer != null && samples.isNotEmpty()) {
            speechEnhancer.enhance(samples, config.sampleRate).enhancedSamples
        } else samples

        val mark = kotlin.time.TimeSource.Monotonic.markNow()
        streamingEngine.acceptWaveform(processed, config.sampleRate)
        val rawText = streamingEngine.decodeReady().trim()
        val text = if (config.enableCleaner && cleaner != null) cleaner.clean(rawText) else rawText
        currentLine = text

        if (streamingEngine.isEndpoint()) {
            if (currentLine.isNotBlank()) {
                finalizedLines.add(currentLine)
                currentLine = ""
            }
            streamingEngine.resetStream()
        }
        val decodeMs = mark.elapsedNow().inWholeMilliseconds

        onInterimResult(
            TranscriptionResult.Interim(
                confirmedText = finalizedLines.joinToString(" "),
                inProgressText = currentLine,
                detectedLanguage = config.language.takeIf { it != "auto" } ?: "en",
                hardwareInfo = streamingEngine.hardwareInfo,
                isSpeechActive = currentLine.isNotBlank(),
                lastDecodeMs = decodeMs,
                debugInfo = "NativeStreaming (${streamingEngine.name}) • ${decodeMs}ms"
            )
        )
    }

    override suspend fun finish(): String = mutex.withLock {
        if (currentLine.isNotBlank()) {
            finalizedLines.add(currentLine)
            currentLine = ""
        }
        finalizedLines.joinToString(" ")
    }

    override fun reset() {
        finalizedLines.clear()
        currentLine = ""
        streamingEngine.resetStream()
    }
}
