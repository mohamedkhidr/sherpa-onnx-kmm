package transcription.engine

import transcription.manager.AsrModelInfo
import transcription.manager.ModelStorageProvider
import transcription.model.HardwareAccelerator

actual object PlatformEngineFactory {

    private fun <T> withCoreMlFallback(
        accelerator: HardwareAccelerator,
        numThreads: Int,
        create: (provider: String, threads: Int) -> T
    ): T {
        val primary = AppleSherpaBridge.mapAcceleratorToProvider(accelerator)
        val threads = numThreads.coerceAtLeast(1)
        return try {
            create(primary, threads)
        } catch (t: Throwable) {
            if (primary != "cpu") {
                create("cpu", threads)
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
        val bridge = AppleSherpaBridge.requireBridge()
        return withCoreMlFallback(accelerator, numThreads) { provider, threads ->
            bridge.createAsrEngine(model, storageProvider, provider, threads)
        }
    }

    actual fun createStreamingAsrEngine(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator,
        numThreads: Int
    ): StreamingAsrEngine {
        val bridge = AppleSherpaBridge.requireBridge()
        return withCoreMlFallback(accelerator, numThreads) { provider, threads ->
            bridge.createStreamingAsrEngine(model, storageProvider, provider, threads)
        }
    }

    actual fun createVad(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator,
        threshold: Float,
        minSilenceDuration: Float,
        minSpeechDuration: Float
    ): VoiceActivityDetector {
        val bridge = AppleSherpaBridge.requireBridge()
        return withCoreMlFallback(accelerator, 1) { provider, _ ->
            bridge.createVad(model, storageProvider, provider, threshold, minSilenceDuration, minSpeechDuration)
        }
    }

    actual fun createLanguageIdentifier(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator,
        numThreads: Int
    ): LanguageIdentifier {
        val bridge = AppleSherpaBridge.requireBridge()
        return withCoreMlFallback(accelerator, numThreads) { provider, threads ->
            bridge.createLanguageIdentifier(model, storageProvider, provider, threads)
        }
    }

    actual fun createSpeechEnhancer(
        model: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator,
        numThreads: Int
    ): SpeechEnhancer {
        val bridge = AppleSherpaBridge.requireBridge()
        return withCoreMlFallback(accelerator, numThreads) { provider, threads ->
            bridge.createSpeechEnhancer(model, storageProvider, provider, threads)
        }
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
        val bridge = AppleSherpaBridge.requireBridge()
        return withCoreMlFallback(accelerator, numThreads) { provider, threads ->
            bridge.createSpeakerDiarizer(
                segmentationModel,
                embeddingModel,
                storageProvider,
                provider,
                threads,
                numClusters,
                threshold
            )
        }
    }

    actual fun createSpeakerIdentifier(
        embeddingModel: AsrModelInfo,
        storageProvider: ModelStorageProvider,
        accelerator: HardwareAccelerator,
        numThreads: Int
    ): SpeakerIdentifier {
        val bridge = AppleSherpaBridge.requireBridge()
        return withCoreMlFallback(accelerator, numThreads) { provider, threads ->
            bridge.createSpeakerIdentifier(embeddingModel, storageProvider, provider, threads)
        }
    }
}
