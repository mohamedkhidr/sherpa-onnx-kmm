package transcription.engine

import com.k2fsa.sherpa.onnx.FastClusteringConfig
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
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
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig
import com.k2fsa.sherpa.onnx.SpokenLanguageIdentification
import com.k2fsa.sherpa.onnx.SpokenLanguageIdentificationConfig
import com.k2fsa.sherpa.onnx.SpokenLanguageIdentificationWhisperConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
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
        if (nested.exists() && nested.isDirectory) {
            val hasFiles = nested.listFiles()?.isNotEmpty() == true
            if (hasFiles) dir = nested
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

    private fun <T> createWithProviderFallback(
        requested: HardwareAccelerator,
        numThreads: Int,
        createForProvider: (provider: String, threads: Int) -> T
    ): Pair<T, HardwareExecutionInfo> {
        val initialInfo = PlatformHardware.resolveExecutionInfo(requested, numThreads)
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

        val (recognizer, hwInfo) = createWithProviderFallback(accelerator, numThreads) { provider, threads ->
            val modelBuilder = OfflineModelConfig.builder()
                .setNumThreads(threads)
                .setProvider(provider)
                .setDebug(false)

            when (model.engineType) {
                ModelEngineType.PARAKEET -> {
                    val encoder = findFile(dir, rootDir, "encoder.int8.onnx", "encoder.onnx")
                    val decoder = findFile(dir, rootDir, "decoder.int8.onnx", "decoder.onnx")
                    val joiner = findFile(dir, rootDir, "joiner.int8.onnx", "joiner.onnx")
                    val tokens = findFile(dir, rootDir, "tokens.txt")
                    val ctcModel = findFile(dir, rootDir, "model.int8.onnx", "model.onnx")

                    require(tokens.exists()) { "tokens.txt not found in ${dir.absolutePath} for ${model.name}" }

                    if (encoder.exists() && decoder.exists() && joiner.exists()) {
                        modelBuilder
                            .setTransducer(
                                OfflineTransducerModelConfig.builder()
                                    .setEncoder(encoder.absolutePath)
                                    .setDecoder(decoder.absolutePath)
                                    .setJoiner(joiner.absolutePath)
                                    .build()
                            )
                            .setTokens(tokens.absolutePath)
                            .setModelType("nemo_transducer")
                    } else if (ctcModel.exists()) {
                        modelBuilder
                            .setNemo(
                                OfflineNemoEncDecCtcModelConfig.builder()
                                    .setModel(ctcModel.absolutePath)
                                    .build()
                            )
                            .setTokens(tokens.absolutePath)
                            .setModelType("nemo_ctc")
                    } else {
                        throw IllegalArgumentException("No valid Parakeet ONNX files found in ${dir.absolutePath}")
                    }
                }

                ModelEngineType.WHISPER -> {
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
                    require(encoder.exists() && decoder.exists() && tokens.exists()) {
                        "Whisper model files incomplete in ${dir.absolutePath} for ${model.name}"
                    }

                    modelBuilder
                        .setWhisper(
                            OfflineWhisperModelConfig.builder()
                                .setEncoder(encoder.absolutePath)
                                .setDecoder(decoder.absolutePath)
                                .setLanguage(model.pinnedLanguage ?: "")
                                .build()
                        )
                        .setTokens(tokens.absolutePath)
                        .setModelType("whisper")
                }

                ModelEngineType.SENSE_VOICE -> {
                    val modelFile = findFile(dir, rootDir, "model.int8.onnx", "model.onnx")
                    val tokens = findFile(dir, rootDir, "tokens.txt")
                    require(modelFile.exists() && tokens.exists()) {
                        "SenseVoice model files incomplete in ${dir.absolutePath} for ${model.name}"
                    }

                    modelBuilder
                        .setSenseVoice(
                            OfflineSenseVoiceModelConfig.builder()
                                .setModel(modelFile.absolutePath)
                                .setLanguage(model.pinnedLanguage ?: "auto")
                                .setInverseTextNormalization(true)
                                .build()
                        )
                        .setTokens(tokens.absolutePath)
                        .setModelType("sense_voice")
                }

                else -> throw IllegalArgumentException("Model type ${model.engineType} is not an offline ASR engine")
            }

            val recConfig = OfflineRecognizerConfig.builder()
                .setFeatureConfig(FeatureConfig.builder().setSampleRate(16000).setFeatureDim(80).build())
                .setOfflineModelConfig(modelBuilder.build())
                .build()
            OfflineRecognizer(recConfig)
        }

        val isMonotonic = model.engineType == ModelEngineType.PARAKEET || model.engineType == ModelEngineType.SENSE_VOICE
        return JvmSherpaAsrEngine(model.name, isMonotonic, hwInfo, recognizer)
    }

    actual fun createStreamingAsrEngine(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator,
        numThreads: Int
    ): StreamingAsrEngine {
        val rootDir = File(storageProvider.getModelDirectoryPath(model.dirName))
        val dir = resolveModelDir(model, storageProvider)

        val encoder = dir.listFiles()?.firstOrNull { it.name.startsWith("encoder") && it.name.endsWith(".onnx") }
            ?: findFile(dir, rootDir, "encoder.int8.onnx", "encoder.onnx")
        val decoder = dir.listFiles()?.firstOrNull { it.name.startsWith("decoder") && it.name.endsWith(".onnx") }
            ?: findFile(dir, rootDir, "decoder.int8.onnx", "decoder.onnx")
        val joiner = dir.listFiles()?.firstOrNull { it.name.startsWith("joiner") && it.name.endsWith(".onnx") }
            ?: findFile(dir, rootDir, "joiner.int8.onnx", "joiner.onnx")
        val tokens = findFile(dir, rootDir, "tokens.txt")

        require(encoder.exists() && decoder.exists() && joiner.exists() && tokens.exists()) {
            "Streaming Zipformer files missing in ${dir.absolutePath}"
        }

        val (recognizer, hwInfo) = createWithProviderFallback(accelerator, numThreads) { provider, threads ->
            val modelCfg = OnlineModelConfig.builder()
                .setTransducer(
                    OnlineTransducerModelConfig.builder()
                        .setEncoder(encoder.absolutePath)
                        .setDecoder(decoder.absolutePath)
                        .setJoiner(joiner.absolutePath)
                        .build()
                )
                .setTokens(tokens.absolutePath)
                .setModelType("zipformer2")
                .setNumThreads(threads)
                .setProvider(provider)
                .setDebug(false)
                .build()

            OnlineRecognizer(
                OnlineRecognizerConfig.builder()
                    .setOnlineModelConfig(modelCfg)
                    .setEnableEndpoint(true)
                    .build()
            )
        }

        return JvmSherpaOnlineAsrEngine(model.name, hwInfo, recognizer)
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
            val cfg = VadModelConfig.builder()
                .setSileroVadModelConfig(
                    SileroVadModelConfig.builder()
                        .setModel(vadFile.absolutePath)
                        .setThreshold(threshold)
                        .setMinSilenceDuration(minSilenceDuration)
                        .setMinSpeechDuration(minSpeechDuration)
                        .setWindowSize(512)
                        .build()
                )
                .setSampleRate(16000)
                .setNumThreads(threads)
                .setProvider(provider)
                .setDebug(false)
                .build()
            Vad(cfg)
        }
        return JvmSherpaVad(vad, hwInfo)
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
            val cfg = SpokenLanguageIdentificationConfig.builder()
                .setWhisper(
                    SpokenLanguageIdentificationWhisperConfig.builder()
                        .setEncoder(encoder.absolutePath)
                        .setDecoder(decoder.absolutePath)
                        .build()
                )
                .setNumThreads(threads)
                .setProvider(provider)
                .setDebug(false)
                .build()
            SpokenLanguageIdentification(cfg)
        }
        return JvmSherpaSlid(slid, hwInfo)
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
            val cfg = OfflineSpeechDenoiserConfig.builder()
                .setModel(
                    OfflineSpeechDenoiserModelConfig.builder()
                        .setGtcrn(OfflineSpeechDenoiserGtcrnModelConfig.builder().setModel(denoiserFile.absolutePath).build())
                        .setNumThreads(threads)
                        .setProvider(provider)
                        .setDebug(false)
                        .build()
                )
                .build()
            OfflineSpeechDenoiser(cfg)
        }
        return JvmSherpaSpeechEnhancer(model.name, hwInfo, denoiser)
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

        fun buildCfg(provider: String, threads: Int, clusters: Int, th: Float): OfflineSpeakerDiarizationConfig {
            return OfflineSpeakerDiarizationConfig.builder()
                .setSegmentation(
                    OfflineSpeakerSegmentationModelConfig.builder()
                        .setPyannote(
                            OfflineSpeakerSegmentationPyannoteModelConfig.builder()
                                .setModel(segFile.absolutePath)
                                .setWindowShiftRatio(0.1f)
                                .build()
                        )
                        .setNumThreads(threads)
                        .setProvider(provider)
                        .setDebug(false)
                        .build()
                )
                .setEmbedding(
                    SpeakerEmbeddingExtractorConfig.builder()
                        .setModel(embFile.absolutePath)
                        .setNumThreads(threads)
                        .setProvider(provider)
                        .setDebug(false)
                        .build()
                )
                .setClustering(
                    FastClusteringConfig.builder()
                        .setNumClusters(clusters)
                        .setThreshold(th)
                        .setComputeConfidence(true)
                        .build()
                )
                .setMinDurationOn(0.2f)
                .setMinDurationOff(0.5f)
                .build()
        }

        val (diarizer, hwInfo) = createWithProviderFallback(accelerator, numThreads) { provider, threads ->
            OfflineSpeakerDiarization(buildCfg(provider, threads, numClusters, threshold))
        }

        return JvmSherpaSpeakerDiarizer(hwInfo, diarizer) { n, th ->
            buildCfg(hwInfo.activeProvider, hwInfo.threadsUsed, n, th)
        }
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
                SpeakerEmbeddingExtractorConfig.builder()
                    .setModel(embFile.absolutePath)
                    .setNumThreads(threads)
                    .setProvider(provider)
                    .setDebug(false)
                    .build()
            )
        }
        return JvmSherpaSpeakerIdentifier(hwInfo, extractor)
    }
}
