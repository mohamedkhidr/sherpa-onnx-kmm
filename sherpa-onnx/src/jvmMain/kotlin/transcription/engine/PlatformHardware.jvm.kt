package transcription.engine

import com.k2fsa.sherpa.onnx.VersionInfo
import transcription.manager.AsrModelInfo
import transcription.manager.ModelStorageProvider
import transcription.model.HardwareAccelerator
import transcription.model.HardwareExecutionInfo
import java.io.File

actual object PlatformHardware {

    private var cachedCapabilities: PlatformHardwareCapabilities? = null

    private fun isMacOs(): Boolean =
        (System.getProperty("os.name") ?: "").contains("mac", ignoreCase = true)

    private fun isArm64(): Boolean {
        val arch = (System.getProperty("os.arch") ?: "").lowercase()
        return arch.contains("aarch64") || arch.contains("arm64")
    }

    actual fun detectCapabilities(): PlatformHardwareCapabilities {
        cachedCapabilities?.let { return it }

        val osName = System.getProperty("os.name") ?: "Desktop"
        val osArch = System.getProperty("os.arch") ?: "x64"
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val sherpaVer = runCatching { VersionInfo.getVersion() }.getOrDefault("unknown")
        val ortVer = runCatching { VersionInfo.getOnnxruntimeVersion() }.getOrDefault("unknown")

        if (isMacOs()) {
            val appleSilicon = isArm64()
            val providers = listOf("cpu", "coreml")
            val archLabel = if (appleSilicon) "Apple Silicon ($osArch)" else "Intel macOS ($osArch)"
            return PlatformHardwareCapabilities(
                platformName = "$osName ($osArch)",
                cpuDescription = "$archLabel ($cpuCores logical cores)",
                cpuCores = cpuCores,
                gpuAvailable = true,
                gpuDescription = "Apple CoreML / Metal GPU delegate",
                npuAvailable = appleSilicon,
                npuDescription = if (appleSilicon) {
                    "Apple Neural Engine (ANE) via CoreML"
                } else {
                    "CoreML GPU/CPU (ANE requires Apple Silicon)"
                },
                supportedProviders = providers,
                sherpaVersion = sherpaVer,
                ortVersion = ortVer
            ).also { cachedCapabilities = it }
        }

        val cpuId = System.getenv("PROCESSOR_IDENTIFIER")?.takeIf { it.isNotBlank() } ?: "$osName $osArch"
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

        if (isMacOs()) {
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
                    notes = "macOS CPU execution ($effectiveThreads threads)"
                )
                HardwareAccelerator.GPU, HardwareAccelerator.NPU -> HardwareExecutionInfo(
                    requestedAccelerator = requested,
                    requestedProvider = "coreml",
                    activeAccelerator = if (requested == HardwareAccelerator.NPU && caps.npuAvailable) {
                        HardwareAccelerator.NPU
                    } else {
                        HardwareAccelerator.GPU
                    },
                    activeProvider = "coreml",
                    deviceSummary = if (requested == HardwareAccelerator.NPU) caps.npuDescription else caps.gpuDescription,
                    sherpaVersion = caps.sherpaVersion,
                    ortVersion = caps.ortVersion,
                    threadsUsed = effectiveThreads,
                    fallbackOccurred = false,
                    notes = "Apple CoreML execution provider (Metal GPU / Neural Engine)"
                )
                HardwareAccelerator.AUTO -> HardwareExecutionInfo(
                    requestedAccelerator = requested,
                    requestedProvider = "coreml",
                    activeAccelerator = if (caps.npuAvailable) HardwareAccelerator.NPU else HardwareAccelerator.GPU,
                    activeProvider = "coreml",
                    deviceSummary = if (caps.npuAvailable) caps.npuDescription else caps.gpuDescription,
                    sherpaVersion = caps.sherpaVersion,
                    ortVersion = caps.ortVersion,
                    threadsUsed = effectiveThreads,
                    fallbackOccurred = false,
                    notes = "Auto-selected CoreML (${if (caps.npuAvailable) "ANE + Metal" else "Metal GPU"})"
                )
            }
        }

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

    actual suspend fun verifyHardwareAcceleration(
        model: AsrModelInfo?,
        storageProvider: ModelStorageProvider?
    ): HardwareVerificationReport {
        val caps = detectCapabilities()
        val targetAcc = if (isMacOs()) HardwareAccelerator.NPU else HardwareAccelerator.GPU
        val resolved = resolveExecutionInfo(targetAcc, 2)
        val checks = mutableListOf(
            "Platform: ${caps.platformName}",
            "CPU: ${caps.cpuDescription}",
            "ORT=${caps.ortVersion}, Sherpa=${caps.sherpaVersion}",
            "Providers: ${caps.supportedProviders.joinToString()}"
        )

        var activeProvider = resolved.activeProvider
        var fallback = resolved.fallbackOccurred
        var probeOk = !resolved.fallbackOccurred

        if (model != null && storageProvider != null &&
            storageProvider.areExpectedFilesPresent(model.dirName, model.expectedFiles)
        ) {
            runCatching {
                val eng = PlatformEngineFactory.createAsrEngine(model, storageProvider, targetAcc, 2)
                val info = eng.hardwareInfo
                eng.release()
                if (info != null) {
                    activeProvider = info.activeProvider
                    fallback = info.fallbackOccurred
                    probeOk = !info.fallbackOccurred
                    checks.add("Engine probe: provider=${info.activeProvider}, fallback=${info.fallbackOccurred}, ${info.notes}")
                }
            }.onFailure {
                checks.add("Engine probe error: ${it.message}")
            }
        }

        val summary = if (isMacOs()) {
            "macOS desktop ready ($activeProvider, CoreML/Metal GPU${if (caps.npuAvailable) " + Apple Neural Engine" else ""})"
        } else {
            "Desktop (${caps.platformName}): active provider=$activeProvider (QNN is Android Qualcomm-specific)"
        }

        return HardwareVerificationReport(
            platformName = caps.platformName,
            socDescription = caps.cpuDescription,
            qnnSupportedOnDevice = false,
            qnnBackendLibsPresent = false,
            nnapiAvailable = false,
            verifiedProvider = activeProvider,
            probeSucceeded = probeOk,
            fallbackOccurred = fallback,
            checks = checks,
            summary = summary
        )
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
