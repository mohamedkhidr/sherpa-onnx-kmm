package transcription.engine

import android.content.Context
import android.os.Build
import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarization
import com.k2fsa.sherpa.onnx.OfflineSpeakerDiarizationConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeakerSegmentationPyannoteModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiser
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserGtcrnModelConfig
import com.k2fsa.sherpa.onnx.OfflineSpeechDenoiserModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.QnnConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.SpokenLanguageIdentification
import com.k2fsa.sherpa.onnx.SpokenLanguageIdentificationConfig
import com.k2fsa.sherpa.onnx.SpokenLanguageIdentificationWhisperConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import transcription.manager.AndroidContextHolder
import transcription.manager.AsrModelInfo
import transcription.manager.ModelEngineType
import transcription.manager.ModelStorageProvider
import transcription.model.HardwareAccelerator
import transcription.model.HardwareExecutionInfo
import java.io.File

actual object PlatformEngineFactory {

    private fun resolveModelDir(model: AsrModelInfo, storageProvider: ModelStorageProvider): File {
        val basePath = storageProvider.getModelDirectoryPath(model.dirName)
        var dir = File(basePath)
        val nested = File(dir, model.dirName)
        if (nested.exists() && nested.isDirectory && nested.listFiles()?.isNotEmpty() == true) {
            dir = nested
        }
        return dir
    }

    private fun findFile(dir: File, rootFallback: File, vararg candidates: String): File {
        for (name in candidates) {
            val f1 = File(dir, name)
            if (f1.exists() && f1.length() > 0) return f1
            val f2 = File(rootFallback, name)
            if (f2.exists() && f2.length() > 0) return f2
        }
        return File(dir, candidates.first())
    }

    private fun findQnnArtifactPair(dir: File, rootFallback: File, baseName: String): Pair<File?, File?> {
        val soFile = findFile(dir, rootFallback, "lib$baseName.so", "$baseName.so").takeIf { it.exists() }
        val binFile = findFile(dir, rootFallback, "$baseName.bin").takeIf { it.exists() }
        return Pair(soFile, binFile)
    }

    private fun ensureQnnEnvironment(context: Context? = AndroidContextHolder.appContext): String? {
        val nativeDir = context?.applicationInfo?.nativeLibraryDir ?: return null
        val htpLib = File(nativeDir, "libQnnHtp.so")
        if (!htpLib.exists()) return null
        val adspPath = "$nativeDir;/vendor/dsp/cdsp;/vendor/lib/rfsa/adsp;/system/lib/rfsa/adsp;/dsp"
        runCatching { OfflineRecognizer.prependAdspLibraryPath(adspPath) }
        runCatching { OnlineRecognizer.prependAdspLibraryPath(adspPath) }
        return nativeDir
    }

    private fun hasQnnModelFiles(dir: File, rootDir: File): Boolean {
        val checkDirs = listOf(dir, rootDir)
        return checkDirs.any { d ->
            d.listFiles()?.any { f ->
                f.isFile && (f.extension == "bin" || f.extension == "so")
            } == true
        }
    }

    private fun <T> createWithProviderFallback(
        requested: HardwareAccelerator,
        numThreads: Int,
        modelHasQnnArtifacts: Boolean = false,
        createForProvider: (provider: String, threads: Int) -> T
    ): Pair<T, HardwareExecutionInfo> {
        var initialInfo = PlatformHardware.resolveExecutionInfo(requested, numThreads)

        // Direct Sherpa-ONNX "qnn" provider strictly requires QNN .so/.bin model artifacts AND libQnnHtp.so.
        // For standard .onnx models when NPU is requested, route via Android NNAPI HAL instead of crashing.
        if (initialInfo.activeProvider == "qnn") {
            val qnnDir = ensureQnnEnvironment()
            if (qnnDir == null || !modelHasQnnArtifacts) {
                val hasNnapi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1
                val fallbackReason = when {
                    qnnDir == null -> "libQnnHtp.so missing from APK nativeLibraryDir"
                    else -> "Model uses .onnx format (QNN requires QNN .so/.bin context binaries)"
                }
                initialInfo = if (hasNnapi) {
                    initialInfo.copy(
                        activeAccelerator = HardwareAccelerator.NPU,
                        activeProvider = "nnapi",
                        fallbackOccurred = false,
                        notes = "$fallbackReason; running via Android NNAPI NPU/DSP delegate"
                    )
                } else {
                    initialInfo.copy(
                        activeAccelerator = HardwareAccelerator.CPU,
                        activeProvider = "cpu",
                        fallbackOccurred = true,
                        notes = "$fallbackReason; running on CPU"
                    )
                }
            }
        }

        return try {
            val instance = createForProvider(initialInfo.activeProvider, initialInfo.threadsUsed)
            Pair(instance, initialInfo)
        } catch (t: Throwable) {
            if (initialInfo.activeProvider != "cpu") {
                val cpuInfo = PlatformHardware.resolveExecutionInfo(HardwareAccelerator.CPU, numThreads).copy(
                    requestedAccelerator = requested,
                    requestedProvider = initialInfo.requestedProvider,
                    fallbackOccurred = true,
                    notes = "Requested ${initialInfo.requestedProvider} failed (${t.message}); fell back to CPU"
                )
                Pair(createForProvider("cpu", cpuInfo.threadsUsed), cpuInfo)
            } else {
                throw t
            }
        }
    }

    actual fun createAsrEngine(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator,
        numThreads: Int
    ): AsrEngine {
        val rootDir = File(storageProvider.getModelDirectoryPath(model.dirName))
        val dir = resolveModelDir(model, storageProvider)
        val isQnnModel = hasQnnModelFiles(dir, rootDir)

        val (recognizer, hwInfo) = createWithProviderFallback(accelerator, numThreads, isQnnModel) { provider, threads ->
            val config = OfflineRecognizerConfig()
            config.modelConfig.numThreads = threads
            config.modelConfig.provider = provider
            config.modelConfig.debug = false

            val defaultQnnConfig = QnnConfig(
                backendLib = "libQnnHtp.so",
                systemLib = "libQnnSystem.so",
                htpPerfMode = true
            )

            when (model.engineType) {
                ModelEngineType.PARAKEET -> {
                    val tokens = findFile(dir, rootDir, "tokens.txt")
                    require(tokens.exists()) { "tokens.txt not found in ${dir.absolutePath} for ${model.name}" }

                    val (encSo, encBin) = findQnnArtifactPair(dir, rootDir, "encoder")
                    val (decSo, decBin) = findQnnArtifactPair(dir, rootDir, "decoder")
                    val (joiSo, joiBin) = findQnnArtifactPair(dir, rootDir, "joiner")
                    val (modSo, modBin) = findQnnArtifactPair(dir, rootDir, "model")

                    val encoder = findFile(dir, rootDir, "encoder.int8.onnx", "encoder.onnx")
                    val decoder = findFile(dir, rootDir, "decoder.int8.onnx", "decoder.onnx")
                    val joiner = findFile(dir, rootDir, "joiner.int8.onnx", "joiner.onnx")
                    val ctcModel = findFile(dir, rootDir, "model.int8.onnx", "model.onnx")

                    if (provider == "qnn" && ((encSo != null && decSo != null && joiSo != null) || (encBin != null && decBin != null && joiBin != null))) {
                        val binaries = listOfNotNull(encBin, decBin, joiBin).joinToString(",") { it.absolutePath }
                        config.modelConfig.transducer = OfflineTransducerModelConfig(
                            encoder = encSo?.absolutePath ?: "",
                            decoder = decSo?.absolutePath ?: "",
                            joiner = joiSo?.absolutePath ?: "",
                            qnnConfig = defaultQnnConfig.copy(contextBinary = binaries)
                        )
                        config.modelConfig.tokens = tokens.absolutePath
                        config.modelConfig.modelType = "nemo_transducer"
                    } else if (provider == "qnn" && (modSo != null || modBin != null)) {
                        config.modelConfig.nemo = OfflineNemoEncDecCtcModelConfig(
                            model = modSo?.absolutePath ?: "",
                            qnnConfig = defaultQnnConfig.copy(contextBinary = modBin?.absolutePath ?: "")
                        )
                        config.modelConfig.tokens = tokens.absolutePath
                        config.modelConfig.modelType = "nemo_ctc"
                    } else if (encoder.exists() && decoder.exists() && joiner.exists()) {
                        config.modelConfig.transducer = OfflineTransducerModelConfig(
                            encoder = encoder.absolutePath,
                            decoder = decoder.absolutePath,
                            joiner = joiner.absolutePath
                        )
                        config.modelConfig.tokens = tokens.absolutePath
                        config.modelConfig.modelType = "nemo_transducer"
                    } else if (ctcModel.exists()) {
                        config.modelConfig.nemo = OfflineNemoEncDecCtcModelConfig(
                            model = ctcModel.absolutePath
                        )
                        config.modelConfig.tokens = tokens.absolutePath
                        config.modelConfig.modelType = "nemo_ctc"
                    } else {
                        throw IllegalArgumentException("No valid Parakeet ONNX/QNN files found in ${dir.absolutePath}")
                    }
                }

                ModelEngineType.WHISPER -> {
                    val (encSo, encBin) = findQnnArtifactPair(dir, rootDir, "encoder")
                    val (decSo, decBin) = findQnnArtifactPair(dir, rootDir, "decoder")
                    val encoder = findFile(
                        dir, rootDir,
                        "encoder.int8.onnx", "small-encoder.int8.onnx", "base-encoder.int8.onnx", "tiny-encoder.int8.onnx", "encoder.onnx"
                    )
                    val decoder = findFile(
                        dir, rootDir,
                        "decoder.int8.onnx", "small-decoder.int8.onnx", "base-decoder.int8.onnx", "tiny-decoder.int8.onnx", "decoder.onnx"
                    )
                    val tokens = findFile(
                        dir, rootDir,
                        "tokens.txt", "small-tokens.txt", "base-tokens.txt", "tiny-tokens.txt"
                    )
                    require(tokens.exists()) { "Whisper tokens.txt not found in ${dir.absolutePath}" }

                    if (provider == "qnn" && ((encSo != null && decSo != null) || (encBin != null && decBin != null))) {
                        val binaries = listOfNotNull(encBin, decBin).joinToString(",") { it.absolutePath }
                        config.modelConfig.whisper = OfflineWhisperModelConfig(
                            encoder = encSo?.absolutePath ?: "",
                            decoder = decSo?.absolutePath ?: "",
                            language = model.pinnedLanguage ?: "",
                            qnnConfig = defaultQnnConfig.copy(contextBinary = binaries)
                        )
                    } else {
                        require(encoder.exists() && decoder.exists()) {
                            "Whisper model files incomplete in ${dir.absolutePath} for ${model.name}"
                        }
                        config.modelConfig.whisper = OfflineWhisperModelConfig(
                            encoder = encoder.absolutePath,
                            decoder = decoder.absolutePath,
                            language = model.pinnedLanguage ?: ""
                        )
                    }
                    config.modelConfig.tokens = tokens.absolutePath
                    config.modelConfig.modelType = "whisper"
                }

                ModelEngineType.SENSE_VOICE -> {
                    val (modSo, modBin) = findQnnArtifactPair(dir, rootDir, "model")
                    val modelFile = findFile(dir, rootDir, "model.int8.onnx", "model.onnx")
                    val tokens = findFile(dir, rootDir, "tokens.txt")
                    require(tokens.exists()) { "SenseVoice tokens.txt missing in ${dir.absolutePath}" }

                    if (provider == "qnn" && (modSo != null || modBin != null)) {
                        config.modelConfig.senseVoice = OfflineSenseVoiceModelConfig(
                            model = modSo?.absolutePath ?: "",
                            language = model.pinnedLanguage ?: "auto",
                            useInverseTextNormalization = true,
                            qnnConfig = defaultQnnConfig.copy(contextBinary = modBin?.absolutePath ?: "")
                        )
                    } else {
                        require(modelFile.exists()) {
                            "SenseVoice model files incomplete in ${dir.absolutePath} for ${model.name}"
                        }
                        config.modelConfig.senseVoice = OfflineSenseVoiceModelConfig(
                            model = modelFile.absolutePath,
                            language = model.pinnedLanguage ?: "auto",
                            useInverseTextNormalization = true
                        )
                    }
                    config.modelConfig.tokens = tokens.absolutePath
                    config.modelConfig.modelType = "sense_voice"
                }

                else -> throw IllegalArgumentException("Model type ${model.engineType} is not an offline ASR engine")
            }

            OfflineRecognizer(assetManager = null, config = config)
        }

        val isMonotonic = model.engineType == ModelEngineType.PARAKEET || model.engineType == ModelEngineType.SENSE_VOICE
        return SherpaOnnxAsrEngine(model.name, isMonotonic, recognizer, hwInfo)
    }

    actual fun createStreamingAsrEngine(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator,
        numThreads: Int
    ): StreamingAsrEngine {
        val rootDir = File(storageProvider.getModelDirectoryPath(model.dirName))
        val dir = resolveModelDir(model, storageProvider)
        val isQnnModel = hasQnnModelFiles(dir, rootDir)

        val encoder = dir.listFiles()?.firstOrNull { it.name.startsWith("encoder") && it.name.endsWith(".onnx") }
            ?: findFile(dir, rootDir, "encoder.int8.onnx", "encoder.onnx")
        val decoder = dir.listFiles()?.firstOrNull { it.name.startsWith("decoder") && it.name.endsWith(".onnx") }
            ?: findFile(dir, rootDir, "decoder.int8.onnx", "decoder.onnx")
        val joiner = dir.listFiles()?.firstOrNull { it.name.startsWith("joiner") && it.name.endsWith(".onnx") }
            ?: findFile(dir, rootDir, "joiner.int8.onnx", "joiner.onnx")
        val (encSo, encBin) = findQnnArtifactPair(dir, rootDir, "encoder")
        val (decSo, decBin) = findQnnArtifactPair(dir, rootDir, "decoder")
        val (joiSo, joiBin) = findQnnArtifactPair(dir, rootDir, "joiner")
        val tokens = findFile(dir, rootDir, "tokens.txt")

        require(tokens.exists()) { "Streaming tokens.txt missing in ${dir.absolutePath}" }
        if (!isQnnModel) {
            require(encoder.exists() && decoder.exists() && joiner.exists()) {
                "Streaming Zipformer files missing in ${dir.absolutePath}"
            }
        }

        val (recognizer, hwInfo) = createWithProviderFallback(accelerator, numThreads, isQnnModel) { provider, threads ->
            val qnnConfig = if (provider == "qnn") {
                QnnConfig(
                    backendLib = "libQnnHtp.so",
                    systemLib = "libQnnSystem.so",
                    contextBinary = listOfNotNull(encBin, decBin, joiBin).joinToString(",") { it.absolutePath },
                    htpPerfMode = true
                )
            } else QnnConfig()

            val cfg = OnlineRecognizerConfig(
                modelConfig = OnlineModelConfig(
                    transducer = OnlineTransducerModelConfig(
                        encoder = if (provider == "qnn") (encSo?.absolutePath ?: "") else encoder.absolutePath,
                        decoder = if (provider == "qnn") (decSo?.absolutePath ?: "") else decoder.absolutePath,
                        joiner = if (provider == "qnn") (joiSo?.absolutePath ?: "") else joiner.absolutePath,
                        qnnConfig = qnnConfig
                    ),
                    tokens = tokens.absolutePath,
                    numThreads = threads,
                    provider = provider,
                    modelType = "zipformer2",
                    debug = false
                ),
                enableEndpoint = true
            )
            OnlineRecognizer(assetManager = null, config = cfg)
        }

        return AndroidSherpaOnlineAsrEngine(model.name, hwInfo, recognizer)
    }

    actual fun createVad(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator,
        threshold: Float,
        minSilenceDuration: Float,
        minSpeechDuration: Float
    ): VoiceActivityDetector {
        val rootDir = File(storageProvider.getModelDirectoryPath(model.dirName))
        val dir = resolveModelDir(model, storageProvider)
        val vadFile = findFile(dir, rootDir, "silero_vad.onnx")
        require(vadFile.exists()) { "silero_vad.onnx not found at ${vadFile.absolutePath}" }

        val (vad, hwInfo) = createWithProviderFallback(accelerator, 1) { provider, threads ->
            val cfg = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = vadFile.absolutePath,
                    threshold = threshold,
                    minSilenceDuration = minSilenceDuration,
                    minSpeechDuration = minSpeechDuration,
                    windowSize = 512
                ),
                sampleRate = 16000,
                numThreads = threads,
                provider = provider,
                debug = false
            )
            Vad(assetManager = null, config = cfg)
        }
        return AndroidSherpaSileroVad(vad, hwInfo)
    }

    actual fun createLanguageIdentifier(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator,
        numThreads: Int
    ): LanguageIdentifier {
        val rootDir = File(storageProvider.getModelDirectoryPath(model.dirName))
        val dir = resolveModelDir(model, storageProvider)
        val encoder = findFile(dir, rootDir, "tiny-encoder.int8.onnx", "encoder.int8.onnx", "tiny-encoder.onnx")
        val decoder = findFile(dir, rootDir, "tiny-decoder.int8.onnx", "decoder.int8.onnx", "tiny-decoder.onnx")
        require(encoder.exists() && decoder.exists()) {
            "Whisper SLID encoder/decoder not found in ${dir.absolutePath}"
        }

        val (slid, hwInfo) = createWithProviderFallback(accelerator, numThreads) { provider, threads ->
            val cfg = SpokenLanguageIdentificationConfig(
                whisper = SpokenLanguageIdentificationWhisperConfig(
                    encoder = encoder.absolutePath,
                    decoder = decoder.absolutePath
                ),
                numThreads = threads,
                provider = provider,
                debug = false
            )
            SpokenLanguageIdentification(assetManager = null, config = cfg)
        }
        return AndroidSherpaWhisperSlid(slid, hwInfo)
    }

    actual fun createSpeechEnhancer(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator,
        numThreads: Int
    ): SpeechEnhancer {
        val rootDir = File(storageProvider.getModelDirectoryPath(model.dirName))
        val dir = resolveModelDir(model, storageProvider)
        val denoiserFile = findFile(dir, rootDir, "gtcrn_simple.onnx", "model.onnx")
        require(denoiserFile.exists()) {
            "Speech enhancer model not found at ${denoiserFile.absolutePath}"
        }

        val (denoiser, hwInfo) = createWithProviderFallback(accelerator, numThreads) { provider, threads ->
            val cfg = OfflineSpeechDenoiserConfig(
                model = OfflineSpeechDenoiserModelConfig(
                    gtcrn = OfflineSpeechDenoiserGtcrnModelConfig(model = denoiserFile.absolutePath),
                    numThreads = threads,
                    provider = provider,
                    debug = false
                )
            )
            OfflineSpeechDenoiser(assetManager = null, config = cfg)
        }
        return AndroidSherpaSpeechEnhancer(model.name, hwInfo, denoiser)
    }

    actual fun createSpeakerDiarizer(
        segmentationModel: AsrModelInfo,
        embeddingModel: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator,
        numThreads: Int,
        numClusters: Int,
        threshold: Float
    ): SpeakerDiarizer {
        val segRoot = File(storageProvider.getModelDirectoryPath(segmentationModel.dirName))
        val segDir = resolveModelDir(segmentationModel, storageProvider)
        val segFile = findFile(segDir, segRoot, "model.onnx", "segmentation.onnx")

        val embRoot = File(storageProvider.getModelDirectoryPath(embeddingModel.dirName))
        val embDir = resolveModelDir(embeddingModel, storageProvider)
        val embFile = findFile(
            embDir, embRoot,
            "3dspeaker_speech_eres2net_base_sv_zh-cn_3dspeaker_16k.onnx",
            "embedding.onnx",
            "model.onnx"
        )

        require(segFile.exists() && embFile.exists()) {
            "Diarization models missing: seg=${segFile.exists()}, emb=${embFile.exists()}"
        }

        lateinit var lastCfg: OfflineSpeakerDiarizationConfig
        val (diarizer, hwInfo) = createWithProviderFallback(accelerator, numThreads) { provider, threads ->
            lastCfg = OfflineSpeakerDiarizationConfig(
                segmentation = OfflineSpeakerSegmentationModelConfig(
                    pyannote = OfflineSpeakerSegmentationPyannoteModelConfig(
                        model = segFile.absolutePath,
                        windowShiftRatio = 0.1f
                    ),
                    numThreads = threads,
                    provider = provider,
                    debug = false
                ),
                embedding = SpeakerEmbeddingExtractorConfig(
                    model = embFile.absolutePath,
                    numThreads = threads,
                    provider = provider,
                    debug = false
                ),
                clustering = FastClusteringConfig(
                    numClusters = numClusters,
                    threshold = threshold,
                    computeConfidence = true
                ),
                minDurationOn = 0.2f,
                minDurationOff = 0.5f
            )
            OfflineSpeakerDiarization(assetManager = null, config = lastCfg)
        }

        return AndroidSherpaSpeakerDiarizer(hwInfo, diarizer, lastCfg)
    }

    actual fun createSpeakerIdentifier(
        embeddingModel: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator,
        numThreads: Int
    ): SpeakerIdentifier {
        val embRoot = File(storageProvider.getModelDirectoryPath(embeddingModel.dirName))
        val embDir = resolveModelDir(embeddingModel, storageProvider)
        val embFile = findFile(
            embDir, embRoot,
            "3dspeaker_speech_eres2net_base_sv_zh-cn_3dspeaker_16k.onnx",
            "embedding.onnx",
            "model.onnx"
        )
        require(embFile.exists()) { "Speaker embedding model not found at ${embFile.absolutePath}" }

        val (extractor, hwInfo) = createWithProviderFallback(accelerator, numThreads) { provider, threads ->
            SpeakerEmbeddingExtractor(
                assetManager = null,
                config = SpeakerEmbeddingExtractorConfig(
                    model = embFile.absolutePath,
                    numThreads = threads,
                    provider = provider,
                    debug = false
                )
            )
        }
        return AndroidSherpaSpeakerIdentifier(hwInfo, extractor)
    }
}
