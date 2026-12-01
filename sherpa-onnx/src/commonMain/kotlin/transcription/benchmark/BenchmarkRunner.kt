package transcription.benchmark

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import transcription.engine.PlatformEngineFactory
import transcription.engine.PlatformHardware
import transcription.engine.SmartHybridRouter
import transcription.engine.SpeechEnhancer
import transcription.engine.VoiceActivityDetector
import transcription.manager.AsrModelInfo
import transcription.manager.ModelEngineType
import transcription.manager.ModelManager
import transcription.model.BenchmarkRunResult
import transcription.model.HardwareAccelerator
import transcription.model.TranscriptionConfig
import transcription.model.TranscriptionEngineType
import transcription.model.TranscriptionResult
import transcription.pipeline.ParagraphGrouper
import transcription.pipeline.TranscriptCleaner
import transcription.strategy.FileTranscriptionStrategy
import kotlin.math.roundToInt

data class BenchmarkScenario(
    val id: String,
    val label: String,
    val model: AsrModelInfo,
    val accelerator: HardwareAccelerator = HardwareAccelerator.CPU,
    val numThreads: Int = 2,
    val useVad: Boolean = true,
    val useEnhancement: Boolean = false,
    val language: String? = null
)

/**
 * Runs repeatable side-by-side comparisons across ASR models, hardware execution providers
 * (CPU / GPU / NPU), VAD gating, and Speech Enhancement, measuring init time, processing latency,
 * RTF, speedup, memory delta, and output preview.
 */
class BenchmarkRunner(
    private val modelManager: ModelManager
) {
    private val storageProvider = modelManager.getStorageProvider()

    suspend fun runSuite(
        samples: FloatArray,
        sampleRate: Int = 16000,
        scenarios: List<BenchmarkScenario>,
        vadModel: AsrModelInfo? = null,
        enhancerModel: AsrModelInfo? = null,
        onScenarioStarted: (index: Int, total: Int, scenario: BenchmarkScenario) -> Unit = { _, _, _ -> },
        onScenarioCompleted: (BenchmarkRunResult) -> Unit = {}
    ): List<BenchmarkRunResult> {
        val results = mutableListOf<BenchmarkRunResult>()
        val audioDurationSec = if (sampleRate > 0) samples.size / sampleRate.toFloat() else 0f

        scenarios.forEachIndexed { idx, scenario ->
            onScenarioStarted(idx + 1, scenarios.size, scenario)
            val result = runSingle(
                samples = samples,
                sampleRate = sampleRate,
                audioDurationSec = audioDurationSec,
                scenario = scenario,
                vadModel = vadModel,
                enhancerModel = enhancerModel
            )
            results.add(result)
            onScenarioCompleted(result)
        }
        return results
    }

    private suspend fun runSingle(
        samples: FloatArray,
        sampleRate: Int,
        audioDurationSec: Float,
        scenario: BenchmarkScenario,
        vadModel: AsrModelInfo?,
        enhancerModel: AsrModelInfo?
    ): BenchmarkRunResult {
        val memBefore = PlatformHardware.currentUsedMemoryMB()
        var vad: VoiceActivityDetector? = null
        var enhancer: SpeechEnhancer? = null

        return try {
            if (!modelManager.isModelDownloaded(scenario.model)) {
                return BenchmarkRunResult(
                    id = scenario.id,
                    label = scenario.label,
                    modelId = scenario.model.id,
                    modelName = scenario.model.name,
                    hardwareRequested = scenario.accelerator,
                    hardwareActual = HardwareAccelerator.CPU,
                    providerUsed = "n/a",
                    vadEnabled = scenario.useVad,
                    enhancementEnabled = scenario.useEnhancement,
                    strategy = if (scenario.useVad) "VAD-Segmented" else "Chunked",
                    audioDurationSec = audioDurationSec,
                    initTimeMs = 0L,
                    processingTimeMs = 0L,
                    rtf = 0f,
                    speedupX = 0f,
                    memoryDeltaMB = 0f,
                    detectedLanguage = scenario.language,
                    wordCount = 0,
                    transcriptPreview = "",
                    error = "Model '${scenario.model.name}' is not downloaded."
                )
            }

            val initMark = kotlin.time.TimeSource.Monotonic.markNow()
            val engine = PlatformEngineFactory.createAsrEngine(
                model = scenario.model,
                storageProvider = storageProvider,
                accelerator = scenario.accelerator,
                numThreads = scenario.numThreads
            )

            if (scenario.useVad && vadModel != null && modelManager.isModelDownloaded(vadModel)) {
                vad = PlatformEngineFactory.createVad(
                    model = vadModel,
                    storageProvider = storageProvider,
                    accelerator = HardwareAccelerator.CPU
                )
            }

            if (scenario.useEnhancement && enhancerModel != null && modelManager.isModelDownloaded(enhancerModel)) {
                enhancer = PlatformEngineFactory.createSpeechEnhancer(
                    model = enhancerModel,
                    storageProvider = storageProvider,
                    accelerator = scenario.accelerator,
                    numThreads = scenario.numThreads
                )
            }
            val initTimeMs = initMark.elapsedNow().inWholeMilliseconds

            try {
                val engineType = when (scenario.model.engineType) {
                    ModelEngineType.PARAKEET -> TranscriptionEngineType.PARAKEET_ONNX
                    ModelEngineType.SENSE_VOICE -> TranscriptionEngineType.SENSE_VOICE_ONNX
                    else -> TranscriptionEngineType.WHISPER_ONNX
                }

                val lang = scenario.language ?: scenario.model.pinnedLanguage ?: "en"
                val cfg = TranscriptionConfig(
                    engineType = engineType,
                    hardwareAccelerator = scenario.accelerator,
                    numThreads = scenario.numThreads,
                    language = lang,
                    autoDetectLanguage = false,
                    enableVAD = scenario.useVad && vad != null,
                    enableSpeechEnhancement = scenario.useEnhancement && enhancer != null,
                    sampleRate = sampleRate
                )
                val router = SmartHybridRouter(
                    config = cfg,
                    parakeetEngine = engine,
                    whisperEngine = engine,
                    senseVoiceEngine = engine
                )
                val strategy = FileTranscriptionStrategy(
                    config = cfg,
                    router = router,
                    vad = vad,
                    cleaner = TranscriptCleaner(),
                    paragraphGrouper = ParagraphGrouper(),
                    speechEnhancer = enhancer
                )

                val res = strategy.transcribeAudio(
                    samples = samples,
                    fileName = "benchmark.wav",
                    language = lang
                )

                val memAfter = PlatformHardware.currentUsedMemoryMB()
                val memDelta = (memAfter - memBefore).coerceAtLeast(0f)

                when (res) {
                    is TranscriptionResult.Success -> {
                        val rtf = if (audioDurationSec > 0f) (res.processingTimeMs / 1000f) / audioDurationSec else 0f
                        val speedup = if (rtf > 0f) 1f / rtf else 0f
                        val hw = res.hardwareInfo ?: engine.hardwareInfo
                        val words = res.fullText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.size
                        BenchmarkRunResult(
                            id = scenario.id,
                            label = scenario.label,
                            modelId = scenario.model.id,
                            modelName = scenario.model.name,
                            hardwareRequested = scenario.accelerator,
                            hardwareActual = hw?.activeAccelerator ?: HardwareAccelerator.CPU,
                            providerUsed = hw?.activeProvider ?: "cpu",
                            vadEnabled = cfg.enableVAD,
                            enhancementEnabled = cfg.enableSpeechEnhancement,
                            strategy = if (cfg.enableVAD) "VAD-Segmented" else "Chunked",
                            audioDurationSec = audioDurationSec,
                            initTimeMs = initTimeMs,
                            processingTimeMs = res.processingTimeMs,
                            rtf = rtf,
                            speedupX = speedup,
                            memoryDeltaMB = memDelta,
                            detectedLanguage = res.detectedLanguage,
                            wordCount = words,
                            transcriptPreview = res.fullText.take(240),
                            fallbackOccurred = hw?.fallbackOccurred == true,
                            hardwareNotes = hw?.notes.orEmpty()
                        )
                    }
                    is TranscriptionResult.Error -> {
                        BenchmarkRunResult(
                            id = scenario.id,
                            label = scenario.label,
                            modelId = scenario.model.id,
                            modelName = scenario.model.name,
                            hardwareRequested = scenario.accelerator,
                            hardwareActual = engine.hardwareInfo?.activeAccelerator ?: HardwareAccelerator.CPU,
                            providerUsed = engine.hardwareInfo?.activeProvider ?: "cpu",
                            vadEnabled = scenario.useVad,
                            enhancementEnabled = scenario.useEnhancement,
                            strategy = if (scenario.useVad) "VAD-Segmented" else "Chunked",
                            audioDurationSec = audioDurationSec,
                            initTimeMs = initTimeMs,
                            processingTimeMs = 0L,
                            rtf = 0f,
                            speedupX = 0f,
                            memoryDeltaMB = memDelta,
                            detectedLanguage = lang,
                            wordCount = 0,
                            transcriptPreview = "",
                            error = res.message
                        )
                    }
                    else -> error("Unexpected result type")
                }
            } finally {
                engine.release()
            }
        } catch (t: Throwable) {
            BenchmarkRunResult(
                id = scenario.id,
                label = scenario.label,
                modelId = scenario.model.id,
                modelName = scenario.model.name,
                hardwareRequested = scenario.accelerator,
                hardwareActual = HardwareAccelerator.CPU,
                providerUsed = "cpu",
                vadEnabled = scenario.useVad,
                enhancementEnabled = scenario.useEnhancement,
                strategy = if (scenario.useVad) "VAD-Segmented" else "Chunked",
                audioDurationSec = audioDurationSec,
                initTimeMs = 0L,
                processingTimeMs = 0L,
                rtf = 0f,
                speedupX = 0f,
                memoryDeltaMB = 0f,
                detectedLanguage = scenario.language,
                wordCount = 0,
                transcriptPreview = "",
                error = t.message ?: t::class.simpleName ?: "Benchmark failed"
            )
        } finally {
            vad?.release()
            enhancer?.release()
        }
    }

    companion object {
        private val json = Json { prettyPrint = true }

        fun exportMarkdown(results: List<BenchmarkRunResult>): String = buildString {
            appendLine("# Sherpa-ONNX Benchmark Comparison")
            appendLine()
            appendLine("| Label | Model | Req HW | Actual HW | Provider | Fallback | VAD | Enhance | Init (ms) | Decode (ms) | RTF | Speedup | Words | Status |")
            appendLine("|---|---|---|---|---|---|---|---|---|---|---|---|---|---|")
            for (r in results) {
                val rtfStr = ((r.rtf * 1000f).roundToInt() / 1000f).toString()
                val spdStr = "${((r.speedupX * 10f).roundToInt() / 10f)}x"
                val status = r.error ?: "OK"
                appendLine("| ${r.label} | ${r.modelName} | ${r.hardwareRequested.label} | ${r.hardwareActual.label} | ${r.providerUsed} | ${r.fallbackOccurred} | ${r.vadEnabled} | ${r.enhancementEnabled} | ${r.initTimeMs} | ${r.processingTimeMs} | $rtfStr | $spdStr | ${r.wordCount} | $status |")
            }
        }

        fun exportCsv(results: List<BenchmarkRunResult>): String = buildString {
            appendLine("label,model_id,model_name,hw_requested,hw_actual,provider,fallback,notes,vad,enhancement,audio_sec,init_ms,decode_ms,rtf,speedup_x,mem_delta_mb,words,error")
            for (r in results) {
                val safeNotes = r.hardwareNotes.replace(",", ";")
                val safeErr = (r.error ?: "").replace(",", ";")
                appendLine("${r.label},${r.modelId},${r.modelName},${r.hardwareRequested},${r.hardwareActual},${r.providerUsed},${r.fallbackOccurred},$safeNotes,${r.vadEnabled},${r.enhancementEnabled},${r.audioDurationSec},${r.initTimeMs},${r.processingTimeMs},${r.rtf},${r.speedupX},${r.memoryDeltaMB},${r.wordCount},$safeErr")
            }
        }

        fun exportJson(results: List<BenchmarkRunResult>): String = json.encodeToString(results)
    }
}
