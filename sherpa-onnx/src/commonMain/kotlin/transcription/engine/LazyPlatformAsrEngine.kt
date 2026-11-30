package transcription.engine

import transcription.manager.AsrModelInfo
import transcription.manager.ModelEngineType
import transcription.manager.ModelStorageProvider
import transcription.model.HardwareAccelerator
import transcription.model.HardwareExecutionInfo
import transcription.model.TimestampedWord

/**
 * Multiplatform lazy AsrEngine that defers native ONNX model loading until first decode call.
 */
class LazyPlatformAsrEngine(
    private val modelInfo: AsrModelInfo,
    private val storageProvider: ModelStorageProvider,
    private val accelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
    private val numThreads: Int = 2
) : AsrEngine {

    override val name: String = modelInfo.name
    override val isMonotonic: Boolean =
        modelInfo.engineType == ModelEngineType.PARAKEET || modelInfo.engineType == ModelEngineType.SENSE_VOICE

    override val hardwareInfo: HardwareExecutionInfo?
        get() = activeEngine?.hardwareInfo ?: PlatformHardware.resolveExecutionInfo(accelerator, numThreads)

    private var activeEngine: AsrEngine? = null

    private fun getOrInitEngine(): AsrEngine {
        activeEngine?.let { return it }
        if (!storageProvider.areExpectedFilesPresent(modelInfo.dirName, modelInfo.expectedFiles)) {
            throw IllegalStateException(
                "ASR model '${modelInfo.name}' is not downloaded yet. Please download or import it in Models first."
            )
        }
        val engine = PlatformEngineFactory.createAsrEngine(
            model = modelInfo,
            storageProvider = storageProvider,
            accelerator = accelerator,
            numThreads = numThreads
        )
        activeEngine = engine
        return engine
    }

    override suspend fun decode(
        samples: FloatArray,
        sampleRate: Int,
        language: String?,
        prompt: String?
    ): String = getOrInitEngine().decode(samples, sampleRate, language, prompt)

    override suspend fun decodeWithWords(
        samples: FloatArray,
        sampleRate: Int,
        language: String?,
        prompt: String?
    ): List<TimestampedWord> = getOrInitEngine().decodeWithWords(samples, sampleRate, language, prompt)

    override suspend fun reset() {
        activeEngine?.reset()
    }

    override suspend fun release() {
        val engine = activeEngine
        activeEngine = null
        engine?.release()
    }
}
