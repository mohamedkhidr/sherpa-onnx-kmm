package transcription.engine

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

expect object PlatformHardware {
    fun detectCapabilities(): PlatformHardwareCapabilities
    fun resolveExecutionInfo(
        requested: HardwareAccelerator,
        threads: Int
    ): HardwareExecutionInfo
    fun currentUsedMemoryMB(): Float
}
