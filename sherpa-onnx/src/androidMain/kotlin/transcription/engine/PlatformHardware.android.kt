package transcription.engine

import android.os.Build
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.VersionInfo
import transcription.manager.AndroidContextHolder
import transcription.manager.AsrModelInfo
import transcription.manager.ModelStorageProvider
import transcription.model.HardwareAccelerator
import transcription.model.HardwareExecutionInfo
import java.io.File

actual object PlatformHardware {

    private var cachedCapabilities: PlatformHardwareCapabilities? = null

    internal fun findQnnLibraries(nativeDir: String?): Map<String, String> {
        val libs = listOf("libQnnHtp.so", "libQnnSystem.so", "libQnnHtpPrepare.so")
        val searchDirs = buildList {
            if (!nativeDir.isNullOrBlank()) add(nativeDir)
            add("/vendor/lib64")
            add("/vendor/lib64/egl")
            add("/odm/lib64")
            add("/system/vendor/lib64")
        }
        val found = linkedMapOf<String, String>()
        for (lib in libs) {
            for (dir in searchDirs) {
                val f = File(dir, lib)
                if (f.exists()) {
                    found[lib] = f.absolutePath
                    break
                }
            }
        }
        return found
    }

    internal fun isQualcommDevice(): Boolean {
        val socManuf = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MANUFACTURER.orEmpty()
        } else ""
        val socModel = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            Build.SOC_MODEL.orEmpty()
        } else ""
        val combined = "$socManuf $socModel ${Build.HARDWARE} ${Build.BOARD}".lowercase()
        return combined.contains("qti") ||
            combined.contains("qualcomm") ||
            combined.contains("qcom") ||
            combined.contains("snapdragon") ||
            combined.contains("sm8") ||
            combined.contains("sm7")
    }

    actual fun detectCapabilities(): PlatformHardwareCapabilities {
        cachedCapabilities?.let { return it }

        val ctx = AndroidContextHolder.appContext
        val cpuCores = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)
        val abis = Build.SUPPORTED_ABIS.joinToString(", ")
        val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manuf = Build.SOC_MANUFACTURER.takeIf { it != Build.UNKNOWN && it.isNotBlank() }
            val model = Build.SOC_MODEL.takeIf { it != Build.UNKNOWN && it.isNotBlank() }
            listOfNotNull(manuf, model).joinToString(" ").ifBlank { Build.HARDWARE }
        } else {
            Build.HARDWARE
        }

        val nativeDir = ctx?.applicationInfo?.nativeLibraryDir
        val hasAppQnn = nativeDir != null && File(nativeDir, "libQnnHtp.so").exists()
        val hasAnyQnn = findQnnLibraries(nativeDir).containsKey("libQnnHtp.so")
        val hasNnapi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1
        val qualcomm = isQualcommDevice()

        val sherpaVer = runCatching { VersionInfo.version }.getOrDefault("2.0.3")
        val ortVer = runCatching { VersionInfo.onnxruntimeVersion }.getOrDefault("unknown")

        val providers = buildList {
            add("cpu")
            add("xnnpack")
            if (hasNnapi) add("nnapi")
            if (hasAppQnn) add("qnn")
        }

        return PlatformHardwareCapabilities(
            platformName = "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})",
            cpuDescription = "$soc [$abis] ($cpuCores cores)",
            cpuCores = cpuCores,
            gpuAvailable = hasNnapi,
            gpuDescription = if (hasNnapi) "Android NNAPI (GPU/NPU/DSP delegate)" else "NNAPI requires Android 8.1+",
            npuAvailable = hasAppQnn || hasNnapi,
            npuDescription = when {
                hasAppQnn -> "Qualcomm QNN HTP NPU (libQnnHtp.so bundled) + Android NNAPI"
                qualcomm && hasAnyQnn -> "Qualcomm SoC + vendor QNN found (APK missing libQnnHtp.so; using NNAPI NPU/DSP)"
                qualcomm -> "Qualcomm SoC ($soc) — Android NNAPI NPU/DSP (add libQnnHtp.so for direct QNN)"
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
                        notes = if (targetProvider == "qnn") {
                            "Qualcomm QNN HTP NPU (for QNN .so/.bin models; ONNX models route via NNAPI)"
                        } else {
                            "Android NNAPI NPU/DSP delegate"
                        }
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

    actual suspend fun verifyHardwareAcceleration(
        model: AsrModelInfo?,
        storageProvider: ModelStorageProvider?
    ): HardwareVerificationReport {
        val caps = detectCapabilities()
        val ctx = AndroidContextHolder.appContext
        val nativeDir = ctx?.applicationInfo?.nativeLibraryDir
        val foundQnn = findQnnLibraries(nativeDir)
        val hasAppQnnHtp = !nativeDir.isNullOrBlank() && File(nativeDir, "libQnnHtp.so").exists()
        val hasNnapi = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1
        val qualcomm = isQualcommDevice()

        val checks = mutableListOf<String>()
        checks.add("SoC: ${caps.cpuDescription} (Qualcomm=$qualcomm)")
        checks.add("ORT=${caps.ortVersion}, Sherpa=${caps.sherpaVersion}")
        checks.add("App nativeLibraryDir: ${nativeDir ?: "null (context missing)"}")
        checks.add(
            if (foundQnn.isNotEmpty()) {
                "QNN libraries discovered: ${foundQnn.entries.joinToString { "${it.key}@${it.value}" }}"
            } else {
                "QNN libraries NOT found (no libQnnHtp.so in APK jniLibs or /vendor/lib64)"
            }
        )

        var qnnLoadable = false
        if (hasAppQnnHtp) {
            val adsp = "$nativeDir;/vendor/dsp/cdsp;/vendor/lib/rfsa/adsp;/dsp"
            val adspOk = runCatching {
                OfflineRecognizer.prependAdspLibraryPath(adsp)
                OnlineRecognizer.prependAdspLibraryPath(adsp)
                true
            }.getOrDefault(false)
            qnnLoadable = runCatching {
                System.loadLibrary("QnnHtp")
                true
            }.getOrDefault(false)
            checks.add("ADSP_LIBRARY_PATH updated=$adspOk, dlopen(libQnnHtp.so)=$qnnLoadable")
        }

        var activeProvider = if (hasNnapi) "nnapi" else "cpu"
        var probeSucceeded = false
        var fallbackOccurred = false

        if (model != null && storageProvider != null &&
            storageProvider.areExpectedFilesPresent(model.dirName, model.expectedFiles)
        ) {
            val modelDir = File(storageProvider.getModelDirectoryPath(model.dirName))
            val qnnArtifactFiles = modelDir.walkTopDown()
                .filter { it.isFile && (it.extension == "bin" || it.extension == "so") }
                .map { it.name }
                .toList()
            checks.add(
                if (qnnArtifactFiles.isNotEmpty()) {
                    "Model '${model.name}' QNN artifacts: ${qnnArtifactFiles.joinToString()}"
                } else {
                    "Model '${model.name}' uses ONNX (.onnx) files (no QNN .so/.bin context binaries)"
                }
            )

            val probeAttempt = runCatching {
                val eng = PlatformEngineFactory.createAsrEngine(
                    model = model,
                    storageProvider = storageProvider,
                    accelerator = HardwareAccelerator.NPU,
                    numThreads = 2
                )
                val info = eng.hardwareInfo
                eng.release()
                info
            }

            probeAttempt.onSuccess { info ->
                activeProvider = info?.activeProvider ?: "cpu"
                fallbackOccurred = info?.fallbackOccurred ?: false
                probeSucceeded = activeProvider == "qnn" || activeProvider == "nnapi"
                checks.add(
                    "Live NPU engine probe: provider=$activeProvider, fallback=$fallbackOccurred, notes=${info?.notes.orEmpty()}"
                )
            }.onFailure { err ->
                checks.add("Live NPU engine probe failed: ${err.message}")
            }
        } else {
            checks.add("No downloaded ASR model selected for live NPU probe; ran library & SoC inspection only.")
            probeSucceeded = qnnLoadable || hasNnapi
        }

        val summary = when {
            activeProvider == "qnn" && probeSucceeded && !fallbackOccurred ->
                "VERIFIED: Running actively on Qualcomm QNN HTP NPU!"
            hasAppQnnHtp && qnnLoadable ->
                "QNN HTP library is loaded on device, but active model uses ONNX (provider=$activeProvider). Supply QNN .so/.bin model for direct QNN."
            qualcomm && hasNnapi && activeProvider == "nnapi" && !fallbackOccurred ->
                "Qualcomm SoC active via Android NNAPI ($activeProvider). libQnnHtp.so not bundled in APK jniLibs for direct QNN."
            hasNnapi ->
                "NNAPI available; active probe provider=$activeProvider (fallback=$fallbackOccurred). Bundle libQnnHtp.so + QNN .so/.bin model for QNN."
            else ->
                "Running on CPU only ($activeProvider)."
        }

        return HardwareVerificationReport(
            platformName = caps.platformName,
            socDescription = caps.cpuDescription,
            qnnSupportedOnDevice = qualcomm && (hasAppQnnHtp || foundQnn.containsKey("libQnnHtp.so")),
            qnnBackendLibsPresent = hasAppQnnHtp && qnnLoadable,
            nnapiAvailable = hasNnapi,
            verifiedProvider = activeProvider,
            probeSucceeded = probeSucceeded,
            fallbackOccurred = fallbackOccurred,
            checks = checks,
            summary = summary
        )
    }
}
