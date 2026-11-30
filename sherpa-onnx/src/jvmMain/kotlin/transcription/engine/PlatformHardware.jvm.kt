package transcription.engine

import com.k2fsa.sherpa.onnx.VersionInfo
import transcription.model.HardwareAccelerator
import transcription.model.HardwareExecutionInfo
import java.io.File

actual object PlatformHardware {

    private var cachedCapabilities: PlatformHardwareCapabilities? = null

    actual fun detectCapabilities(): PlatformHardwareCapabilities {
        cachedCapabilities?.let { return it }

        val osName = System.getProperty("os.name") ?: "Windows"
        val osArch = System.getProperty("os.arch") ?: "x64"
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val cpuId = System.getenv("PROCESSOR_IDENTIFIER")?.takeIf { it.isNotBlank() } ?: "$osName $osArch"

        val sherpaVer = runCatching { VersionInfo.getVersion() }.getOrDefault("unknown")
        val ortVer = runCatching { VersionInfo.getOnnxruntimeVersion() }.getOrDefault("unknown")

        val hasCudaDriver = File("C:\\Windows\\System32\\nvcuda.dll").exists()
        val hasCudaRuntime = hasOnPath("cudart64") || hasOnPath("cublas64")
        val hasOpenVino = hasOnPath("openvino") || System.getenv("INTEL_OPENVINO_DIR") != null

        val providers = buildList {
            add("cpu")
            add("xnnpack")
            if (hasCudaDriver && hasCudaRuntime) add("cuda")
            if (hasOpenVino) add("openvino")
        }

        val gpuDesc = when {
            hasCudaDriver && hasCudaRuntime -> "NVIDIA CUDA GPU detected"
            hasCudaDriver -> "NVIDIA GPU present (CPU/prebuilt ORT binary without CUDA runtime)"
            else -> "Standard Windows GPU (prebuilt ORT-JNI uses CPU unless GPU-enabled native DLL is supplied)"
        }

        val npuDesc = if (hasOpenVino) {
            "Intel OpenVINO NPU/iGPU runtime detected"
        } else {
            "No OpenVINO NPU runtime detected on PATH"
        }

        return PlatformHardwareCapabilities(
            platformName = "$osName ($osArch)",
            cpuDescription = "$cpuId ($cpuCores logical cores)",
            cpuCores = cpuCores,
            gpuAvailable = hasCudaDriver && hasCudaRuntime,
            gpuDescription = gpuDesc,
            npuAvailable = hasOpenVino,
            npuDescription = npuDesc,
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
                if (caps.gpuAvailable) {
                    HardwareExecutionInfo(
                        requestedAccelerator = requested,
                        requestedProvider = "cuda",
                        activeAccelerator = HardwareAccelerator.GPU,
                        activeProvider = "cuda",
                        deviceSummary = caps.gpuDescription,
                        sherpaVersion = caps.sherpaVersion,
                        ortVersion = caps.ortVersion,
                        threadsUsed = effectiveThreads,
                        fallbackOccurred = false,
                        notes = "Attempting CUDA GPU execution"
                    )
                } else {
                    HardwareExecutionInfo(
                        requestedAccelerator = requested,
                        requestedProvider = "cuda",
                        activeAccelerator = HardwareAccelerator.CPU,
                        activeProvider = "cpu",
                        deviceSummary = caps.cpuDescription,
                        sherpaVersion = caps.sherpaVersion,
                        ortVersion = caps.ortVersion,
                        threadsUsed = effectiveThreads,
                        fallbackOccurred = true,
                        notes = "GPU provider unavailable in prebuilt Win-x64 native lib; running on CPU"
                    )
                }
            }
            HardwareAccelerator.NPU -> {
                if (caps.npuAvailable) {
                    HardwareExecutionInfo(
                        requestedAccelerator = requested,
                        requestedProvider = "openvino",
                        activeAccelerator = HardwareAccelerator.NPU,
                        activeProvider = "openvino",
                        deviceSummary = caps.npuDescription,
                        sherpaVersion = caps.sherpaVersion,
                        ortVersion = caps.ortVersion,
                        threadsUsed = effectiveThreads,
                        fallbackOccurred = false,
                        notes = "Attempting OpenVINO NPU execution"
                    )
                } else {
                    HardwareExecutionInfo(
                        requestedAccelerator = requested,
                        requestedProvider = "openvino",
                        activeAccelerator = HardwareAccelerator.CPU,
                        activeProvider = "cpu",
                        deviceSummary = caps.cpuDescription,
                        sherpaVersion = caps.sherpaVersion,
                        ortVersion = caps.ortVersion,
                        threadsUsed = effectiveThreads,
                        fallbackOccurred = true,
                        notes = "NPU OpenVINO runtime unavailable; running on CPU"
                    )
                }
            }
            HardwareAccelerator.AUTO -> {
                HardwareExecutionInfo(
                    requestedAccelerator = requested,
                    requestedProvider = if (caps.gpuAvailable) "cuda" else "cpu",
                    activeAccelerator = if (caps.gpuAvailable) HardwareAccelerator.GPU else HardwareAccelerator.CPU,
                    activeProvider = if (caps.gpuAvailable) "cuda" else "cpu",
                    deviceSummary = if (caps.gpuAvailable) caps.gpuDescription else caps.cpuDescription,
                    sherpaVersion = caps.sherpaVersion,
                    ortVersion = caps.ortVersion,
                    threadsUsed = effectiveThreads,
                    fallbackOccurred = false,
                    notes = if (caps.gpuAvailable) "Auto-selected CUDA GPU" else "Auto-selected multi-core CPU ($effectiveThreads threads)"
                )
            }
        }
    }

    actual fun currentUsedMemoryMB(): Float {
        val rt = Runtime.getRuntime()
        val used = rt.totalMemory() - rt.freeMemory()
        return used / (1024f * 1024f)
    }

    private fun hasOnPath(prefix: String): Boolean {
        val path = System.getenv("PATH") ?: return false
        return path.split(File.pathSeparatorChar).any { dirPath ->
            val dir = File(dirPath)
            dir.isDirectory && dir.listFiles()?.any {
                it.name.lowercase().startsWith(prefix.lowercase()) && it.name.lowercase().endsWith(".dll")
            } == true
        }
    }
}
