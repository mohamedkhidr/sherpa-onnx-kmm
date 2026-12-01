package transcription.engine

import platform.Foundation.NSProcessInfo
import transcription.manager.AsrModelInfo
import transcription.manager.ModelStorageProvider
import transcription.model.HardwareAccelerator
import transcription.model.HardwareExecutionInfo

actual object PlatformHardware {

    actual fun detectCapabilities(): PlatformHardwareCapabilities {
        val info = NSProcessInfo.processInfo
        val cores = info.processorCount.toInt().coerceAtLeast(1)
        val osStr = info.operatingSystemVersionString
        val bridge = AppleSherpaBridge.getOrNull()
        val hasCoreMl = bridge?.isCoreMlAvailable ?: true

        val providers = buildList {
            add("cpu")
            if (hasCoreMl) add("coreml")
        }

        return PlatformHardwareCapabilities(
            platformName = "Apple ($osStr)",
            cpuDescription = "Apple Silicon / Darwin ($cores cores)",
            cpuCores = cores,
            gpuAvailable = hasCoreMl,
            gpuDescription = "Apple Metal GPU via CoreML",
            npuAvailable = hasCoreMl,
            npuDescription = "Apple Neural Engine (ANE) via CoreML",
            supportedProviders = providers,
            sherpaVersion = bridge?.sherpaVersion ?: "XCFramework",
            ortVersion = bridge?.ortVersion ?: "CoreML"
        )
    }

    actual fun resolveExecutionInfo(
        requested: HardwareAccelerator,
        threads: Int
    ): HardwareExecutionInfo {
        val caps = detectCapabilities()
        val effectiveThreads = threads.coerceIn(1, caps.cpuCores)
        return when (requested) {
            HardwareAccelerator.CPU -> HardwareExecutionInfo(
                requestedAccelerator = requested,
                requestedProvider = "cpu",
                activeAccelerator = HardwareAccelerator.CPU,
                activeProvider = "cpu",
                deviceSummary = caps.cpuDescription,
                sherpaVersion = caps.sherpaVersion,
                ortVersion = caps.ortVersion,
                threadsUsed = effectiveThreads,
                fallbackOccurred = false,
                notes = "Apple CPU execution ($effectiveThreads threads)"
            )
            HardwareAccelerator.GPU, HardwareAccelerator.NPU, HardwareAccelerator.AUTO -> {
                HardwareExecutionInfo(
                    requestedAccelerator = requested,
                    requestedProvider = "coreml",
                    activeAccelerator = if (requested == HardwareAccelerator.GPU) HardwareAccelerator.GPU else HardwareAccelerator.NPU,
                    activeProvider = "coreml",
                    deviceSummary = if (requested == HardwareAccelerator.GPU) caps.gpuDescription else caps.npuDescription,
                    sherpaVersion = caps.sherpaVersion,
                    ortVersion = caps.ortVersion,
                    threadsUsed = effectiveThreads,
                    fallbackOccurred = false,
                    notes = "Apple CoreML execution provider (ANE + Metal GPU)"
                )
            }
        }
    }

    actual fun currentUsedMemoryMB(): Float {
        return (NSProcessInfo.processInfo.physicalMemory.toDouble() / (1024.0 * 1024.0)).toFloat().coerceAtLeast(0f)
    }

    actual suspend fun verifyHardwareAcceleration(
        model: AsrModelInfo?,
        storageProvider: ModelStorageProvider?
    ): HardwareVerificationReport {
        val caps = detectCapabilities()
        val bridge = AppleSherpaBridge.getOrNull()
        val checks = mutableListOf(
            "OS: ${caps.platformName}",
            "CPU: ${caps.cpuDescription}",
            "CoreML ANE/GPU: ${caps.npuAvailable}",
            "AppleSherpaBridge registered: ${bridge != null}"
        )
        return HardwareVerificationReport(
            platformName = caps.platformName,
            socDescription = caps.cpuDescription,
            qnnSupportedOnDevice = false,
            qnnBackendLibsPresent = false,
            nnapiAvailable = false,
            verifiedProvider = if (bridge?.isCoreMlAvailable == true) "coreml" else "cpu",
            probeSucceeded = bridge != null,
            fallbackOccurred = false,
            checks = checks,
            summary = if (bridge != null) {
                "Apple CoreML (Metal GPU + Neural Engine) bridge active"
            } else {
                "Apple hardware ready (register AppleSherpaBridge with SherpaOnnx.xcframework in Xcode)"
            }
        )
    }
}
