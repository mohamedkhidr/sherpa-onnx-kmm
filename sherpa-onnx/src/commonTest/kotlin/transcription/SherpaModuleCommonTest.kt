package transcription

import kotlinx.coroutines.test.runTest
import transcription.audio.AudioResampler
import transcription.benchmark.BenchmarkRunner
import transcription.engine.AsrEngine
import transcription.engine.LanguageIdentifier
import transcription.engine.SmartHybridRouter
import transcription.manager.DefaultModelsCatalog
import transcription.manager.ModelEngineType
import transcription.manager.ModelManager
import transcription.manager.ModelStorageProvider
import transcription.model.BenchmarkRunResult
import transcription.model.HardwareAccelerator
import transcription.model.RealtimeStrategyType
import transcription.model.TranscriptionConfig
import transcription.model.TranscriptionEngineType
import transcription.model.TranscriptionResult
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private class FakeStorageProvider(
    private val presentFilesByDir: MutableMap<String, MutableSet<String>> = mutableMapOf()
) : ModelStorageProvider {
    override fun getModelsRootDirectory(): String = "/virtual/asr_models"
    override fun getModelDirectoryPath(dirName: String): String = "/virtual/asr_models/$dirName"
    override fun doesFileExist(dirName: String, fileName: String): Boolean =
        presentFilesByDir[dirName]?.contains(fileName) == true

    override fun areExpectedFilesPresent(dirName: String, expectedFiles: List<String>): Boolean {
        val present = presentFilesByDir[dirName] ?: return false
        return if (expectedFiles.isEmpty()) present.isNotEmpty() else expectedFiles.all { it in present }
    }

    override fun deleteModelDirectory(dirName: String): Boolean = presentFilesByDir.remove(dirName) != null
    override fun getModelDiskSize(dirName: String): Long = 0L
    override fun importLocalDirectory(sourcePath: String, targetDirName: String): Boolean = true
    override fun writeBytesToModelRoot(fileName: String, bytes: ByteArray): String = "/virtual/asr_models/$fileName"
}

private class FakeEngine(
    override val name: String,
    override val isMonotonic: Boolean,
    private val output: String
) : AsrEngine {
    override suspend fun decode(samples: FloatArray, sampleRate: Int, language: String?, prompt: String?): String = output
}

private class FakeSlid(private val detectedCode: String) : LanguageIdentifier {
    override suspend fun identifyLanguage(samples: FloatArray, sampleRate: Int): String = detectedCode
}

class SherpaModuleCommonTest {

    @Test
    fun testCatalogAndModelPresenceViaStorageContract() {
        val storage = FakeStorageProvider()
        val manager = ModelManager(storage)
        val all = manager.getAvailableModels()

        assertTrue(all.any { it.id == DefaultModelsCatalog.PARAKEET_TDT_110M.id })
        assertTrue(all.any { it.id == DefaultModelsCatalog.PARAKEET_TDT_0_6B_V3_EURO.id && it.supportsLanguage("fr") && it.supportsLanguage("de") })
        assertTrue(all.any { it.id == DefaultModelsCatalog.WHISPER_SMALL.id && it.supportsLanguage("ar") })
        assertTrue(all.any { it.id == DefaultModelsCatalog.SENSE_VOICE_CANTONESE.id && it.supportsLanguage("yue") })
        assertTrue(all.any { it.engineType == ModelEngineType.VAD })
        assertTrue(all.any { it.engineType == ModelEngineType.SLID })
        assertTrue(all.any { it.engineType == ModelEngineType.SPEECH_ENHANCEMENT })
        assertTrue(all.any { it.engineType == ModelEngineType.DIARIZATION_SEGMENTATION })
        assertTrue(all.any { it.engineType == ModelEngineType.SPEAKER_EMBEDDING })

        val vad = DefaultModelsCatalog.SILERO_VAD
        assertFalse(manager.isModelPresent(vad))
        val vadFiles = mutableSetOf("silero_vad.onnx")
        val presentStorage = FakeStorageProvider(mutableMapOf(vad.dirName to vadFiles))
        assertTrue(ModelManager(presentStorage).isModelPresent(vad))
    }

    @Test
    fun testSmartHybridRouterRoutesEnglishCantoneseAndNonEuroLanguages() = runTest {
        val parakeetEn = FakeEngine("Parakeet-EN", isMonotonic = true, output = "english")
        val parakeetEuro = FakeEngine("Parakeet-Euro", isMonotonic = true, output = "euro")
        val whisper = FakeEngine("Whisper", isMonotonic = false, output = "multilingual")
        val senseVoice = FakeEngine("SenseVoice", isMonotonic = true, output = "cantonese")

        val cfg = TranscriptionConfig(engineType = TranscriptionEngineType.AUTO_ROUTER, autoDetectLanguage = true)

        val euroRouter = SmartHybridRouter(
            config = cfg,
            parakeetEngine = parakeetEn,
            whisperEngine = whisper,
            senseVoiceEngine = senseVoice,
            languageIdentifier = FakeSlid("fr"),
            parakeetEuroEngine = parakeetEuro
        )
        assertEquals(parakeetEn, euroRouter.resolveEngineForLanguage("en"))
        assertEquals(parakeetEuro, euroRouter.resolveEngineForLanguage("fr"))
        assertEquals(parakeetEuro, euroRouter.resolveEngineForLanguage("de"))
        assertEquals(senseVoice, euroRouter.resolveEngineForLanguage("yue"))
        assertEquals(senseVoice, euroRouter.resolveEngineForLanguage("zh-HK"))
        assertEquals(whisper, euroRouter.resolveEngineForLanguage("ar"))
    }

    @Test
    fun testModelManagerResolveBestFitSelectsLanguageSpecificParakeetEuroAndWhisper() {
        val present = mutableMapOf(
            DefaultModelsCatalog.PARAKEET_TDT_110M.dirName to DefaultModelsCatalog.PARAKEET_TDT_110M.expectedFiles.toMutableSet(),
            DefaultModelsCatalog.PARAKEET_TDT_0_6B_V3_EURO.dirName to DefaultModelsCatalog.PARAKEET_TDT_0_6B_V3_EURO.expectedFiles.toMutableSet(),
            DefaultModelsCatalog.WHISPER_TINY.dirName to DefaultModelsCatalog.WHISPER_TINY.expectedFiles.toMutableSet(),
            DefaultModelsCatalog.WHISPER_SMALL.dirName to DefaultModelsCatalog.WHISPER_SMALL.expectedFiles.toMutableSet(),
            DefaultModelsCatalog.SENSE_VOICE_CANTONESE.dirName to DefaultModelsCatalog.SENSE_VOICE_CANTONESE.expectedFiles.toMutableSet()
        )
        val manager = ModelManager(FakeStorageProvider(present))

        assertEquals(
            DefaultModelsCatalog.PARAKEET_TDT_110M.id,
            manager.resolveBestFitModel("en", preferredParakeetId = DefaultModelsCatalog.PARAKEET_TDT_110M.id).id
        )
        // Euro language automatically selects Parakeet v3 Euro even if EN 110M is preferred for EN
        assertEquals(
            DefaultModelsCatalog.PARAKEET_TDT_0_6B_V3_EURO.id,
            manager.resolveBestFitModel("fr", preferredParakeetId = DefaultModelsCatalog.PARAKEET_TDT_110M.id).id
        )
        // Cantonese picks language-specific SenseVoice model
        assertEquals(
            DefaultModelsCatalog.SENSE_VOICE_CANTONESE.id,
            manager.resolveBestFitModel("zh-HK").id
        )
        // Non-Euro / non-specific language picks highest-accuracy present Whisper
        assertEquals(
            DefaultModelsCatalog.WHISPER_SMALL.id,
            manager.resolveBestFitModel("ar").id
        )
    }

    @Test
    fun testAllRealtimeStrategiesEmitResults() = runTest {
        val parakeet = FakeEngine("Parakeet", isMonotonic = true, output = "hello sherpa")
        val whisper = FakeEngine("Whisper", isMonotonic = false, output = "hello whisper")

        for (strategy in listOf(
            RealtimeStrategyType.VAD_REDECODING,
            RealtimeStrategyType.LOCAL_AGREEMENT,
            RealtimeStrategyType.SLIDING_WINDOW
        )) {
            val transcriber = UnifiedTranscriber(
                config = TranscriptionConfig(realtimeStrategy = strategy, enableVAD = false),
                parakeetEngine = parakeet,
                whisperEngine = whisper
            )
            val session = transcriber.createDictationSession(strategy)
            val chunk = FloatArray(32000) { 0.1f }
            var sawInterim = false
            session.feedAudio(chunk) {
                sawInterim = true
            }
            val finalStr = session.finish()
            assertNotNull(finalStr)
            assertTrue(sawInterim, "Strategy $strategy should emit interim output")
        }
    }

    @Test
    fun testWavRoundTripAndBenchmarkExport() {
        val pcm = FloatArray(1600) { 0.25f }
        val wav = AudioResampler.encodePcmToWav(pcm, 16000)
        assertEquals(44 + 3200, wav.size)

        val rows = listOf(
            BenchmarkRunResult(
                id = "1",
                label = "Parakeet 110M • CPU",
                modelId = "parakeet-tdt-110m",
                modelName = "Parakeet 110M",
                hardwareRequested = HardwareAccelerator.CPU,
                hardwareActual = HardwareAccelerator.CPU,
                providerUsed = "cpu",
                vadEnabled = true,
                enhancementEnabled = false,
                strategy = "VAD-Segmented",
                audioDurationSec = 10f,
                initTimeMs = 120,
                processingTimeMs = 350,
                rtf = 0.035f,
                speedupX = 28.5f,
                memoryDeltaMB = 12.5f,
                detectedLanguage = "en",
                wordCount = 24,
                transcriptPreview = "hello world"
            )
        )
        assertTrue(BenchmarkRunner.exportMarkdown(rows).contains("Parakeet 110M"))
        assertTrue(BenchmarkRunner.exportCsv(rows).contains("parakeet-tdt-110m"))
        assertTrue(BenchmarkRunner.exportJson(rows).contains("\"providerUsed\": \"cpu\""))
    }

    @Test
    fun testUnifiedTranscriberProcessesPlatformPcmStream() = runTest {
        val parakeet = FakeEngine("Parakeet", isMonotonic = true, output = "streamed pcm ok")
        val whisper = FakeEngine("Whisper", isMonotonic = false, output = "whisper")

        val transcriber = UnifiedTranscriber(
            config = TranscriptionConfig(enableVAD = false),
            parakeetEngine = parakeet,
            whisperEngine = whisper
        )
        val result = transcriber.transcribeAudioStream(
            fileName = "sample.mp3",
            language = "en"
        ) { emitChunk ->
            emitChunk(FloatArray(16000) { 0.1f }, 1.0f)
        }
        assertTrue(result is TranscriptionResult.Success)
        assertTrue(result.fullText.contains("streamed pcm ok"))
    }
}
