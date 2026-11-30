package transcription.engine

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingManager
import com.k2fsa.sherpa.onnx.SpokenLanguageIdentification
import com.k2fsa.sherpa.onnx.Vad
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import transcription.audio.AudioResampler
import transcription.model.DiarizedSegment
import transcription.model.HardwareExecutionInfo
import transcription.model.LanguageDetectionResult
import transcription.model.SpeakerIdentificationResult
import transcription.model.SpeakerProfile
import transcription.model.SpeechEnhancementResult
import transcription.model.TimestampedWord
import java.util.Locale

class SherpaOnnxAsrEngine(
    override val name: String,
    override val isMonotonic: Boolean,
    private val recognizer: OfflineRecognizer,
    override val hardwareInfo: HardwareExecutionInfo? = null
) : AsrEngine {

    companion object {
        fun create(
            name: String,
            isMonotonic: Boolean,
            config: OfflineRecognizerConfig,
            assetManager: AssetManager? = null,
            hardwareInfo: HardwareExecutionInfo? = null
        ): SherpaOnnxAsrEngine {
            val recognizer = OfflineRecognizer(assetManager = assetManager, config = config)
            return SherpaOnnxAsrEngine(name, isMonotonic, recognizer, hardwareInfo)
        }
    }

    override suspend fun decode(
        samples: FloatArray,
        sampleRate: Int,
        language: String?,
        prompt: String?
    ): String = withContext(Dispatchers.Default) {
        if (samples.isEmpty()) return@withContext ""
        val stream = recognizer.createStream()
        try {
            val normalizedLang = normalizeOptionLang(language)
            if (normalizedLang != null) {
                runCatching { stream.setOption("language", normalizedLang) }
            }
            if (!prompt.isNullOrBlank()) {
                runCatching { stream.setOption("prompt", prompt) }
            }
            stream.acceptWaveform(samples, sampleRate)
            recognizer.decode(stream)
            var text = recognizer.getResult(stream).text.trim()

            if (text.isEmpty() && normalizedLang != null) {
                val fallback = recognizer.createStream()
                try {
                    fallback.acceptWaveform(samples, sampleRate)
                    recognizer.decode(fallback)
                    text = recognizer.getResult(fallback).text.trim()
                } finally {
                    fallback.release()
                }
            }
            text
        } catch (_: Throwable) {
            ""
        } finally {
            stream.release()
        }
    }

    override suspend fun decodeWithWords(
        samples: FloatArray,
        sampleRate: Int,
        language: String?,
        prompt: String?
    ): List<TimestampedWord> = withContext(Dispatchers.Default) {
        if (samples.isEmpty()) return@withContext emptyList()
        val stream = recognizer.createStream()
        try {
            val normalizedLang = normalizeOptionLang(language)
            if (normalizedLang != null) runCatching { stream.setOption("language", normalizedLang) }
            if (!prompt.isNullOrBlank()) runCatching { stream.setOption("prompt", prompt) }

            stream.acceptWaveform(samples, sampleRate)
            recognizer.decode(stream)
            val result = recognizer.getResult(stream)
            val text = result.text.trim()
            if (text.isEmpty()) return@withContext emptyList()

            if (result.timestamps.isNotEmpty() && result.tokens.isNotEmpty()) {
                val words = mutableListOf<TimestampedWord>()
                var currentWord = StringBuilder()
                var wordStart = 0f
                var wordEnd = 0f
                var hasActive = false

                for (i in result.tokens.indices) {
                    val token = result.tokens[i]
                    val time = result.timestamps.getOrElse(i) { 0f }
                    val dur = result.durations.getOrElse(i) { 0.1f }
                    val isNew = token.startsWith(" ") || token.startsWith("▁") || token.startsWith("Ġ")
                    val clean = token.replace("▁", "").replace("Ġ", "").trim()

                    if (isNew && hasActive) {
                        if (currentWord.isNotBlank()) {
                            words.add(TimestampedWord(wordStart, wordEnd, currentWord.toString().trim()))
                        }
                        currentWord = StringBuilder()
                        wordStart = time
                        wordEnd = time + dur
                        currentWord.append(clean)
                    } else {
                        if (!hasActive) {
                            wordStart = time
                            hasActive = true
                        }
                        wordEnd = time + dur
                        currentWord.append(clean)
                    }
                }
                if (currentWord.isNotBlank()) {
                    words.add(TimestampedWord(wordStart, wordEnd, currentWord.toString().trim()))
                }
                if (words.isNotEmpty()) return@withContext words
            }

            super.decodeWithWords(samples, sampleRate, language, prompt)
        } catch (_: Throwable) {
            emptyList()
        } finally {
            stream.release()
        }
    }

    override suspend fun release() {
        recognizer.release()
    }

    private fun normalizeOptionLang(language: String?): String? {
        val clean = language?.trim()?.lowercase()?.takeIf { it.isNotBlank() && it != "auto" } ?: return null
        return when (clean) {
            "zh-hk", "zh_hk", "cantonese" -> "yue"
            else -> clean
        }
    }
}

class AndroidSherpaOnlineAsrEngine(
    override val name: String,
    override val hardwareInfo: HardwareExecutionInfo,
    private val recognizer: OnlineRecognizer
) : StreamingAsrEngine {
    private val stream: OnlineStream = recognizer.createStream()

    override fun acceptWaveform(samples: FloatArray, sampleRate: Int) {
        if (samples.isNotEmpty()) {
            stream.acceptWaveform(samples, sampleRate)
        }
    }

    override fun decodeReady(): String {
        while (recognizer.isReady(stream)) {
            recognizer.decode(stream)
        }
        return recognizer.getResult(stream).text
    }

    override fun isEndpoint(): Boolean = recognizer.isEndpoint(stream)

    override fun resetStream() = recognizer.reset(stream)

    override fun release() {
        stream.release()
        recognizer.release()
    }
}

class AndroidSherpaSileroVad(
    private val vad: Vad,
    override val hardwareInfo: HardwareExecutionInfo
) : VoiceActivityDetector {
    override fun reset() = vad.reset()
    override fun acceptWaveform(samples: FloatArray) = vad.acceptWaveform(samples)
    override fun isSpeechDetected(): Boolean = vad.isSpeechDetected()
    override fun computeProbability(samples: FloatArray): Float = vad.compute(samples)
    override fun empty(): Boolean = vad.empty()
    override fun front(): FloatArray = vad.front().samples
    override fun pop() = vad.pop()
    override fun release() = vad.release()
}

class AndroidSherpaWhisperSlid(
    private val slid: SpokenLanguageIdentification,
    override val hardwareInfo: HardwareExecutionInfo
) : LanguageIdentifier {

    override suspend fun identifyLanguage(samples: FloatArray, sampleRate: Int): String? =
        identifyLanguageDetailed(samples, sampleRate)?.languageCode

    override suspend fun identifyLanguageDetailed(
        samples: FloatArray,
        sampleRate: Int
    ): LanguageDetectionResult? = withContext(Dispatchers.Default) {
        if (samples.isEmpty()) return@withContext null
        val mark = kotlin.time.TimeSource.Monotonic.markNow()
        val stream = slid.createStream()
        try {
            stream.acceptWaveform(samples, sampleRate)
            val code = slid.compute(stream).trim()
            if (code.isBlank()) return@withContext null
            val normalized = SmartHybridRouter.normalizeLangCode(code)
            val display = Locale.forLanguageTag(normalized).getDisplayLanguage(Locale.ENGLISH)
                .takeIf { it.isNotBlank() } ?: normalized
            LanguageDetectionResult(
                languageCode = normalized,
                displayName = display,
                latencyMs = mark.elapsedNow().inWholeMilliseconds,
                hardwareInfo = hardwareInfo
            )
        } catch (_: Throwable) {
            null
        } finally {
            stream.release()
        }
    }

    override fun release() = slid.release()
}

class AndroidSherpaSpeechEnhancer(
    override val name: String,
    override val hardwareInfo: HardwareExecutionInfo,
    private val denoiser: OfflineSpeechDenoiser
) : SpeechEnhancer {
    override val targetSampleRate: Int
        get() = denoiser.sampleRate

    override suspend fun enhance(samples: FloatArray, sampleRate: Int): SpeechEnhancementResult =
        withContext(Dispatchers.Default) {
            val mark = kotlin.time.TimeSource.Monotonic.markNow()
            val inputRms = AudioResampler.computeRmsDb(samples)
            val audio = denoiser.run(samples, sampleRate)
            val out = audio.samples
            val elapsed = mark.elapsedNow().inWholeMilliseconds
            val durSec = if (sampleRate > 0) samples.size / sampleRate.toFloat() else 0f
            val rtf = if (durSec > 0f) (elapsed / 1000f) / durSec else 0f
            SpeechEnhancementResult(
                enhancedSamples = out,
                sampleRate = audio.sampleRate,
                processingTimeMs = elapsed,
                rtf = rtf,
                inputRmsDb = inputRms,
                outputRmsDb = AudioResampler.computeRmsDb(out),
                hardwareInfo = hardwareInfo
            )
        }

    override fun release() = denoiser.release()
}

class AndroidSherpaSpeakerDiarizer(
    override val hardwareInfo: HardwareExecutionInfo,
    private val diarizer: OfflineSpeakerDiarization,
    private val configTemplate: OfflineSpeakerDiarizationConfig
) : SpeakerDiarizer {
    override val expectedSampleRate: Int
        get() = diarizer.sampleRate()

    override suspend fun diarize(
        samples: FloatArray,
        sampleRate: Int,
        numSpeakers: Int,
        threshold: Float,
        onProgress: ((Float) -> Unit)?
    ): List<DiarizedSegment> = withContext(Dispatchers.Default) {
        val targetRate = diarizer.sampleRate()
        val input = if (sampleRate != targetRate) {
            AudioResampler.resampleLinear(samples, sampleRate, targetRate)
        } else samples

        configTemplate.clustering.numClusters = numSpeakers
        configTemplate.clustering.threshold = threshold
        configTemplate.clustering.computeConfidence = true
        diarizer.setConfig(configTemplate)

        val segments = if (onProgress != null) {
            diarizer.processWithCallback(input, { processed, total, _ ->
                if (total > 0) onProgress((processed.toFloat() / total).coerceIn(0f, 1f))
                0
            })
        } else {
            diarizer.process(input)
        }

        segments.map { seg ->
            DiarizedSegment(
                startSec = seg.start,
                endSec = seg.end,
                speakerId = seg.speaker,
                speakerLabel = "Speaker ${seg.speaker + 1}",
                confidence = seg.confidence
            )
        }
    }

    override fun release() = diarizer.release()
}

class AndroidSherpaSpeakerIdentifier(
    override val hardwareInfo: HardwareExecutionInfo,
    private val extractor: SpeakerEmbeddingExtractor
) : SpeakerIdentifier {
    private val manager = SpeakerEmbeddingManager(extractor.dim())
    private val storedEmbeddings = linkedMapOf<String, MutableList<FloatArray>>()

    override val embeddingDim: Int
        get() = extractor.dim()

    override suspend fun computeEmbedding(samples: FloatArray, sampleRate: Int): FloatArray =
        withContext(Dispatchers.Default) {
            val stream = extractor.createStream()
            try {
                stream.acceptWaveform(samples, sampleRate)
                stream.inputFinished()
                if (!extractor.isReady(stream)) {
                    throw IllegalStateException("Audio sample is too short for speaker embedding extraction.")
                }
                extractor.compute(stream)
            } finally {
                stream.release()
            }
        }

    override suspend fun registerSpeaker(
        name: String,
        samplesList: List<FloatArray>,
        sampleRate: Int
    ): Boolean {
        val cleanName = name.trim()
        if (cleanName.isEmpty() || samplesList.isEmpty()) return false
        val embeddings = samplesList.map { computeEmbedding(it, sampleRate) }
        return registerSpeakerEmbedding(cleanName, embeddings)
    }

    override suspend fun registerSpeakerEmbedding(name: String, embeddings: List<FloatArray>): Boolean =
        withContext(Dispatchers.Default) {
            val cleanName = name.trim()
            if (cleanName.isEmpty() || embeddings.isEmpty()) return@withContext false
            if (manager.contains(cleanName)) {
                manager.remove(cleanName)
            }
            val ok = manager.add(cleanName, embeddings.toTypedArray())
            if (ok) {
                storedEmbeddings[cleanName] = embeddings.toMutableList()
            }
            ok
        }

    override suspend fun identifySpeaker(
        samples: FloatArray,
        sampleRate: Int,
        threshold: Float
    ): SpeakerIdentificationResult = withContext(Dispatchers.Default) {
        val mark = kotlin.time.TimeSource.Monotonic.markNow()
        val emb = computeEmbedding(samples, sampleRate)
        val matched = manager.search(emb, threshold).trim()
        val elapsed = mark.elapsedNow().inWholeMilliseconds
        SpeakerIdentificationResult(
            matchedName = matched.takeIf { it.isNotEmpty() },
            isMatch = matched.isNotEmpty(),
            threshold = threshold,
            latencyMs = elapsed,
            hardwareInfo = hardwareInfo
        )
    }

    override suspend fun verifySpeaker(
        name: String,
        samples: FloatArray,
        sampleRate: Int,
        threshold: Float
    ): Boolean = withContext(Dispatchers.Default) {
        val emb = computeEmbedding(samples, sampleRate)
        manager.verify(name.trim(), emb, threshold)
    }

    override fun removeSpeaker(name: String): Boolean {
        storedEmbeddings.remove(name.trim())
        return manager.remove(name.trim())
    }

    override fun containsSpeaker(name: String): Boolean = manager.contains(name.trim())

    override fun getRegisteredSpeakerNames(): List<String> = manager.allSpeakerNames().toList()

    override fun getProfiles(): List<SpeakerProfile> = storedEmbeddings.map { (name, list) ->
        SpeakerProfile(
            name = name,
            sampleCount = list.size,
            embeddingDim = embeddingDim,
            embeddings = list.map { it.toList() }
        )
    }

    override fun restoreProfiles(profiles: List<SpeakerProfile>) {
        for (p in profiles) {
            val arrays = p.embeddings.map { it.toFloatArray() }.toTypedArray()
            if (arrays.isNotEmpty()) {
                if (manager.contains(p.name)) manager.remove(p.name)
                if (manager.add(p.name, arrays)) {
                    storedEmbeddings[p.name] = arrays.toMutableList()
                }
            }
        }
    }

    override fun release() {
        manager.release()
        extractor.release()
    }
}
