package transcription.strategy

import transcription.engine.AsrEngine
import transcription.engine.SmartHybridRouter
import transcription.engine.SpeakerDiarizer
import transcription.engine.SpeakerIdentifier
import transcription.engine.SpeechEnhancer
import transcription.engine.VoiceActivityDetector
import transcription.model.DiarizedSegment
import transcription.model.TranscriptLine
import transcription.model.TranscriptionConfig
import transcription.model.TranscriptionResult
import transcription.model.TranscriptionSegment
import transcription.pipeline.ParagraphGrouper
import transcription.pipeline.TranscriptCleaner
import kotlin.math.max
import kotlin.math.min

/**
 * File & Meeting Transcription Strategy supporting:
 * 1. Optional Speech Enhancement (GTCRN) before VAD & ASR
 * 2. Silero Neural VAD segmentation at natural pauses
 * 3. Spoken Language Detection (SLID) + SmartHybridRouter (Parakeet / SenseVoice / Whisper)
 * 4. Optional Speaker Diarization alignment + Speaker Identification labeling
 */
class FileTranscriptionStrategy(
    private val config: TranscriptionConfig,
    private val router: SmartHybridRouter,
    private val vad: VoiceActivityDetector? = null,
    private val cleaner: TranscriptCleaner? = null,
    private val paragraphGrouper: ParagraphGrouper? = null,
    private val speechEnhancer: SpeechEnhancer? = null,
    private val speakerDiarizer: SpeakerDiarizer? = null,
    private val speakerIdentifier: SpeakerIdentifier? = null
) {
    suspend fun transcribeAudio(
        samples: FloatArray,
        fileName: String,
        language: String? = null,
        onProgress: ((progressPercent: Int, interimLine: String) -> Unit)? = null,
        onSegment: ((segment: TranscriptionSegment, progress: Int) -> Unit)? = null
    ): TranscriptionResult {
        val timeMark = kotlin.time.TimeSource.Monotonic.markNow()
        if (samples.isEmpty()) {
            return TranscriptionResult.Error(
                message = "Empty audio buffer",
                errorType = transcription.model.TranscriptionErrorType.AUDIO_DECODE_FAILED
            )
        }

        var enhancementTimeMs = 0L
        val workingSamples = if (config.enableSpeechEnhancement && speechEnhancer != null) {
            val enh = speechEnhancer.enhance(samples, config.sampleRate)
            enhancementTimeMs = enh.processingTimeMs
            enh.enhancedSamples
        } else {
            samples
        }

        val totalAudioSec = workingSamples.size / config.sampleRate.toFloat()

        val (engine, resolvedLang) = if (!language.isNullOrBlank() && language != "auto") {
            Pair(router.resolveEngineForLanguage(language), language)
        } else {
            val routingSlice = workingSamples.sliceArray(0 until min(workingSamples.size, (config.sampleRate * 2.0f).toInt()))
            val routingDecision = router.feedAudioForRouting(routingSlice)
            when (routingDecision) {
                is transcription.engine.RoutingDecision.Resolved -> Pair(routingDecision.engine, routingDecision.language)
                is transcription.engine.RoutingDecision.Buffering -> {
                    val resolved = router.getResolvedEngine() ?: router.feedAudioForRouting(workingSamples)
                    when (resolved) {
                        is transcription.engine.RoutingDecision.Resolved -> Pair(resolved.engine, resolved.language)
                        else -> Pair(router.getResolvedEngine() ?: throw IllegalStateException("Failed to resolve engine"), config.language)
                    }
                }
            }
        }

        val lines = mutableListOf<TranscriptLine>()
        val segments = mutableListOf<TranscriptionSegment>()
        var lineIndex = 1

        val activeVad = if (config.enableVAD) vad else null
        activeVad?.reset()

        val windowSize = 512
        var offset = 0
        var utteranceStartSample = 0
        var isSpeaking = false

        if (activeVad != null) {
            while (offset + windowSize <= workingSamples.size) {
                val window = workingSamples.sliceArray(offset until (offset + windowSize))
                activeVad.acceptWaveform(window)
                offset += windowSize

                if (!isSpeaking && activeVad.isSpeechDetected()) {
                    isSpeaking = true
                    utteranceStartSample = (offset - 6400).coerceAtLeast(0)
                }

                while (!activeVad.empty()) {
                    val segmentSamples = activeVad.front()
                    val segmentStartSec = utteranceStartSample / config.sampleRate.toFloat()
                    val segmentEndSec = offset / config.sampleRate.toFloat()

                    val rawText = engine.decode(segmentSamples, config.sampleRate, language = resolvedLang).trim()
                    activeVad.pop()

                    val text = if (config.enableCleaner && cleaner != null) cleaner.clean(rawText) else rawText
                    if (text.isNotBlank()) {
                        lines.add(TranscriptLine(lineIndex++, segmentStartSec, segmentEndSec, text))
                        val segment = TranscriptionSegment((segmentStartSec * 1000).toLong(), (segmentEndSec * 1000).toLong(), text)
                        segments.add(segment)
                        val progress = ((segmentEndSec / totalAudioSec) * 100).toInt().coerceIn(1, 95)
                        onProgress?.invoke(progress, text)
                        onSegment?.invoke(segment, progress)
                    }

                    isSpeaking = false
                    utteranceStartSample = offset
                }
            }

            if (isSpeaking && offset > utteranceStartSample) {
                val remaining = workingSamples.sliceArray(utteranceStartSample until offset)
                val rawText = engine.decode(remaining, config.sampleRate, language = resolvedLang).trim()
                val text = if (config.enableCleaner && cleaner != null) cleaner.clean(rawText) else rawText
                if (text.isNotBlank()) {
                    val startSec = utteranceStartSample / config.sampleRate.toFloat()
                    val endSec = offset / config.sampleRate.toFloat()
                    val segment = TranscriptionSegment((startSec * 1000).toLong(), (endSec * 1000).toLong(), text)
                    lines.add(TranscriptLine(lineIndex++, startSec, endSec, text))
                    segments.add(segment)
                    val progress = ((endSec / totalAudioSec) * 100).toInt().coerceIn(1, 95)
                    onProgress?.invoke(progress, text)
                    onSegment?.invoke(segment, progress)
                }
            }
        }

        // Fixed-chunk fallback if VAD is disabled or emitted no segments
        if (lines.isEmpty()) {
            val maxChunkSamples = config.sampleRate * config.maxFileChunkSec
            var chunkStart = 0
            while (chunkStart < workingSamples.size) {
                val chunkEnd = min(chunkStart + maxChunkSamples, workingSamples.size)
                val chunk = workingSamples.sliceArray(chunkStart until chunkEnd)
                val rawText = engine.decode(chunk, config.sampleRate, language = resolvedLang).trim()
                val text = if (config.enableCleaner && cleaner != null) cleaner.clean(rawText) else rawText

                if (text.isNotBlank()) {
                    val startSec = chunkStart / config.sampleRate.toFloat()
                    val endSec = chunkEnd / config.sampleRate.toFloat()
                    val segment = TranscriptionSegment((startSec * 1000).toLong(), (endSec * 1000).toLong(), text)
                    lines.add(TranscriptLine(lineIndex++, startSec, endSec, text))
                    segments.add(segment)
                    val progress = ((endSec / totalAudioSec) * 100).toInt().coerceIn(1, 95)
                    onProgress?.invoke(progress, text)
                    onSegment?.invoke(segment, progress)
                }
                chunkStart = chunkEnd
            }
        }

        // Optional Speaker Diarization alignment + Speaker Identification
        var diarizedSegments: List<DiarizedSegment> = emptyList()
        if (config.enableDiarization && speakerDiarizer != null && segments.isNotEmpty()) {
            onProgress?.invoke(96, "Running speaker diarization...")
            val rawDiarized = speakerDiarizer.diarize(
                samples = workingSamples,
                sampleRate = config.sampleRate,
                numSpeakers = config.diarizationNumSpeakers,
                threshold = config.diarizationThreshold
            )

            // Optionally map cluster speakerId -> enrolled speaker name via SpeakerIdentifier
            val clusterLabels = mutableMapOf<Int, String>()
            if (speakerIdentifier != null && speakerIdentifier.getRegisteredSpeakerNames().isNotEmpty()) {
                for (clusterId in rawDiarized.map { it.speakerId }.distinct()) {
                    val longestSeg = rawDiarized.filter { it.speakerId == clusterId }
                        .maxByOrNull { it.endSec - it.startSec }
                    if (longestSeg != null) {
                        val sIdx = (longestSeg.startSec * config.sampleRate).toInt().coerceIn(0, workingSamples.size)
                        val eIdx = (longestSeg.endSec * config.sampleRate).toInt().coerceIn(sIdx, workingSamples.size)
                        if (eIdx - sIdx >= config.sampleRate / 2) {
                            val idRes = speakerIdentifier.identifySpeaker(
                                workingSamples.copyOfRange(sIdx, eIdx),
                                config.sampleRate
                            )
                            if (idRes.isMatch && !idRes.matchedName.isNullOrBlank()) {
                                clusterLabels[clusterId] = idRes.matchedName
                            }
                        }
                    }
                }
            }

            diarizedSegments = rawDiarized.map { seg ->
                val label = clusterLabels[seg.speakerId] ?: seg.speakerLabel
                seg.copy(speakerLabel = label)
            }

            // Assign best-overlapping speaker to each transcript segment and line
            for (i in segments.indices) {
                val seg = segments[i]
                val segStart = seg.startMs / 1000f
                val segEnd = seg.endMs / 1000f
                val bestSpeaker = diarizedSegments.maxByOrNull { d ->
                    max(0f, min(segEnd, d.endSec) - max(segStart, d.startSec))
                }
                if (bestSpeaker != null && min(segEnd, bestSpeaker.endSec) > max(segStart, bestSpeaker.startSec)) {
                    segments[i] = seg.copy(
                        speaker = bestSpeaker.speakerLabel,
                        speakerConfidence = bestSpeaker.confidence
                    )
                    lines[i] = lines[i].copy(speaker = bestSpeaker.speakerLabel)
                }
            }
        }

        onProgress?.invoke(100, "")

        val fullText = if (paragraphGrouper != null && segments.isNotEmpty()) {
            paragraphGrouper.groupSegments(segments).first
        } else {
            lines.joinToString("\n\n") { line ->
                if (line.speaker != null) "[${line.speaker}] ${line.text}" else line.text
            }
        }

        val processingTimeMs = timeMark.elapsedNow().inWholeMilliseconds
        val rtf = if (totalAudioSec > 0f) (processingTimeMs / 1000.0f) / totalAudioSec else 0f

        return TranscriptionResult.Success(
            fullText = fullText,
            lines = lines,
            segments = segments,
            detectedLanguage = resolvedLang,
            audioDurationSec = totalAudioSec,
            processingTimeMs = processingTimeMs,
            rtf = rtf,
            engineUsed = engine.name,
            hardwareInfo = engine.hardwareInfo,
            diarizedSegments = diarizedSegments,
            enhancementTimeMs = enhancementTimeMs
        )
    }

    /**
     * Streaming PCM transcription pipeline. Decoded PCM chunks in [-1.0, 1.0] are pushed
     * by the caller ([streamAudio]); when speech enhancement or diarization is enabled,
     * chunks are buffered so those passes can run coherently across the full audio.
     */
    suspend fun transcribeAudioStream(
        fileName: String,
        streamAudio: suspend (emitChunk: suspend (chunk: FloatArray, totalAudioSec: Float) -> Unit) -> Unit,
        language: String? = null,
        onProgress: ((progressPercent: Int, interimLine: String) -> Unit)? = null,
        onSegment: ((segment: TranscriptionSegment, progress: Int) -> Unit)? = null
    ): TranscriptionResult {
        if ((config.enableSpeechEnhancement && speechEnhancer != null) ||
            (config.enableDiarization && speakerDiarizer != null)
        ) {
            val buffered = mutableListOf<FloatArray>()
            var totalLen = 0
            streamAudio { chunk, _ ->
                if (chunk.isNotEmpty()) {
                    buffered.add(chunk)
                    totalLen += chunk.size
                }
            }
            val samples = FloatArray(totalLen)
            var pos = 0
            for (c in buffered) {
                c.copyInto(samples, pos)
                pos += c.size
            }
            return transcribeAudio(
                samples = samples,
                fileName = fileName,
                language = language,
                onProgress = onProgress,
                onSegment = onSegment
            )
        }

        val timeMark = kotlin.time.TimeSource.Monotonic.markNow()
        var engine: AsrEngine? = null
        var resolvedLang: String? = null

        if (!language.isNullOrBlank() && language != "auto") {
            engine = router.resolveEngineForLanguage(language)
            resolvedLang = language
        }

        val lines = mutableListOf<TranscriptLine>()
        val segments = mutableListOf<TranscriptionSegment>()
        var lineIndex = 1

        val activeVad = if (config.enableVAD) vad else null
        activeVad?.reset()

        val windowSize = 512
        var residual = FloatArray(0)
        val routingAccumulator = mutableListOf<FloatArray>()
        var routingTotalSamples = 0
        var totalProcessedSamples = 0L
        var utteranceStartSample = 0L
        var isSpeaking = false
        var recordedTotalAudioSec = 0f

        val chunkBuffer = mutableListOf<FloatArray>()
        var chunkBufferSamples = 0
        val targetChunkSamples = config.sampleRate * 6

        suspend fun emitSegment(segSamples: FloatArray, startSec: Float, endSec: Float) {
            if (segSamples.isEmpty()) return
            val activeEngine = engine ?: router.getResolvedEngine() ?: throw IllegalStateException("Engine not resolved")
            val activeLang = resolvedLang ?: config.language

            val rawText = activeEngine.decode(segSamples, config.sampleRate, language = activeLang).trim()
            val text = if (config.enableCleaner && cleaner != null) cleaner.clean(rawText) else rawText
            if (text.isNotBlank()) {
                val line = TranscriptLine(lineIndex++, startSec, endSec, text)
                lines.add(line)
                val segment = TranscriptionSegment((startSec * 1000).toLong(), (endSec * 1000).toLong(), text)
                segments.add(segment)

                val totalSec = if (recordedTotalAudioSec > 0f) recordedTotalAudioSec else (totalProcessedSamples / config.sampleRate.toFloat())
                val progress = if (totalSec > 0f) ((endSec / totalSec) * 100).toInt().coerceIn(1, 99) else 50
                onProgress?.invoke(progress, text)
                onSegment?.invoke(segment, progress)
            }
        }

        suspend fun processWindow(window: FloatArray) {
            totalProcessedSamples += windowSize

            if (activeVad != null) {
                activeVad.acceptWaveform(window)
                if (!isSpeaking && activeVad.isSpeechDetected()) {
                    isSpeaking = true
                    utteranceStartSample = (totalProcessedSamples - 6400L).coerceAtLeast(0L)
                }

                while (!activeVad.empty()) {
                    val segmentSamples = activeVad.front()
                    val segmentStartSec = utteranceStartSample / config.sampleRate.toFloat()
                    val segmentEndSec = totalProcessedSamples / config.sampleRate.toFloat()
                    activeVad.pop()

                    emitSegment(segmentSamples, segmentStartSec, segmentEndSec)
                    isSpeaking = false
                    utteranceStartSample = totalProcessedSamples
                }
            } else {
                chunkBuffer.add(window)
                chunkBufferSamples += windowSize

                if (chunkBufferSamples >= targetChunkSamples) {
                    val chunkArr = FloatArray(chunkBufferSamples)
                    var pos = 0
                    for (c in chunkBuffer) {
                        c.copyInto(chunkArr, pos)
                        pos += c.size
                    }
                    val segmentStartSec = (totalProcessedSamples - chunkBufferSamples) / config.sampleRate.toFloat()
                    val segmentEndSec = totalProcessedSamples / config.sampleRate.toFloat()
                    emitSegment(chunkArr, segmentStartSec, segmentEndSec)
                    chunkBuffer.clear()
                    chunkBufferSamples = 0
                }
            }
        }

        streamAudio { chunk, totalAudioSec ->
            if (recordedTotalAudioSec == 0f && totalAudioSec > 0f) {
                recordedTotalAudioSec = totalAudioSec
            }

            if (engine == null) {
                routingAccumulator.add(chunk)
                routingTotalSamples += chunk.size
                if (routingTotalSamples >= (config.sampleRate * 1.5f).toInt()) {
                    val slice = FloatArray(routingTotalSamples)
                    var pos = 0
                    for (c in routingAccumulator) {
                        c.copyInto(slice, pos)
                        pos += c.size
                    }
                    routingAccumulator.clear()
                    val decision = router.feedAudioForRouting(slice)
                    when (decision) {
                        is transcription.engine.RoutingDecision.Resolved -> {
                            engine = decision.engine
                            resolvedLang = decision.language
                        }
                        else -> {
                            engine = router.getResolvedEngine()
                            resolvedLang = config.language
                        }
                    }
                }
            }

            val combined = if (residual.isNotEmpty()) {
                val arr = FloatArray(residual.size + chunk.size)
                residual.copyInto(arr, 0)
                chunk.copyInto(arr, residual.size)
                arr
            } else chunk

            var offset = 0
            while (offset + windowSize <= combined.size) {
                processWindow(combined.copyOfRange(offset, offset + windowSize))
                offset += windowSize
            }

            val rem = combined.size - offset
            residual = if (rem > 0) combined.copyOfRange(offset, combined.size) else FloatArray(0)
        }

        if (engine == null && routingAccumulator.isNotEmpty()) {
            val slice = FloatArray(routingTotalSamples)
            var pos = 0
            for (c in routingAccumulator) {
                c.copyInto(slice, pos)
                pos += c.size
            }
            routingAccumulator.clear()
            val decision = router.feedAudioForRouting(slice)
            when (decision) {
                is transcription.engine.RoutingDecision.Resolved -> {
                    engine = decision.engine
                    resolvedLang = decision.language
                }
                else -> {
                    engine = router.getResolvedEngine() ?: router.resolveEngineForLanguage(config.language)
                    resolvedLang = config.language
                }
            }
        }

        if (residual.isNotEmpty()) {
            val win = FloatArray(windowSize)
            residual.copyInto(win, 0)
            processWindow(win)
        }

        if (activeVad != null) {
            if (isSpeaking) {
                activeVad.acceptWaveform(FloatArray((config.sampleRate * 0.5f).toInt()))
            }
            while (!activeVad.empty()) {
                val segmentSamples = activeVad.front()
                val segmentStartSec = utteranceStartSample / config.sampleRate.toFloat()
                val segmentEndSec = totalProcessedSamples / config.sampleRate.toFloat()
                activeVad.pop()
                emitSegment(segmentSamples, segmentStartSec, segmentEndSec)
            }
        } else if (chunkBufferSamples > 0) {
            val chunkArr = FloatArray(chunkBufferSamples)
            var pos = 0
            for (c in chunkBuffer) {
                c.copyInto(chunkArr, pos)
                pos += c.size
            }
            val segmentStartSec = (totalProcessedSamples - chunkBufferSamples).coerceAtLeast(0L) / config.sampleRate.toFloat()
            val segmentEndSec = totalProcessedSamples / config.sampleRate.toFloat()
            emitSegment(chunkArr, segmentStartSec, segmentEndSec)
            chunkBuffer.clear()
            chunkBufferSamples = 0
        }

        onProgress?.invoke(100, "")

        val fullText = if (paragraphGrouper != null && segments.isNotEmpty()) {
            paragraphGrouper.groupSegments(segments).first
        } else {
            lines.joinToString("\n\n") { it.text }
        }

        val totalCalculatedAudioSec = if (recordedTotalAudioSec > 0f) recordedTotalAudioSec else (totalProcessedSamples / config.sampleRate.toFloat())
        val processingTimeMs = timeMark.elapsedNow().inWholeMilliseconds
        val rtf = if (totalCalculatedAudioSec > 0f) (processingTimeMs / 1000.0f) / totalCalculatedAudioSec else 0f
        val resolvedEngine = engine ?: router.getResolvedEngine()

        return TranscriptionResult.Success(
            fullText = fullText,
            lines = lines,
            segments = segments,
            detectedLanguage = resolvedLang ?: config.language,
            audioDurationSec = totalCalculatedAudioSec,
            processingTimeMs = processingTimeMs,
            rtf = rtf,
            engineUsed = resolvedEngine?.name ?: "Unknown",
            hardwareInfo = resolvedEngine?.hardwareInfo
        )
    }
}
