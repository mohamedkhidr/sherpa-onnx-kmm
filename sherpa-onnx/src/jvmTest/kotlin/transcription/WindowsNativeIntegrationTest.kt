package transcription

import kotlinx.coroutines.test.runTest
import transcription.benchmark.BenchmarkRunner
import transcription.benchmark.BenchmarkScenario
import transcription.engine.PlatformHardware
import transcription.manager.DefaultModelsCatalog
import transcription.manager.ModelManager
import transcription.manager.ModelStorageProvider
import transcription.model.HardwareAccelerator
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class TestJvmModelStorageProvider : ModelStorageProvider {
    private val rootDir = File(File(System.getProperty("user.home") ?: ".", ".transcription"), "asr_models").apply {
        mkdirs()
    }

    override fun getModelsRootDirectory(): String = rootDir.absolutePath

    override fun getModelDirectoryPath(dirName: String): String =
        File(rootDir, dirName).apply { mkdirs() }.absolutePath

    override fun doesFileExist(dirName: String, fileName: String): Boolean {
        val modelDir = File(getModelDirectoryPath(dirName))
        val direct = File(modelDir, fileName)
        if (direct.exists() && direct.length() > 0) return true
        val nested = File(File(modelDir, dirName), fileName)
        return nested.exists() && nested.length() > 0
    }

    override fun areExpectedFilesPresent(dirName: String, expectedFiles: List<String>): Boolean =
        if (expectedFiles.isEmpty()) File(getModelDirectoryPath(dirName)).listFiles()?.isNotEmpty() == true
        else expectedFiles.all { doesFileExist(dirName, it) }

    override fun deleteModelDirectory(dirName: String): Boolean =
        File(getModelDirectoryPath(dirName)).deleteRecursively()

    override fun getModelDiskSize(dirName: String): Long =
        File(getModelDirectoryPath(dirName)).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    override fun importLocalDirectory(sourcePath: String, targetDirName: String): Boolean {
        val src = File(sourcePath)
        if (!src.exists()) return false
        val dst = File(getModelDirectoryPath(targetDirName))
        if (src.isFile) src.copyTo(File(dst, src.name), overwrite = true)
        else src.copyRecursively(dst, overwrite = true)
        return true
    }

    override fun writeBytesToModelRoot(fileName: String, bytes: ByteArray): String {
        val file = File(rootDir, fileName)
        file.writeBytes(bytes)
        return file.absolutePath
    }
}

class WindowsNativeIntegrationTest {

    @Test
    fun testSherpaNativeLibraryAndHardwareCapabilitiesLoadOnWindows() = runTest {
        val caps = PlatformHardware.detectCapabilities()
        assertTrue(caps.cpuCores >= 1)
        assertTrue(caps.sherpaVersion.isNotBlank() && caps.sherpaVersion != "unknown")
        assertTrue(caps.ortVersion.isNotBlank() && caps.ortVersion != "unknown")
        assertTrue(caps.supportedProviders.contains("cpu"))
        val report = PlatformHardware.verifyHardwareAcceleration()
        assertTrue(report.checks.isNotEmpty())
        assertTrue(report.summary.isNotBlank())
    }

    @Test
    fun testRealParakeetSenseVoiceVadAndBenchmarkOnWindowsIfAssetsPresent() = runTest {
        val assetsRoot = File("D:\\other_projects\\sherpa-onnx\\android\\SherpaOnnxSimulateStreamingAsr\\app\\src\\main\\assets")
        val parakeetDir = File(assetsRoot, "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8")
        val senseVoiceDir = File(assetsRoot, "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09")
        val vadFile = File(assetsRoot, "silero_vad.onnx")
        val testWav = File(assetsRoot, "sherpa-onnx-whisper-small\\test_wavs\\0.wav")
        if (!parakeetDir.exists() || !senseVoiceDir.exists() || !vadFile.exists() || !testWav.exists()) {
            return@runTest
        }

        val storage = TestJvmModelStorageProvider()
        val manager = ModelManager(storage)
        assertTrue(manager.importLocalModelFolder(DefaultModelsCatalog.PARAKEET_TDT_0_6B_V3_EURO, parakeetDir.absolutePath))
        assertTrue(manager.importLocalModelFolder(DefaultModelsCatalog.SENSE_VOICE_CANTONESE, senseVoiceDir.absolutePath))
        assertTrue(manager.importLocalModelFolder(DefaultModelsCatalog.SILERO_VAD, vadFile.absolutePath))

        val samples = readPcm16WavSamples(testWav)
        val runner = BenchmarkRunner(manager)
        val results = runner.runSuite(
            samples = samples,
            sampleRate = 16000,
            scenarios = listOf(
                BenchmarkScenario(
                    id = "parakeet-v3-cpu",
                    label = "Parakeet v3 Euro • CPU",
                    model = DefaultModelsCatalog.PARAKEET_TDT_0_6B_V3_EURO,
                    accelerator = HardwareAccelerator.CPU,
                    numThreads = 2,
                    useVad = true,
                    language = "en"
                ),
                BenchmarkScenario(
                    id = "sensevoice-cpu",
                    label = "SenseVoice Cantonese/CJK • CPU",
                    model = DefaultModelsCatalog.SENSE_VOICE_CANTONESE,
                    accelerator = HardwareAccelerator.CPU,
                    numThreads = 2,
                    useVad = true,
                    language = "en"
                ),
                BenchmarkScenario(
                    id = "parakeet-v3-gpu",
                    label = "Parakeet v3 Euro • GPU",
                    model = DefaultModelsCatalog.PARAKEET_TDT_0_6B_V3_EURO,
                    accelerator = HardwareAccelerator.GPU,
                    numThreads = 2,
                    useVad = true,
                    language = "en"
                )
            ),
            vadModel = DefaultModelsCatalog.SILERO_VAD
        )

        println(BenchmarkRunner.exportMarkdown(results))
        assertEquals(3, results.size)
        assertTrue(results.all { it.error == null && it.transcriptPreview.isNotBlank() })
    }

    private fun readPcm16WavSamples(wavFile: File): FloatArray {
        val bytes = wavFile.readBytes()
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4)
            val size = buf.getInt(pos + 4)
            if (id == "data") {
                val start = pos + 8
                val count = size.coerceAtMost(bytes.size - start) / 2
                return FloatArray(count) { i -> buf.getShort(start + i * 2) / 32768.0f }
            }
            pos += 8 + size + (size and 1)
        }
        return FloatArray(0)
    }
}
