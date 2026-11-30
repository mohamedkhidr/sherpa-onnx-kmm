package transcription.engine

import transcription.manager.AsrModelInfo
import transcription.manager.ModelStorageProvider
import transcription.model.HardwareAccelerator

/**
 * Cross-platform factory for creating Sherpa-ONNX engines on Android and Windows JVM.
 */
expect object PlatformEngineFactory {
    fun createAsrEngine(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
        numThreads: Int = 2
    ): AsrEngine

    fun createStreamingAsrEngine(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
        numThreads: Int = 2
    ): StreamingAsrEngine

    fun createVad(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
        threshold: Float = 0.5f,
        minSilenceDuration: Float = 0.25f,
        minSpeechDuration: Float = 0.25f
    ): VoiceActivityDetector

    fun createLanguageIdentifier(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
        numThreads: Int = 1
    ): LanguageIdentifier

    fun createSpeechEnhancer(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
        numThreads: Int = 1
    ): SpeechEnhancer

    fun createSpeakerDiarizer(
        segmentationModel: AsrModelInfo,
        embeddingModel: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
        numThreads: Int = 2,
        numClusters: Int = -1,
        threshold: Float = 0.5f
    ): SpeakerDiarizer

    fun createSpeakerIdentifier(
        embeddingModel: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
        numThreads: Int = 2
    ): SpeakerIdentifier
}
