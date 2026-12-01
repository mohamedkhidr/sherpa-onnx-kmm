package com.khidrew.transcription.state

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.khidrew.transcription.platform.AudioDecoder
import com.khidrew.transcription.platform.ModelDownloadStatus
import com.khidrew.transcription.platform.PlatformDownloader
import com.khidrew.transcription.platform.PlatformModelStorage
import com.khidrew.transcription.platform.createPlatformAudioDecoder
import com.khidrew.transcription.platform.createPlatformDownloader
import com.khidrew.transcription.platform.createPlatformModelStorage
import com.khidrew.transcription.platform.createPlatformSpeakerProfileStore
import com.khidrew.transcription.platform.downloadAndProvisionModelFlow
import com.khidrew.transcription.ui.ThemeMode
import transcription.RealtimeDictationSession
import transcription.UnifiedTranscriber
import transcription.audio.AudioResampler
import transcription.audio.RealtimeAudioRecorder
import transcription.benchmark.BenchmarkRunner
import transcription.benchmark.BenchmarkScenario
import transcription.engine.AsrEngine
import transcription.engine.HardwareVerificationReport
import transcription.engine.LazyPlatformAsrEngine
import transcription.engine.PlatformEngineFactory
import transcription.engine.PlatformHardware
import transcription.engine.PlatformHardwareCapabilities
import transcription.engine.SpeakerIdentifier
import transcription.manager.AsrModelInfo
import transcription.manager.DefaultModelsCatalog
import transcription.manager.ModelEngineType
import transcription.manager.ModelManager
import transcription.manager.SpeakerProfileStore
import transcription.model.BenchmarkRunResult
import transcription.model.DiarizedSegment
import transcription.model.HardwareAccelerator
import transcription.model.HardwareExecutionInfo
import transcription.model.LanguageDetectionResult
import transcription.model.RealtimeStrategyType
import transcription.model.SpeakerIdentificationResult
import transcription.model.SpeakerProfile
import transcription.model.SpeechEnhancementResult
import transcription.model.TranscriptLine
import transcription.model.TranscriptionConfig
import transcription.model.TranscriptionEngineType
import transcription.model.TranscriptionResult
import kotlin.math.PI
import kotlin.math.roundToInt
import kotlin.math.sin

enum class SampleTab(val label: String) {
    MEDIA_FILE("Media File"),
    REALTIME("Realtime"),
    DIARIZATION("Diarize"),
    SPEAKER_ID("Speaker ID"),
    BENCHMARK("Bench & HW"),
    MODELS("Models")
}

data class SampleUiState(
    val activeTab: SampleTab = SampleTab.MEDIA_FILE,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val hardwareCaps: PlatformHardwareCapabilities = PlatformHardware.detectCapabilities(),
    val selectedAccelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
    val numThreads: Int = 2.coerceAtMost(PlatformHardware.detectCapabilities().cpuCores),
    val activeHardwareInfo: HardwareExecutionInfo = PlatformHardware.resolveExecutionInfo(HardwareAccelerator.AUTO, 2),
    val hardwareVerificationReport: HardwareVerificationReport? = null,
    val isVerifyingHardware: Boolean = false,
    val isInferenceRunning: Boolean = false,
    val activeTaskLabel: String = "Idle",

    // Engine & Language Settings
    val engineMode: TranscriptionEngineType = TranscriptionEngineType.AUTO_ROUTER,
    val selectedParakeetId: String = DefaultModelsCatalog.PARAKEET_TDT_110M.id,
    val selectedWhisperId: String = DefaultModelsCatalog.WHISPER_TINY.id,
    val selectedSpecificId: String = DefaultModelsCatalog.SENSE_VOICE_CANTONESE.id,
    val selectedLanguage: String = "auto",
    val enableVad: Boolean = true,
    val vadThreshold: Float = 0.5f,
    val enableEnhancement: Boolean = false,
    val enableDiarizationInFile: Boolean = false,
    val realtimeStrategy: RealtimeStrategyType = RealtimeStrategyType.VAD_REDECODING,

    // Models
    val models: List<AsrModelInfo> = DefaultModelsCatalog.ALL_MODELS,
    val modelStatuses: Map<String, ModelDownloadStatus> = emptyMap(),
    val modelRootPath: String = "",
    val modelActionMessage: String = "",

    // Media File Transcription
    val selectedMediaPath: String? = null,
    val selectedMediaName: String? = null,
    val fileProgressPercent: Int = 0,
    val fileStatusText: String = "Select a media file (WAV, MP3, M4A, MP4, MKV, OGG, FLAC...)",
    val fileLines: List<TranscriptLine> = emptyList(),
    val fileFullText: String = "",
    val fileDetectedLanguage: LanguageDetectionResult? = null,
    val fileEngineUsed: String = "",
    val fileAudioDurationSec: Float = 0f,
    val fileProcessingMs: Long = 0L,
    val fileRtf: Float = 0f,
    val fileEnhancementMs: Long = 0L,
    val enhancementPreview: SpeechEnhancementResult? = null,

    // Realtime Transcription
    val isRecordingRealtime: Boolean = false,
    val realtimeMicLevelDb: Float = -60f,
    val realtimeSpeechActive: Boolean = false,
    val realtimeConfirmedText: String = "",
    val realtimeInProgressText: String = "",
    val realtimeDetectedLang: String? = null,
    val realtimeLastDecodeMs: Long = 0L,
    val realtimeDebugInfo: String = "Ready",

    // Diarization
    val diarizationFilePath: String? = null,
    val diarizationFileName: String? = null,
    val diarizationNumSpeakers: Int = -1,
    val diarizationThreshold: Float = 0.5f,
    val diarizationProgress: Float = 0f,
    val diarizationRunWithAsr: Boolean = true,
    val diarizationSegments: List<DiarizedSegment> = emptyList(),
    val diarizationDurationSec: Float = 0f,
    val diarizationElapsedMs: Long = 0L,
    val diarizationStatus: String = "Pick an audio/video file to diarize speakers",

    // Speaker Identification
    val speakerNameInput: String = "",
    val isRecordingSpeakerSample: Boolean = false,
    val enrolledSampleCountPending: Int = 0,
    val enrolledProfiles: List<SpeakerProfile> = emptyList(),
    val speakerIdThreshold: Float = 0.5f,
    val speakerIdResult: SpeakerIdentificationResult? = null,
    val isRecordingVerify: Boolean = false,
    val speakerIdStatus: String = "Enroll a speaker using Mic or File, then Identify",

    // Benchmark Lab
    val benchmarkFilePath: String? = null,
    val benchmarkFileName: String? = null,
    val benchmarkSelectedModelIds: Set<String> = setOf(
        DefaultModelsCatalog.PARAKEET_TDT_110M.id,
        DefaultModelsCatalog.WHISPER_TINY.id,
        DefaultModelsCatalog.SENSE_VOICE_CANTONESE.id
    ),
    val benchmarkAccelerators: Set<HardwareAccelerator> = defaultBenchmarkAccelerators(),
    val benchmarkCompareVad: Boolean = false,
    val benchmarkCompareEnhancement: Boolean = false,
    val benchmarkProgressText: String = "",
    val benchmarkRunning: Boolean = false,
    val benchmarkResults: List<BenchmarkRunResult> = emptyList(),
    val benchmarkExportMessage: String = ""
)

private fun defaultBenchmarkAccelerators(): Set<HardwareAccelerator> = buildSet {
    add(HardwareAccelerator.CPU)
    val caps = PlatformHardware.detectCapabilities()
    if (caps.gpuAvailable) add(HardwareAccelerator.GPU)
    if (caps.npuAvailable) add(HardwareAccelerator.NPU)
    if (size == 1) add(HardwareAccelerator.GPU)
}

private data class PreparedAsrEngines(
    val parakeetEn: LazyPlatformAsrEngine,
    val parakeetEuro: LazyPlatformAsrEngine?,
    val whisper: LazyPlatformAsrEngine,
    val specific: LazyPlatformAsrEngine,
    val languageSpecificResolver: (String) -> AsrEngine?,
    val releaseAll: suspend () -> Unit
)

class SherpaSampleController(
    val storageProvider: PlatformModelStorage = createPlatformModelStorage(),
    private val downloader: PlatformDownloader = createPlatformDownloader(storageProvider),
    private val audioDecoder: AudioDecoder = createPlatformAudioDecoder(),
    private val profileStore: SpeakerProfileStore = createPlatformSpeakerProfileStore(storageProvider)
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val modelManager = ModelManager(storageProvider)
    private val recorder = RealtimeAudioRecorder()
    private val benchmarkRunner = BenchmarkRunner(modelManager)

    private val _state = MutableStateFlow(SampleUiState())
    val state: StateFlow<SampleUiState> = _state.asStateFlow()

    private val downloadJobs = mutableMapOf<String, Job>()
    private var fileJob: Job? = null
    private var realtimeSession: RealtimeDictationSession? = null
    private var speakerIdentifierCache: SpeakerIdentifier? = null
    private val pendingSpeakerSamples = mutableListOf<FloatArray>()
    private val pendingSpeakerVerifyChunks = mutableListOf<FloatArray>()

    init {
        refreshModels()
        loadSavedSpeakers()
        _state.update {
            it.copy(
                modelRootPath = storageProvider.getModelsRootDirectory(),
                activeHardwareInfo = PlatformHardware.resolveExecutionInfo(it.selectedAccelerator, it.numThreads)
            )
        }
    }

    fun selectTab(tab: SampleTab) {
        _state.update { it.copy(activeTab = tab) }
    }

    fun setThemeMode(mode: ThemeMode) {
        _state.update { it.copy(themeMode = mode) }
    }

    fun cycleThemeMode() {
        _state.update {
            val entries = ThemeMode.entries
            val next = entries[(entries.indexOf(it.themeMode) + 1) % entries.size]
            it.copy(themeMode = next)
        }
    }

    fun verifyHardwareAcceleration() {
        val s = _state.value
        if (s.isVerifyingHardware) return
        scope.launch {
            _state.update { it.copy(isVerifyingHardware = true) }
            try {
                val downloadedAsr = modelManager.getAvailableModels().firstOrNull {
                    (it.engineType == ModelEngineType.PARAKEET ||
                        it.engineType == ModelEngineType.WHISPER ||
                        it.engineType == ModelEngineType.SENSE_VOICE) &&
                        modelManager.isModelPresent(it)
                }
                val report = withContext(Dispatchers.Default) {
                    PlatformHardware.verifyHardwareAcceleration(downloadedAsr, storageProvider)
                }
                _state.update { it.copy(hardwareVerificationReport = report) }
            } finally {
                _state.update { it.copy(isVerifyingHardware = false) }
            }
        }
    }

    fun setAccelerator(acc: HardwareAccelerator) {
        _state.update {
            it.copy(
                selectedAccelerator = acc,
                activeHardwareInfo = PlatformHardware.resolveExecutionInfo(acc, it.numThreads)
            )
        }
    }

    fun setNumThreads(threads: Int) {
        val clamped = threads.coerceIn(1, _state.value.hardwareCaps.cpuCores)
        _state.update {
            it.copy(
                numThreads = clamped,
                activeHardwareInfo = PlatformHardware.resolveExecutionInfo(it.selectedAccelerator, clamped)
            )
        }
    }

    fun setEngineMode(mode: TranscriptionEngineType) = _state.update { it.copy(engineMode = mode) }
    fun setSelectedParakeet(id: String) = _state.update { it.copy(selectedParakeetId = id) }
    fun setSelectedWhisper(id: String) = _state.update { it.copy(selectedWhisperId = id) }
    fun setSelectedSpecific(id: String) = _state.update { it.copy(selectedSpecificId = id) }
    fun setSelectedLanguage(lang: String) = _state.update { it.copy(selectedLanguage = lang) }
    fun setEnableVad(enabled: Boolean) = _state.update { it.copy(enableVad = enabled) }
    fun setVadThreshold(th: Float) = _state.update { it.copy(vadThreshold = th) }
    fun setEnableEnhancement(enabled: Boolean) = _state.update { it.copy(enableEnhancement = enabled) }
    fun setEnableDiarizationInFile(enabled: Boolean) = _state.update { it.copy(enableDiarizationInFile = enabled) }
    fun setRealtimeStrategy(strategy: RealtimeStrategyType) = _state.update { it.copy(realtimeStrategy = strategy) }

    fun refreshModels() {
        val statuses = modelManager.getAvailableModels().associate { m ->
            val status = if (modelManager.isModelPresent(m)) {
                ModelDownloadStatus.Downloaded(modelManager.getModelDirectoryPath(m))
            } else {
                ModelDownloadStatus.NotDownloaded
            }
            m.id to status
        }
        val downloadedAsrIds = modelManager.getAvailableModels()
            .filter {
                (it.engineType == ModelEngineType.PARAKEET ||
                    it.engineType == ModelEngineType.WHISPER ||
                    it.engineType == ModelEngineType.SENSE_VOICE) &&
                    statuses[it.id] is ModelDownloadStatus.Downloaded
            }
            .map { it.id }
            .toSet()
        _state.update { s ->
            val currentHasDownloaded = s.benchmarkSelectedModelIds.any { it in downloadedAsrIds }
            s.copy(
                modelStatuses = statuses,
                benchmarkSelectedModelIds = if (!currentHasDownloaded && downloadedAsrIds.isNotEmpty()) {
                    downloadedAsrIds
                } else {
                    s.benchmarkSelectedModelIds
                }
            )
        }
    }

    fun resolveAutoBestFitPreview(language: String = _state.value.selectedLanguage): AsrModelInfo? {
        if (language == "auto") return null
        val s = _state.value
        return modelManager.resolveBestFitModel(
            language = language,
            preferredParakeetId = s.selectedParakeetId,
            preferredWhisperId = s.selectedWhisperId,
            preferredSpecificId = s.selectedSpecificId
        )
    }

    private fun prepareAsrEngines(s: SampleUiState): PreparedAsrEngines {
        val isAuto = s.engineMode == TranscriptionEngineType.AUTO_ROUTER
        val parakeetModel = if (isAuto) {
            val selected = modelManager.getModelById(s.selectedParakeetId)
            if (selected != null && modelManager.isModelPresent(selected) && selected.supportsLanguage("en")) {
                selected
            } else {
                modelManager.resolveBestFitModel("en", s.selectedParakeetId, s.selectedWhisperId, s.selectedSpecificId)
                    .takeIf { it.engineType == ModelEngineType.PARAKEET }
                    ?: selected
                    ?: DefaultModelsCatalog.PARAKEET_TDT_110M
            }
        } else {
            modelManager.getModelById(s.selectedParakeetId) ?: DefaultModelsCatalog.PARAKEET_TDT_110M
        }

        val euroModel = DefaultModelsCatalog.PARAKEET_TDT_0_6B_V3_EURO
        val parakeetEuroEngine = if (modelManager.isModelPresent(euroModel) && euroModel.id != parakeetModel.id) {
            LazyPlatformAsrEngine(euroModel, storageProvider, s.selectedAccelerator, s.numThreads)
        } else null

        val whisperModel = if (isAuto) {
            val selected = modelManager.getModelById(s.selectedWhisperId)
            if (selected != null && modelManager.isModelPresent(selected)) {
                selected
            } else {
                modelManager.resolveBestFitModel("ar", s.selectedParakeetId, s.selectedWhisperId, s.selectedSpecificId)
                    .takeIf { it.engineType == ModelEngineType.WHISPER }
                    ?: selected
                    ?: DefaultModelsCatalog.WHISPER_TINY
            }
        } else {
            modelManager.getModelById(s.selectedWhisperId) ?: DefaultModelsCatalog.WHISPER_TINY
        }

        val specificModel = modelManager.getModelById(s.selectedSpecificId) ?: DefaultModelsCatalog.SENSE_VOICE_CANTONESE

        val parakeetEngine = LazyPlatformAsrEngine(parakeetModel, storageProvider, s.selectedAccelerator, s.numThreads)
        val whisperEngine = LazyPlatformAsrEngine(whisperModel, storageProvider, s.selectedAccelerator, s.numThreads)
        val specificEngine = LazyPlatformAsrEngine(specificModel, storageProvider, s.selectedAccelerator, s.numThreads)

        val dynamicSpecificEngines = mutableMapOf<String, LazyPlatformAsrEngine>()
        val specificResolver: (String) -> AsrEngine? = { normalizedLang ->
            val match = modelManager.findLanguageSpecificModel(
                language = normalizedLang,
                preferredSpecificId = s.selectedSpecificId,
                requireDownloaded = true
            )
            when {
                match == null -> null
                match.id == specificModel.id -> specificEngine
                else -> dynamicSpecificEngines.getOrPut(match.id) {
                    LazyPlatformAsrEngine(match, storageProvider, s.selectedAccelerator, s.numThreads)
                }
            }
        }

        return PreparedAsrEngines(
            parakeetEn = parakeetEngine,
            parakeetEuro = parakeetEuroEngine,
            whisper = whisperEngine,
            specific = specificEngine,
            languageSpecificResolver = specificResolver,
            releaseAll = {
                parakeetEngine.release()
                parakeetEuroEngine?.release()
                whisperEngine.release()
                specificEngine.release()
                dynamicSpecificEngines.values.forEach { it.release() }
            }
        )
    }

    fun downloadModel(model: AsrModelInfo) {
        if (downloadJobs[model.id]?.isActive == true) return
        downloadJobs[model.id] = scope.launch {
            downloadAndProvisionModelFlow(
                model = model,
                downloader = downloader,
                storage = storageProvider,
                modelManager = modelManager
            ).collect { status ->
                _state.update { s ->
                    s.copy(
                        modelStatuses = s.modelStatuses + (model.id to status),
                        modelActionMessage = when (status) {
                            is ModelDownloadStatus.Downloaded -> "Ready: ${model.name}"
                            is ModelDownloadStatus.Error -> "Download error (${model.name}): ${status.message}"
                            else -> s.modelActionMessage
                        }
                    )
                }
            }
        }
    }

    fun cancelDownload(model: AsrModelInfo) {
        downloadJobs[model.id]?.cancel()
        scope.launch { downloader.cancelDownload() }
        refreshModels()
    }

    fun deleteModel(model: AsrModelInfo) {
        modelManager.deleteModel(model)
        refreshModels()
        _state.update { it.copy(modelActionMessage = "Deleted ${model.name}") }
    }

    fun importLocalModel(model: AsrModelInfo, dirPath: String) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                modelManager.importLocalModelFolder(model, dirPath)
            }
            refreshModels()
            _state.update {
                it.copy(
                    modelActionMessage = if (ok && modelManager.isModelDownloaded(model)) {
                        "Imported ${model.name} from $dirPath"
                    } else {
                        "Imported folder, but expected files ${model.expectedFiles} were not all found in $dirPath"
                    }
                )
            }
        }
    }

    // ==================== MEDIA FILE TRANSCRIPTION ====================

    fun setMediaFile(path: String, name: String) {
        _state.update {
            it.copy(
                selectedMediaPath = path,
                selectedMediaName = name,
                fileStatusText = "Ready: $name",
                fileLines = emptyList(),
                fileFullText = "",
                enhancementPreview = null
            )
        }
    }

    fun generateSampleAudioFile(target: SampleTab = SampleTab.MEDIA_FILE) {
        scope.launch {
            val path = withContext(Dispatchers.IO) {
                val sampleRate = 16000
                val totalSamples = sampleRate * 6
                val samples = FloatArray(totalSamples) { idx ->
                    val t = idx / sampleRate.toFloat()
                    // Two voiced bursts (0.3-2.3s, 3.0-5.2s) with slight noise
                    val voiced = (t in 0.3f..2.3f) || (t in 3.0f..5.2f)
                    if (voiced) {
                        val f0 = if (t < 2.5f) 165.0 else 220.0
                        (0.22 * sin(2.0 * PI * f0 * t) + 0.12 * sin(2.0 * PI * f0 * 2.1 * t)).toFloat()
                    } else {
                        0.004f * sin(2.0 * PI * 60.0 * t).toFloat()
                    }
                }
                val wavBytes = AudioResampler.encodePcmToWav(samples, sampleRate)
                storageProvider.writeBytesToModelRoot("sample_speech_test.wav", wavBytes)
            }
            when (target) {
                SampleTab.DIARIZATION -> setDiarizationFile(path, "sample_speech_test.wav")
                SampleTab.BENCHMARK -> setBenchmarkFile(path, "sample_speech_test.wav")
                else -> setMediaFile(path, "sample_speech_test.wav")
            }
        }
    }

    fun transcribeSelectedMediaFile() {
        val s = _state.value
        val filePath = s.selectedMediaPath ?: return
        fileJob?.cancel()
        fileJob = scope.launch {
            _state.update {
                it.copy(
                    isInferenceRunning = true,
                    activeTaskLabel = "Transcribing ${s.selectedMediaName}",
                    fileProgressPercent = 0,
                    fileStatusText = "Initializing engines...",
                    fileLines = emptyList(),
                    fileFullText = ""
                )
            }

            val resourcesToRelease = mutableListOf<() -> Unit>()
            var engines: PreparedAsrEngines? = null
            try {
                engines = prepareAsrEngines(s)
                val parakeetEngine = engines.parakeetEn
                val whisperEngine = engines.whisper
                val senseVoiceEngine = engines.specific

                val vad = if (s.enableVad && modelManager.isModelDownloaded(DefaultModelsCatalog.SILERO_VAD)) {
                    PlatformEngineFactory.createVad(
                        DefaultModelsCatalog.SILERO_VAD,
                        storageProvider,
                        HardwareAccelerator.CPU,
                        threshold = s.vadThreshold
                    ).also { v -> resourcesToRelease.add { v.release() } }
                } else null

                val slid = if (s.selectedLanguage == "auto" && modelManager.isModelDownloaded(DefaultModelsCatalog.WHISPER_SLID_TINY)) {
                    PlatformEngineFactory.createLanguageIdentifier(
                        DefaultModelsCatalog.WHISPER_SLID_TINY,
                        storageProvider,
                        s.selectedAccelerator,
                        numThreads = 1
                    ).also { sl -> resourcesToRelease.add { sl.release() } }
                } else null

                val enhancer = if (s.enableEnhancement && modelManager.isModelDownloaded(DefaultModelsCatalog.GTCRN_SPEECH_ENHANCER)) {
                    PlatformEngineFactory.createSpeechEnhancer(
                        DefaultModelsCatalog.GTCRN_SPEECH_ENHANCER,
                        storageProvider,
                        s.selectedAccelerator,
                        numThreads = 1
                    ).also { e -> resourcesToRelease.add { e.release() } }
                } else null

                val diarizer = if (
                    s.enableDiarizationInFile &&
                    modelManager.isModelDownloaded(DefaultModelsCatalog.PYANNOTE_SEGMENTATION_3) &&
                    modelManager.isModelDownloaded(DefaultModelsCatalog.SPEAKER_3DSPEAKER_ERES2NET)
                ) {
                    PlatformEngineFactory.createSpeakerDiarizer(
                        DefaultModelsCatalog.PYANNOTE_SEGMENTATION_3,
                        DefaultModelsCatalog.SPEAKER_3DSPEAKER_ERES2NET,
                        storageProvider,
                        s.selectedAccelerator,
                        numThreads = s.numThreads,
                        numClusters = s.diarizationNumSpeakers,
                        threshold = s.diarizationThreshold
                    ).also { d -> resourcesToRelease.add { d.release() } }
                } else null

                val cfg = TranscriptionConfig(
                    engineType = s.engineMode,
                    hardwareAccelerator = s.selectedAccelerator,
                    numThreads = s.numThreads,
                    language = s.selectedLanguage,
                    autoDetectLanguage = s.selectedLanguage == "auto",
                    enableVAD = s.enableVad && vad != null,
                    vadThreshold = s.vadThreshold,
                    enableSpeechEnhancement = s.enableEnhancement && enhancer != null,
                    enableDiarization = s.enableDiarizationInFile && diarizer != null,
                    diarizationNumSpeakers = s.diarizationNumSpeakers,
                    diarizationThreshold = s.diarizationThreshold
                )

                val transcriber = UnifiedTranscriber(
                    config = cfg,
                    parakeetEngine = parakeetEngine,
                    whisperEngine = whisperEngine,
                    senseVoiceEngine = senseVoiceEngine,
                    languageIdentifier = slid,
                    vad = vad,
                    speechEnhancer = enhancer,
                    speakerDiarizer = diarizer,
                    speakerIdentifier = getOrCreateSpeakerIdentifier(),
                    modelManager = modelManager,
                    parakeetEuroEngine = engines.parakeetEuro,
                    languageSpecificResolver = engines.languageSpecificResolver
                )

                val fileName = filePath.substringAfterLast('/').substringAfterLast('\\')
                val liveLines = mutableListOf<TranscriptLine>()
                val res = transcriber.transcribeAudioStream(
                    fileName = fileName,
                    language = s.selectedLanguage.takeIf { it != "auto" },
                    onProgress = { pct, line ->
                        _state.update {
                            it.copy(
                                fileProgressPercent = pct,
                                fileStatusText = if (line.isNotBlank()) "Decoding ($pct%): $line" else "Processing ($pct%)..."
                            )
                        }
                    },
                    onSegment = { seg, pct ->
                        liveLines.add(
                            TranscriptLine(
                                index = liveLines.size + 1,
                                startTimeSec = seg.startMs / 1000f,
                                endTimeSec = seg.endMs / 1000f,
                                text = seg.text,
                                speaker = seg.speaker
                            )
                        )
                        _state.update {
                            it.copy(
                                fileLines = liveLines.toList(),
                                fileProgressPercent = pct
                            )
                        }
                    },
                    streamAudio = { emitChunk ->
                        audioDecoder.decodeStreaming(filePath, cfg.sampleRate, emitChunk)
                    }
                )

                when (res) {
                    is TranscriptionResult.Success -> {
                        val langResult = res.detectedLanguage?.let { code ->
                            LanguageDetectionResult(
                                languageCode = code,
                                displayName = code,
                                latencyMs = 0L,
                                hardwareInfo = res.hardwareInfo
                            )
                        }
                        _state.update {
                            it.copy(
                                fileLines = res.lines,
                                fileFullText = res.fullText,
                                fileDetectedLanguage = langResult,
                                fileEngineUsed = res.engineUsed,
                                fileAudioDurationSec = res.audioDurationSec,
                                fileProcessingMs = res.processingTimeMs,
                                fileRtf = res.rtf,
                                fileEnhancementMs = res.enhancementTimeMs,
                                activeHardwareInfo = res.hardwareInfo ?: it.activeHardwareInfo,
                                fileProgressPercent = 100,
                                fileStatusText = "Done (${res.lines.size} segments, ${res.processingTimeMs}ms)"
                            )
                        }
                    }
                    is TranscriptionResult.Error -> {
                        _state.update {
                            it.copy(fileStatusText = "Error: ${res.message}")
                        }
                    }
                    else -> {}
                }

                parakeetEngine.release()
                whisperEngine.release()
                senseVoiceEngine.release()
            } catch (e: Exception) {
                _state.update { it.copy(fileStatusText = "Failed: ${e.message}") }
            } finally {
                runCatching { engines?.releaseAll?.invoke() }
                resourcesToRelease.forEach { runCatching { it() } }
                _state.update { it.copy(isInferenceRunning = false, activeTaskLabel = "Idle") }
            }
        }
    }

    fun detectLanguageOnSelectedFile() {
        val s = _state.value
        val filePath = s.selectedMediaPath ?: return
        scope.launch {
            if (!modelManager.isModelDownloaded(DefaultModelsCatalog.WHISPER_SLID_TINY)) {
                _state.update { it.copy(fileStatusText = "Download 'Whisper SLID Tiny' in Models tab first.") }
                return@launch
            }
            _state.update {
                it.copy(
                    isInferenceRunning = true,
                    activeTaskLabel = "Detecting Spoken Language",
                    fileStatusText = "Decoding audio for SLID..."
                )
            }
            try {
                val samples = audioDecoder.decodeToFloatArray(filePath, 16000)
                val slice = samples.copyOfRange(0, minOf(samples.size, 16000 * 10))
                val slid = PlatformEngineFactory.createLanguageIdentifier(
                    DefaultModelsCatalog.WHISPER_SLID_TINY,
                    storageProvider,
                    s.selectedAccelerator,
                    s.numThreads
                )
                try {
                    val result = slid.identifyLanguageDetailed(slice, 16000)
                    _state.update {
                        it.copy(
                            fileDetectedLanguage = result,
                            activeHardwareInfo = result?.hardwareInfo ?: it.activeHardwareInfo,
                            fileStatusText = if (result != null) {
                                "Detected Language: ${result.displayName} (${result.languageCode}) in ${result.latencyMs}ms"
                            } else {
                                "Could not identify spoken language"
                            }
                        )
                    }
                } finally {
                    slid.release()
                }
            } catch (e: Exception) {
                _state.update { it.copy(fileStatusText = "SLID error: ${e.message}") }
            } finally {
                _state.update { it.copy(isInferenceRunning = false, activeTaskLabel = "Idle") }
            }
        }
    }

    fun runSpeechEnhancementPreview() {
        val s = _state.value
        val filePath = s.selectedMediaPath ?: return
        scope.launch {
            if (!modelManager.isModelDownloaded(DefaultModelsCatalog.GTCRN_SPEECH_ENHANCER)) {
                _state.update { it.copy(fileStatusText = "Download 'GTCRN Speech Enhancer' in Models tab first.") }
                return@launch
            }
            _state.update {
                it.copy(
                    isInferenceRunning = true,
                    activeTaskLabel = "Enhancing Audio (GTCRN)",
                    fileStatusText = "Running GTCRN speech denoiser..."
                )
            }
            try {
                val samples = audioDecoder.decodeToFloatArray(filePath, 16000)
                val enhancer = PlatformEngineFactory.createSpeechEnhancer(
                    DefaultModelsCatalog.GTCRN_SPEECH_ENHANCER,
                    storageProvider,
                    s.selectedAccelerator,
                    s.numThreads
                )
                try {
                    val res = enhancer.enhance(samples, 16000)
                    val outPath = withContext(Dispatchers.IO) {
                        storageProvider.writeBytesToModelRoot(
                            "enhanced_preview.wav",
                            AudioResampler.encodePcmToWav(res.enhancedSamples, res.sampleRate)
                        )
                    }
                    _state.update {
                        it.copy(
                            enhancementPreview = res,
                            activeHardwareInfo = res.hardwareInfo ?: it.activeHardwareInfo,
                            fileStatusText = "Enhanced in ${res.processingTimeMs}ms • saved $outPath"
                        )
                    }
                } finally {
                    enhancer.release()
                }
            } catch (e: Exception) {
                _state.update { it.copy(fileStatusText = "Enhancement error: ${e.message}") }
            } finally {
                _state.update { it.copy(isInferenceRunning = false, activeTaskLabel = "Idle") }
            }
        }
    }

    // ==================== REALTIME TRANSCRIPTION ====================

    fun toggleRealtimeRecording() {
        if (_state.value.isRecordingRealtime) {
            stopRealtimeRecording()
        } else {
            startRealtimeRecording()
        }
    }

    private fun startRealtimeRecording() {
        val s = _state.value
        if (!recorder.hasPermission()) {
            _state.update { it.copy(realtimeDebugInfo = "Microphone permission not granted.") }
            return
        }

        scope.launch {
            _state.update {
                it.copy(
                    isRecordingRealtime = true,
                    isInferenceRunning = true,
                    activeTaskLabel = "Realtime Mic (${s.realtimeStrategy.shortName})",
                    realtimeConfirmedText = "",
                    realtimeInProgressText = "",
                    realtimeDetectedLang = null,
                    realtimeDebugInfo = "Initializing models..."
                )
            }

            try {
                val engines = prepareAsrEngines(s)
                val parakeetEngine = engines.parakeetEn
                val whisperEngine = engines.whisper
                val senseVoiceEngine = engines.specific

                val streamingEngine = if (
                    s.realtimeStrategy == RealtimeStrategyType.NATIVE_STREAMING &&
                    modelManager.isModelDownloaded(DefaultModelsCatalog.STREAMING_ZIPFORMER_EN)
                ) {
                    PlatformEngineFactory.createStreamingAsrEngine(
                        DefaultModelsCatalog.STREAMING_ZIPFORMER_EN,
                        storageProvider,
                        s.selectedAccelerator,
                        s.numThreads
                    )
                } else null

                val vad = if (s.enableVad && modelManager.isModelDownloaded(DefaultModelsCatalog.SILERO_VAD)) {
                    PlatformEngineFactory.createVad(
                        DefaultModelsCatalog.SILERO_VAD,
                        storageProvider,
                        HardwareAccelerator.CPU,
                        threshold = s.vadThreshold
                    )
                } else null

                val slid = if (s.selectedLanguage == "auto" && modelManager.isModelDownloaded(DefaultModelsCatalog.WHISPER_SLID_TINY)) {
                    PlatformEngineFactory.createLanguageIdentifier(
                        DefaultModelsCatalog.WHISPER_SLID_TINY,
                        storageProvider,
                        s.selectedAccelerator,
                        numThreads = 1
                    )
                } else null

                val enhancer = if (s.enableEnhancement && modelManager.isModelDownloaded(DefaultModelsCatalog.GTCRN_SPEECH_ENHANCER)) {
                    PlatformEngineFactory.createSpeechEnhancer(
                        DefaultModelsCatalog.GTCRN_SPEECH_ENHANCER,
                        storageProvider,
                        s.selectedAccelerator,
                        numThreads = 1
                    )
                } else null

                val cfg = TranscriptionConfig(
                    engineType = s.engineMode,
                    hardwareAccelerator = s.selectedAccelerator,
                    numThreads = s.numThreads,
                    language = s.selectedLanguage,
                    autoDetectLanguage = s.selectedLanguage == "auto",
                    enableVAD = s.enableVad && vad != null,
                    vadThreshold = s.vadThreshold,
                    enableSpeechEnhancement = s.enableEnhancement && enhancer != null,
                    realtimeStrategy = s.realtimeStrategy
                )

                val transcriber = UnifiedTranscriber(
                    config = cfg,
                    parakeetEngine = parakeetEngine,
                    whisperEngine = whisperEngine,
                    senseVoiceEngine = senseVoiceEngine,
                    streamingEngine = streamingEngine,
                    languageIdentifier = slid,
                    vad = vad,
                    speechEnhancer = enhancer,
                    parakeetEuroEngine = engines.parakeetEuro,
                    languageSpecificResolver = engines.languageSpecificResolver
                )

                val session = transcriber.createDictationSession(s.realtimeStrategy)
                realtimeSession = session

                recorder.start(
                    sampleRate = 16000,
                    chunkDurationMs = 100,
                    onSamples = { chunk ->
                        val rms = AudioResampler.computeRmsDb(chunk)
                        _state.update { it.copy(realtimeMicLevelDb = rms) }
                        scope.launch {
                            runCatching {
                                session.feedAudio(chunk) { interim ->
                                    _state.update {
                                        it.copy(
                                            realtimeConfirmedText = interim.confirmedText,
                                            realtimeInProgressText = interim.inProgressText,
                                            realtimeDetectedLang = interim.detectedLanguage ?: it.realtimeDetectedLang,
                                            realtimeSpeechActive = interim.isSpeechActive,
                                            realtimeLastDecodeMs = interim.lastDecodeMs,
                                            realtimeDebugInfo = interim.debugInfo,
                                            activeHardwareInfo = interim.hardwareInfo ?: it.activeHardwareInfo
                                        )
                                    }
                                }
                            }.onFailure { err ->
                                _state.update { it.copy(realtimeDebugInfo = "Error: ${err.message}") }
                            }
                        }
                    },
                    onError = { err ->
                        _state.update {
                            it.copy(
                                isRecordingRealtime = false,
                                isInferenceRunning = false,
                                activeTaskLabel = "Idle",
                                realtimeDebugInfo = err
                            )
                        }
                    }
                )
            } catch (e: Exception) {
                _state.update {
                    it.copy(
                        isRecordingRealtime = false,
                        isInferenceRunning = false,
                        activeTaskLabel = "Idle",
                        realtimeDebugInfo = "Failed: ${e.message}"
                    )
                }
            }
        }
    }

    private fun stopRealtimeRecording() {
        recorder.stop()
        val session = realtimeSession
        realtimeSession = null
        scope.launch {
            val finalText = runCatching { session?.finish() ?: "" }.getOrDefault("")
            _state.update {
                it.copy(
                    isRecordingRealtime = false,
                    isInferenceRunning = false,
                    activeTaskLabel = "Idle",
                    realtimeSpeechActive = false,
                    realtimeConfirmedText = if (finalText.isNotBlank()) finalText else it.realtimeConfirmedText,
                    realtimeInProgressText = "",
                    realtimeDebugInfo = "Stopped"
                )
            }
        }
    }

    // ==================== DIARIZATION ====================

    fun setDiarizationFile(path: String, name: String) {
        _state.update {
            it.copy(
                diarizationFilePath = path,
                diarizationFileName = name,
                diarizationSegments = emptyList(),
                diarizationStatus = "Ready: $name"
            )
        }
    }

    fun setDiarizationNumSpeakers(n: Int) = _state.update { it.copy(diarizationNumSpeakers = n) }
    fun setDiarizationThreshold(th: Float) = _state.update { it.copy(diarizationThreshold = th) }
    fun setDiarizationRunWithAsr(v: Boolean) = _state.update { it.copy(diarizationRunWithAsr = v) }

    fun runDiarization() {
        val s = _state.value
        val filePath = s.diarizationFilePath ?: return
        scope.launch {
            if (!modelManager.isModelDownloaded(DefaultModelsCatalog.PYANNOTE_SEGMENTATION_3) ||
                !modelManager.isModelDownloaded(DefaultModelsCatalog.SPEAKER_3DSPEAKER_ERES2NET)
            ) {
                _state.update {
                    it.copy(diarizationStatus = "Please download Pyannote Segmentation 3.0 & 3D-Speaker Embedding in Models tab.")
                }
                return@launch
            }

            _state.update {
                it.copy(
                    isInferenceRunning = true,
                    activeTaskLabel = "Speaker Diarization",
                    diarizationProgress = 0f,
                    diarizationStatus = "Decoding audio..."
                )
            }

            try {
                val mark = kotlin.time.TimeSource.Monotonic.markNow()
                val samples = audioDecoder.decodeToFloatArray(filePath, 16000)
                val durSec = samples.size / 16000f

                val diarizer = PlatformEngineFactory.createSpeakerDiarizer(
                    DefaultModelsCatalog.PYANNOTE_SEGMENTATION_3,
                    DefaultModelsCatalog.SPEAKER_3DSPEAKER_ERES2NET,
                    storageProvider,
                    s.selectedAccelerator,
                    s.numThreads,
                    s.diarizationNumSpeakers,
                    s.diarizationThreshold
                )

                val speakerId = getOrCreateSpeakerIdentifier()

                try {
                    val rawSegments = diarizer.diarize(
                        samples = samples,
                        sampleRate = 16000,
                        numSpeakers = s.diarizationNumSpeakers,
                        threshold = s.diarizationThreshold,
                        onProgress = { pct ->
                            _state.update { it.copy(diarizationProgress = pct, diarizationStatus = "Clustering speakers ${(pct * 100).roundToInt()}%...") }
                        }
                    )

                    // Match clusters to enrolled speaker profiles if any exist
                    val clusterNames = mutableMapOf<Int, String>()
                    if (speakerId != null && speakerId.getRegisteredSpeakerNames().isNotEmpty()) {
                        for (cid in rawSegments.map { it.speakerId }.distinct()) {
                            val best = rawSegments.filter { it.speakerId == cid }.maxByOrNull { it.endSec - it.startSec }
                            if (best != null) {
                                val startIdx = (best.startSec * 16000).toInt().coerceIn(0, samples.size)
                                val endIdx = (best.endSec * 16000).toInt().coerceIn(startIdx, samples.size)
                                if (endIdx - startIdx >= 8000) {
                                    val match = speakerId.identifySpeaker(samples.copyOfRange(startIdx, endIdx), 16000, s.speakerIdThreshold)
                                    val matched = match.matchedName
                                    if (match.isMatch && matched != null) {
                                        clusterNames[cid] = matched
                                    }
                                }
                            }
                        }
                    }

                    // Optional ASR text for each diarized segment
                    val asrEngine = if (s.diarizationRunWithAsr) {
                        val preferred = when (s.engineMode) {
                            TranscriptionEngineType.WHISPER_ONNX -> modelManager.getModelById(s.selectedWhisperId)
                            TranscriptionEngineType.SENSE_VOICE_ONNX -> modelManager.getModelById(s.selectedSpecificId)
                            TranscriptionEngineType.AUTO_ROUTER -> modelManager.resolveBestFitModel(
                                language = s.selectedLanguage.takeIf { it != "auto" } ?: "en",
                                preferredParakeetId = s.selectedParakeetId,
                                preferredWhisperId = s.selectedWhisperId,
                                preferredSpecificId = s.selectedSpecificId
                            )
                            else -> modelManager.getModelById(s.selectedParakeetId)
                        } ?: DefaultModelsCatalog.PARAKEET_TDT_110M
                        if (modelManager.isModelDownloaded(preferred)) {
                            PlatformEngineFactory.createAsrEngine(preferred, storageProvider, s.selectedAccelerator, s.numThreads)
                        } else null
                    } else null

                    val enriched = try {
                        rawSegments.map { seg ->
                            val label = clusterNames[seg.speakerId] ?: seg.speakerLabel
                            val text = if (asrEngine != null) {
                                val sIdx = (seg.startSec * 16000).toInt().coerceIn(0, samples.size)
                                val eIdx = (seg.endSec * 16000).toInt().coerceIn(sIdx, samples.size)
                                if (eIdx - sIdx >= 1600) {
                                    asrEngine.decode(
                                        samples.copyOfRange(sIdx, eIdx),
                                        16000,
                                        language = s.selectedLanguage.takeIf { it != "auto" }
                                    ).trim()
                                } else ""
                            } else ""
                            seg.copy(speakerLabel = label, text = text)
                        }
                    } finally {
                        asrEngine?.release()
                    }

                    val elapsed = mark.elapsedNow().inWholeMilliseconds
                    _state.update {
                        it.copy(
                            diarizationSegments = enriched,
                            diarizationDurationSec = durSec,
                            diarizationElapsedMs = elapsed,
                            diarizationProgress = 1f,
                            activeHardwareInfo = diarizer.hardwareInfo ?: it.activeHardwareInfo,
                            diarizationStatus = "Found ${enriched.map { seg -> seg.speakerLabel }.distinct().size} speakers across ${enriched.size} segments (${elapsed}ms)"
                        )
                    }
                } finally {
                    diarizer.release()
                }
            } catch (e: Exception) {
                _state.update { it.copy(diarizationStatus = "Diarization failed: ${e.message}") }
            } finally {
                _state.update { it.copy(isInferenceRunning = false, activeTaskLabel = "Idle") }
            }
        }
    }

    // ==================== SPEAKER IDENTIFICATION ====================

    fun setSpeakerNameInput(name: String) = _state.update { it.copy(speakerNameInput = name) }
    fun setSpeakerIdThreshold(th: Float) = _state.update { it.copy(speakerIdThreshold = th) }

    private fun loadSavedSpeakers() {
        val saved = profileStore.loadProfiles()
        _state.update { it.copy(enrolledProfiles = saved) }
    }

    private fun getOrCreateSpeakerIdentifier(): SpeakerIdentifier? {
        speakerIdentifierCache?.let { return it }
        val model = DefaultModelsCatalog.SPEAKER_3DSPEAKER_ERES2NET
        if (!modelManager.isModelDownloaded(model)) return null
        val s = _state.value
        val engine = PlatformEngineFactory.createSpeakerIdentifier(
            model, storageProvider, s.selectedAccelerator, s.numThreads
        )
        engine.restoreProfiles(profileStore.loadProfiles())
        speakerIdentifierCache = engine
        return engine
    }

    fun toggleRecordSpeakerSample() {
        if (_state.value.isRecordingSpeakerSample) {
            recorder.stop()
            _state.update {
                it.copy(
                    isRecordingSpeakerSample = false,
                    enrolledSampleCountPending = pendingSpeakerSamples.size,
                    speakerIdStatus = "Recorded ${pendingSpeakerSamples.size} sample(s). Tap 'Enroll Speaker' to save."
                )
            }
        } else {
            if (!recorder.hasPermission()) {
                _state.update { it.copy(speakerIdStatus = "Microphone permission not granted.") }
                return
            }
            val currentRecording = mutableListOf<Float>()
            _state.update { it.copy(isRecordingSpeakerSample = true, speakerIdStatus = "Recording enrollment sample... speak clearly for 2-4s") }
            recorder.start(
                sampleRate = 16000,
                chunkDurationMs = 100,
                onSamples = { chunk ->
                    currentRecording.addAll(chunk.toList())
                },
                onError = { err ->
                    _state.update { it.copy(isRecordingSpeakerSample = false, speakerIdStatus = err) }
                }
            )
            // Capture final buffer when stopped via pending list
            scope.launch {
                while (_state.value.isRecordingSpeakerSample) {
                    kotlinx.coroutines.delay(50)
                }
                if (currentRecording.size >= 8000) {
                    pendingSpeakerSamples.add(currentRecording.toFloatArray())
                    _state.update {
                        it.copy(
                            enrolledSampleCountPending = pendingSpeakerSamples.size,
                            speakerIdStatus = "Captured ${pendingSpeakerSamples.size} sample(s). Tap 'Enroll Speaker'."
                        )
                    }
                } else {
                    _state.update { it.copy(speakerIdStatus = "Sample too short (<0.5s), please record again.") }
                }
            }
        }
    }

    fun enrollPendingSpeaker() {
        val s = _state.value
        val name = s.speakerNameInput.trim()
        if (name.isBlank() || pendingSpeakerSamples.isEmpty()) {
            _state.update { it.copy(speakerIdStatus = "Enter a speaker name and record at least 1 voice sample.") }
            return
        }
        scope.launch {
            _state.update { it.copy(isInferenceRunning = true, activeTaskLabel = "Enrolling Speaker '$name'") }
            try {
                val idEngine = getOrCreateSpeakerIdentifier()
                    ?: throw IllegalStateException("Download '3D-Speaker ERes2Net Embedding' in Models tab first.")
                val ok = idEngine.registerSpeaker(name, pendingSpeakerSamples.toList(), 16000)
                if (ok) {
                    val profiles = idEngine.getProfiles()
                    profileStore.saveProfiles(profiles)
                    pendingSpeakerSamples.clear()
                    _state.update {
                        it.copy(
                            speakerNameInput = "",
                            enrolledSampleCountPending = 0,
                            enrolledProfiles = profiles,
                            activeHardwareInfo = idEngine.hardwareInfo ?: it.activeHardwareInfo,
                            speakerIdStatus = "Enrolled '$name' successfully!"
                        )
                    }
                } else {
                    _state.update { it.copy(speakerIdStatus = "Failed to enroll '$name'.") }
                }
            } catch (e: Exception) {
                _state.update { it.copy(speakerIdStatus = "Enroll error: ${e.message}") }
            } finally {
                _state.update { it.copy(isInferenceRunning = false, activeTaskLabel = "Idle") }
            }
        }
    }

    fun enrollSpeakerFromFile(filePath: String, fileName: String) {
        val name = _state.value.speakerNameInput.trim().ifBlank { fileName.substringBeforeLast('.') }
        scope.launch {
            _state.update { it.copy(isInferenceRunning = true, activeTaskLabel = "Enrolling from $fileName") }
            try {
                val idEngine = getOrCreateSpeakerIdentifier()
                    ?: throw IllegalStateException("Download '3D-Speaker ERes2Net Embedding' in Models tab first.")
                val samples = audioDecoder.decodeToFloatArray(filePath, 16000)
                val ok = idEngine.registerSpeaker(name, listOf(samples), 16000)
                if (ok) {
                    val profiles = idEngine.getProfiles()
                    profileStore.saveProfiles(profiles)
                    _state.update {
                        it.copy(
                            speakerNameInput = "",
                            enrolledProfiles = profiles,
                            activeHardwareInfo = idEngine.hardwareInfo ?: it.activeHardwareInfo,
                            speakerIdStatus = "Enrolled '$name' from $fileName!"
                        )
                    }
                }
            } catch (e: Exception) {
                _state.update { it.copy(speakerIdStatus = "Enroll error: ${e.message}") }
            } finally {
                _state.update { it.copy(isInferenceRunning = false, activeTaskLabel = "Idle") }
            }
        }
    }

    fun toggleRecordAndIdentifySpeaker() {
        if (_state.value.isRecordingVerify) {
            recorder.stop()
            _state.update { it.copy(isRecordingVerify = false) }
            scope.launch {
                val combined = flattenChunks(pendingSpeakerVerifyChunks)
                pendingSpeakerVerifyChunks.clear()
                identifySamples(combined)
            }
        } else {
            if (!recorder.hasPermission()) {
                _state.update { it.copy(speakerIdStatus = "Microphone permission not granted.") }
                return
            }
            pendingSpeakerVerifyChunks.clear()
            _state.update { it.copy(isRecordingVerify = true, speakerIdStatus = "Listening for speaker identification...") }
            recorder.start(
                sampleRate = 16000,
                chunkDurationMs = 100,
                onSamples = { chunk -> pendingSpeakerVerifyChunks.add(chunk) },
                onError = { err -> _state.update { it.copy(isRecordingVerify = false, speakerIdStatus = err) } }
            )
        }
    }

    fun identifySpeakerFromFile(filePath: String) {
        scope.launch {
            _state.update { it.copy(isInferenceRunning = true, activeTaskLabel = "Identifying Speaker from File") }
            try {
                val samples = audioDecoder.decodeToFloatArray(filePath, 16000)
                identifySamples(samples)
            } catch (e: Exception) {
                _state.update { it.copy(speakerIdStatus = "Identify error: ${e.message}") }
            } finally {
                _state.update { it.copy(isInferenceRunning = false, activeTaskLabel = "Idle") }
            }
        }
    }

    private suspend fun identifySamples(samples: FloatArray) {
        if (samples.size < 8000) {
            _state.update { it.copy(speakerIdStatus = "Audio too short (<0.5s) to identify speaker.") }
            return
        }
        _state.update { it.copy(isInferenceRunning = true, activeTaskLabel = "Identifying Speaker") }
        try {
            val idEngine = getOrCreateSpeakerIdentifier()
                ?: throw IllegalStateException("Download '3D-Speaker ERes2Net Embedding' in Models tab first.")
            val res = idEngine.identifySpeaker(samples, 16000, _state.value.speakerIdThreshold)
            _state.update {
                it.copy(
                    speakerIdResult = res,
                    activeHardwareInfo = res.hardwareInfo ?: it.activeHardwareInfo,
                    speakerIdStatus = if (res.isMatch) {
                        "Matched: ${res.matchedName} (${res.latencyMs}ms)"
                    } else {
                        "Unknown speaker (threshold=${res.threshold}, ${res.latencyMs}ms)"
                    }
                )
            }
        } catch (e: Exception) {
            _state.update { it.copy(speakerIdStatus = "Identify error: ${e.message}") }
        } finally {
            _state.update { it.copy(isInferenceRunning = false, activeTaskLabel = "Idle") }
        }
    }

    fun removeEnrolledSpeaker(name: String) {
        val idEngine = getOrCreateSpeakerIdentifier()
        idEngine?.removeSpeaker(name)
        val remaining = idEngine?.getProfiles() ?: _state.value.enrolledProfiles.filterNot { it.name == name }
        profileStore.saveProfiles(remaining)
        _state.update { it.copy(enrolledProfiles = remaining, speakerIdStatus = "Removed '$name'") }
    }

    // ==================== BENCHMARK LAB ====================

    fun setBenchmarkFile(path: String, name: String) {
        _state.update { it.copy(benchmarkFilePath = path, benchmarkFileName = name) }
    }

    fun toggleBenchmarkModel(id: String) {
        _state.update {
            val next = if (id in it.benchmarkSelectedModelIds) it.benchmarkSelectedModelIds - id else it.benchmarkSelectedModelIds + id
            it.copy(benchmarkSelectedModelIds = next)
        }
    }

    fun toggleBenchmarkAccelerator(acc: HardwareAccelerator) {
        _state.update {
            val next = if (acc in it.benchmarkAccelerators) it.benchmarkAccelerators - acc else it.benchmarkAccelerators + acc
            it.copy(benchmarkAccelerators = next.ifEmpty { setOf(HardwareAccelerator.CPU) })
        }
    }

    fun selectDownloadedBenchmarkModels() {
        val downloaded = modelManager.getAvailableModels()
            .filter {
                (it.engineType == ModelEngineType.PARAKEET ||
                    it.engineType == ModelEngineType.WHISPER ||
                    it.engineType == ModelEngineType.SENSE_VOICE) &&
                    modelManager.isModelPresent(it)
            }
            .map { it.id }
            .toSet()
        if (downloaded.isNotEmpty()) {
            _state.update { it.copy(benchmarkSelectedModelIds = downloaded) }
        }
    }

    fun selectBenchmarkAcceleratorsPreset(accs: Set<HardwareAccelerator>) {
        _state.update { it.copy(benchmarkAccelerators = accs.ifEmpty { setOf(HardwareAccelerator.CPU) }) }
    }

    fun setBenchmarkCompareVad(v: Boolean) = _state.update { it.copy(benchmarkCompareVad = v) }
    fun setBenchmarkCompareEnhancement(v: Boolean) = _state.update { it.copy(benchmarkCompareEnhancement = v) }

    fun runBenchmarkSuite() {
        val s = _state.value
        if (s.benchmarkRunning) return
        val filePath = s.benchmarkFilePath ?: s.selectedMediaPath
        if (filePath == null) {
            _state.update { it.copy(benchmarkProgressText = "Select or generate a media file first.") }
            return
        }

        scope.launch {
            _state.update {
                it.copy(
                    benchmarkRunning = true,
                    isInferenceRunning = true,
                    activeTaskLabel = "Running Benchmark Suite",
                    benchmarkResults = emptyList(),
                    benchmarkProgressText = "Decoding benchmark media..."
                )
            }
            try {
                val samples = audioDecoder.decodeToFloatArray(filePath, 16000)
                val selectedModels = s.benchmarkSelectedModelIds.mapNotNull { modelManager.getModelById(it) }
                val accs = s.benchmarkAccelerators.ifEmpty { setOf(HardwareAccelerator.CPU) }

                val scenarios = mutableListOf<BenchmarkScenario>()
                for (model in selectedModels) {
                    for (acc in accs) {
                        scenarios.add(
                            BenchmarkScenario(
                                id = "${model.id}-${acc.name}-vad",
                                label = "${model.name.substringBefore(" (")} • ${acc.label}",
                                model = model,
                                accelerator = acc,
                                numThreads = s.numThreads,
                                useVad = true,
                                useEnhancement = false
                            )
                        )
                        if (s.benchmarkCompareVad) {
                            scenarios.add(
                                BenchmarkScenario(
                                    id = "${model.id}-${acc.name}-novad",
                                    label = "${model.name.substringBefore(" (")} • ${acc.label} (No VAD)",
                                    model = model,
                                    accelerator = acc,
                                    numThreads = s.numThreads,
                                    useVad = false,
                                    useEnhancement = false
                                )
                            )
                        }
                        if (s.benchmarkCompareEnhancement) {
                            scenarios.add(
                                BenchmarkScenario(
                                    id = "${model.id}-${acc.name}-enh",
                                    label = "${model.name.substringBefore(" (")} • ${acc.label} (+GTCRN)",
                                    model = model,
                                    accelerator = acc,
                                    numThreads = s.numThreads,
                                    useVad = true,
                                    useEnhancement = true
                                )
                            )
                        }
                    }
                }

                val results = benchmarkRunner.runSuite(
                    samples = samples,
                    sampleRate = 16000,
                    scenarios = scenarios,
                    vadModel = DefaultModelsCatalog.SILERO_VAD,
                    enhancerModel = DefaultModelsCatalog.GTCRN_SPEECH_ENHANCER,
                    onScenarioStarted = { idx, total, sc ->
                        _state.update {
                            it.copy(
                                benchmarkProgressText = "Running $idx/$total: ${sc.label}",
                                activeHardwareInfo = PlatformHardware.resolveExecutionInfo(sc.accelerator, sc.numThreads)
                            )
                        }
                    },
                    onScenarioCompleted = { res ->
                        _state.update { it.copy(benchmarkResults = it.benchmarkResults + res) }
                    }
                )
                _state.update {
                    it.copy(
                        benchmarkResults = results,
                        benchmarkProgressText = "Completed ${results.size} benchmark runs."
                    )
                }
            } catch (e: Exception) {
                _state.update { it.copy(benchmarkProgressText = "Benchmark error: ${e.message}") }
            } finally {
                _state.update {
                    it.copy(
                        benchmarkRunning = false,
                        isInferenceRunning = false,
                        activeTaskLabel = "Idle"
                    )
                }
            }
        }
    }

    fun setBenchmarkExportMessage(msg: String) = _state.update { it.copy(benchmarkExportMessage = msg) }

    private fun flattenChunks(chunks: List<FloatArray>): FloatArray {
        val total = chunks.sumOf { it.size }
        val out = FloatArray(total)
        var pos = 0
        for (c in chunks) {
            c.copyInto(out, pos)
            pos += c.size
        }
        return out
    }
}
