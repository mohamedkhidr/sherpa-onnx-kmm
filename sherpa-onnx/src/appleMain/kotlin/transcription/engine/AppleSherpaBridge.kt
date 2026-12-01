package transcription.engine

import transcription.manager.AsrModelInfo
import transcription.manager.ModelStorageProvider
import transcription.model.HardwareAccelerator

/**
 * Native Sherpa-ONNX C-API / Swift bridge registered by the Apple host application
 * (e.g., `SherpaOnnxSwiftBridge.swift` wrapping `SherpaOnnx.xcframework` on iOS / macOS).
 */
interface AppleSherpaNativeBridge {
    val sherpaVersion: String get() = "2.0.x"
    val ortVersion: String get() = "CoreML / ONNXRuntime"
    val isCoreMlAvailable: Boolean get() = true

    fun createAsrEngine(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        provider: String,
        threads: Int
    ): AsrEngine

    fun createStreamingAsrEngine(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        provider: String,
        threads: Int
    ): StreamingAsrEngine

    fun createVad(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        provider: String,
        threshold: Float,
        minSilenceDuration: Float,
        minSpeechDuration: Float
    ): VoiceActivityDetector

    fun createLanguageIdentifier(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        provider: String,
        threads: Int
    ): LanguageIdentifier

    fun createSpeechEnhancer(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        provider: String,
        threads: Int
    ): SpeechEnhancer

    fun createSpeakerDiarizer(
        segmentationModel: AsrModelInfo,
        embeddingModel: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        provider: String,
        threads: Int,
        numClusters: Int,
        threshold: Float
    ): SpeakerDiarizer

    fun createSpeakerIdentifier(
        embeddingModel: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        provider: String,
        threads: Int
    ): SpeakerIdentifier
}

object AppleSherpaBridge {
    private var bridge: AppleSherpaNativeBridge? = null

    fun register(nativeBridge: AppleSherpaNativeBridge) {
        bridge = nativeBridge
    }

    fun getOrNull(): AppleSherpaNativeBridge? = bridge

    fun requireBridge(): AppleSherpaNativeBridge =
        bridge ?: throw IllegalStateException(
            "AppleSherpaBridge is not registered. Call AppleSherpaBridge.INSTANCE.register(...) from your iOS/macOS Swift entrypoint using SherpaOnnx.xcframework."
        )

    fun mapAcceleratorToProvider(accelerator: HardwareAccelerator): String = when (accelerator) {
        HardwareAccelerator.CPU -> "cpu"
        HardwareAccelerator.GPU, HardwareAccelerator.NPU, HardwareAccelerator.AUTO ->
            if (bridge?.isCoreMlAvailable != false) "coreml" else "cpu"
    }
}
