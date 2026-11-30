package transcription.engine

import android.os.Build
import com.k2fsa.sherpa.onnx.VersionInfo
import transcription.manager.AndroidContextHolder
import transcription.model.HardwareAccelerator
import transcription.model.HardwareExecutionInfo
import java.io.File

actual object PlatformHardware {

    private var cachedCapabilities: PlatformHardwareCapabilities? = null

    actual fun detectCapabilities(): PlatformHardwareCapabilities {
        cachedCapabilities?.let { return it }

        val ctx = AndroidContextHolder.appContext
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val abis = Build.SUPPORTED_ABIS.joinToString(", ")
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.takeIf { it != Build.UNKNOWN } ?: Build.HARDWARE
        } else {
            Build.HARDWARE
        }

        val nativeDir = ctx?.applicationInfo?.nativeLibraryDir
        val hasQnn = nativeDir != null && File(nativeDir, "libQnnHtp.so").exists()
        val hasNnapi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1

        val sherpaVer = runCatching { VersionInfo.version }.getOrDefault("2.0.3")
        val ortVer = runCatching { VersionInfo.onnxruntimeVersion }.getOrDefault("unknown")

        val providers = buildList {
            add("cpu")
            add("xnnpack")
            if (hasNnapi) add("nnapi")
            if (hasQnn) add("qnn")
        }

        return PlatformHardwareCapabilities(
            platformName = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            cpuDescription = "$soc [$abis] ($cpuCores cores)",
            cpuCores = cpuCores,
            gpuAvailable = hasNnapi,
            gpuDescription = if (hasNnapi) "Android NNAPI (GPU/NPU/DSP delegate)" else "NNAPI requires Android 8.1+",
            npuAvailable = hasQnn || hasNnapi,
            npuDescription = when {
                hasQnn -> "Qualcomm QNN HTP NPU + Android NNAPI"
                hasNnapi -> "Android NNAPI NPU/DSP delegate"
                else -> "Unavailable on API < 27"
            },
            supportedProviders = providers,
            sherpaVersion = sherpaVer,
            ortVersion = ortVer
        ).also { cachedCapabilities = it }
    }

    actual fun resolveExecutionInfo(
        requested: HardwareAccelerator,
        threads: Int
    ): HardwareExecutionInfo {
        val caps = detectCapabilities()
        val effectiveThreads = threads.coerceIn(1, caps.cpuCores)
        val hasQnn = caps.supportedProviders.contains("qnn")
        val hasNnapi = caps.supportedProviders.contains("nnapi")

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
                notes = "CPU execution ($effectiveThreads threads)"
            )
            HardwareAccelerator.GPU -> {
                if (hasNnapi) {
                    HardwareExecutionInfo(
                        requestedAccelerator = requested,
                        requestedProvider = "nnapi",
                        activeAccelerator = HardwareAccelerator.GPU,
                        activeProvider = "nnapi",
                        deviceSummary = caps.gpuDescription,
                        sherpaVersion = caps.sherpaVersion,
                        ortVersion = caps.ortVersion,
                        threadsUsed = effectiveThreads,
                        fallbackOccurred = false,
                        notes = "Using Android NNAPI delegate (routes supported ops to GPU/NPU/DSP)"
                    )
                } else {
                    HardwareExecutionInfo(
                        requestedAccelerator = requested,
                        requestedProvider = "nnapi",
                        activeAccelerator = HardwareAccelerator.CPU,
                        activeProvider = "cpu",
                        deviceSummary = caps.cpuDescription,
                        sherpaVersion = caps.sherpaVersion,
                        ortVersion = caps.ortVersion,
                        threadsUsed = effectiveThreads,
                        fallbackOccurred = true,
                        notes = "NNAPI unavailable on API < 27; running on CPU"
                    )
                }
            }
            HardwareAccelerator.NPU -> {
                val targetProvider = when {
                    hasQnn -> "qnn"
                    hasNnapi -> "nnapi"
                    else -> "cpu"
                }
                if (targetProvider != "cpu") {
                    HardwareExecutionInfo(
                        requestedAccelerator = requested,
                        requestedProvider = targetProvider,
                        activeAccelerator = HardwareAccelerator.NPU,
                        activeProvider = targetProvider,
                        deviceSummary = caps.npuDescription,
                        sherpaVersion = caps.sherpaVersion,
                        ortVersion = caps.ortVersion,
                        threadsUsed = effectiveThreads,
                        fallbackOccurred = false,
                        notes = if (targetProvider == "qnn") "Qualcomm QNN HTP NPU" else "Android NNAPI NPU/DSP delegate"
                    )
                } else {
                    HardwareExecutionInfo(
                        requestedAccelerator = requested,
                        requestedProvider = "nnapi",
                        activeAccelerator = HardwareAccelerator.CPU,
                        activeProvider = "cpu",
                        deviceSummary = caps.cpuDescription,
                        sherpaVersion = caps.sherpaVersion,
                        ortVersion = caps.ortVersion,
                        threadsUsed = effectiveThreads,
                        fallbackOccurred = true,
                        notes = "NPU unavailable; running on CPU"
                    )
                }
            }
            HardwareAccelerator.AUTO -> {
                HardwareExecutionInfo(
                    requestedAccelerator = requested,
                    requestedProvider = "cpu",
                    activeAccelerator = HardwareAccelerator.CPU,
                    activeProvider = "cpu",
                    deviceSummary = caps.cpuDescription,
                    sherpaVersion = caps.sherpaVersion,
                    ortVersion = caps.ortVersion,
                    threadsUsed = effectiveThreads,
                    fallbackOccurred = false,
                    notes = "Auto-selected CPU ($effectiveThreads threads) for int8 ONNX stability"
                )
            }
        }
    }

    actual fun currentUsedMemoryMB(): Float {
        val rt = Runtime.getRuntime()
        val used = rt.totalMemory() - rt.freeMemory()
        return used / (1024f * 1024f)
    }
}
