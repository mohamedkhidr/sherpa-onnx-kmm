package transcription.audio

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import platform.AVFAudio.AVAudioConverter
import platform.AVFAudio.AVAudioConverterInputStatus_HaveData
import platform.AVFAudio.AVAudioConverterInputStatus_NoDataNow
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioPCMFormatFloat32
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryRecord
import platform.AVFAudio.AVAudioSessionModeMeasurement
import platform.AVFAudio.setActive

internal expect fun configureAppleAudioSession(activate: Boolean): Boolean

@OptIn(ExperimentalForeignApi::class)
actual class RealtimeAudioRecorder actual constructor() {
    private var recording = false
    private var audioEngine: AVAudioEngine? = null

    actual fun hasPermission(): Boolean = true

    actual fun start(
        sampleRate: Int,
        chunkDurationMs: Int,
        onSamples: (FloatArray) -> Unit,
        onError: (String) -> Unit
    ) {
        if (recording) return
        try {
            if (!configureAppleAudioSession(true)) {
                onError("Microphone permission or AVAudioSession activation failed.")
                return
            }

            val engine = AVAudioEngine()
            val inputNode = engine.inputNode
            val inputFormat = inputNode.outputFormatForBus(0u)
            val targetFormat = AVAudioFormat(
                commonFormat = AVAudioPCMFormatFloat32,
                sampleRate = sampleRate.toDouble(),
                channels = 1u,
                interleaved = false
            )
            val converter = AVAudioConverter(fromFormat = inputFormat, toFormat = targetFormat)
            val ratio = sampleRate.toDouble() / inputFormat.sampleRate.coerceAtLeast(1.0)

            val bufferFrames = ((inputFormat.sampleRate * chunkDurationMs) / 1000.0).toUInt().coerceAtLeast(512u)
            inputNode.installTapOnBus(bus = 0u, bufferSize = bufferFrames, format = inputFormat) { buffer, _ ->
                if (!recording || buffer == null) return@installTapOnBus
                val outCap = ((buffer.frameLength.toDouble() * ratio) + 64.0).toUInt()
                val outBuf = AVAudioPCMBuffer(pCMFormat = targetFormat, frameCapacity = outCap)
                var provided = false
                converter.convertToBuffer(outBuf, error = null) { _, outStatus ->
                    if (!provided) {
                        provided = true
                        outStatus?.let { it.pointed.value = AVAudioConverterInputStatus_HaveData }
                        buffer
                    } else {
                        outStatus?.let { it.pointed.value = AVAudioConverterInputStatus_NoDataNow }
                        null
                    }
                }
                val chData = outBuf.floatChannelData ?: return@installTapOnBus
                val ptr = chData[0] ?: return@installTapOnBus
                val count = outBuf.frameLength.toInt()
                if (count > 0) {
                    val floats = FloatArray(count) { i -> ptr[i] }
                    onSamples(floats)
                }
            }

            engine.prepare()
            engine.startAndReturnError(null)
            audioEngine = engine
            recording = true
        } catch (e: Exception) {
            recording = false
            onError(e.message ?: "Failed to start Apple AVAudioEngine")
        }
    }

    actual fun stop() {
        recording = false
        try {
            audioEngine?.inputNode?.removeTapOnBus(0u)
            audioEngine?.stop()
        } catch (_: Exception) {}
        audioEngine = null
        configureAppleAudioSession(false)
    }

    actual fun isRecording(): Boolean = recording
}
