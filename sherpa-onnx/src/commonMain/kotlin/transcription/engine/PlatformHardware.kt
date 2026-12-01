package transcription.engine

import transcription.manager.AsrModelInfo
import transcription.manager.ModelStorageProvider
import transcription.model.HardwareAccelerator
import transcription.model.HardwareExecutionInfo

data class PlatformHardwareCapabilities(
    val platformName: String,
    val cpuDescription: String,
    val cpuCores: Int,
    val gpuAvailable: Boolean,
    val gpuDescription: String,
    val npuAvailable: Boolean,
    val npuDescription: String,
    val supportedProviders: List<String>,
    val sherpaVersion: String,
    val ortVersion: String
)

data class HardwareVerificationReport(
    val platformName: String,
    val socDescription: String,
    val qnnSupportedOnDevice: Boolean,
    val qnnBackendLibsPresent: Boolean,
    val nnapiAvailable: Boolean,
    val verifiedProvider: String,
    val probeSucceeded: Boolean,
    val fallbackOccurred: Boolean,
    val checks: List<String>,
    val summary: String
)

expect object PlatformHardware {
    fun detectCapabilities(): PlatformHardwareCapabilities
    fun resolveExecutionInfo(
        requested: HardwareAccelerator,
        threads: Int
    ): HardwareExecutionInfo
    fun currentUsedMemoryMB(): Float
    suspend fun verifyHardwareAcceleration(
        model: AsrModelInfo? = null,
        storageProvider: ModelStorageProvider? = null
    ): HardwareVerificationReport
}
