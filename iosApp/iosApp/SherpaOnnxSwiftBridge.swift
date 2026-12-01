import Foundation
import Shared

/// Swift implementation of `:sherpa-onnx`'s `AppleSherpaNativeBridge` protocol.
/// Link `SherpaOnnx.xcframework` (from k2-fsa/sherpa-onnx iOS release) and include
/// `SherpaOnnx.swift` in the Xcode target to forward calls to the C API with CoreML/CPU.
final class SherpaOnnxSwiftBridge: NSObject, AppleSherpaNativeBridge {
    var sherpaVersion: String { "2.x-xcframework" }
    var ortVersion: String { "ONNXRuntime + CoreML" }
    var isCoreMlAvailable: Bool { true }

    func createAsrEngine(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        provider: String,
        threads: Int32
    ) -> AsrEngine {
        fatalError("Link SherpaOnnx.xcframework + SherpaOnnx.swift from k2-fsa/sherpa-onnx and implement OfflineRecognizer wrapper for model=\(model.id), provider=\(provider)")
    }

    func createStreamingAsrEngine(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        provider: String,
        threads: Int32
    ) -> StreamingAsrEngine {
        fatalError("Link SherpaOnnx.xcframework + SherpaOnnx.swift and implement OnlineRecognizer wrapper for model=\(model.id)")
    }

    func createVad(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        provider: String,
        threshold: Float,
        minSilenceDuration: Float,
        minSpeechDuration: Float
    ) -> VoiceActivityDetector {
        fatalError("Link SherpaOnnx.xcframework and implement Silero VAD wrapper")
    }

    func createLanguageIdentifier(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        provider: String,
        threads: Int32
    ) -> LanguageIdentifier {
        fatalError("Link SherpaOnnx.xcframework and implement SpokenLanguageIdentification wrapper")
    }

    func createSpeechEnhancer(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        provider: String,
        threads: Int32
    ) -> SpeechEnhancer {
        fatalError("Link SherpaOnnx.xcframework and implement OfflineSpeechDenoiser wrapper")
    }

    func createSpeakerDiarizer(
        segmentationModel: AsrModelInfo,
        embeddingModel: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        provider: String,
        threads: Int32,
        numClusters: Int32,
        threshold: Float
    ) -> SpeakerDiarizer {
        fatalError("Link SherpaOnnx.xcframework and implement OfflineSpeakerDiarization wrapper")
    }

    func createSpeakerIdentifier(
        embeddingModel: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        provider: String,
        threads: Int32
    ) -> SpeakerIdentifier {
        fatalError("Link SherpaOnnx.xcframework and implement SpeakerEmbeddingExtractor wrapper")
    }
}
