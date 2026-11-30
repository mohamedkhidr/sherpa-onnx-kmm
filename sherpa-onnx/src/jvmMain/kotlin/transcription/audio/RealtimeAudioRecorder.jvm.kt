package transcription.audio

import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread

actual class RealtimeAudioRecorder actual constructor() {
    @Volatile
    private var recording = false
    private var line: TargetDataLine? = null
    private var worker: Thread? = null

    actual fun hasPermission(): Boolean = true

    actual fun start(
        sampleRate: Int,
        chunkDurationMs: Int,
        onSamples: (FloatArray) -> Unit,
        onError: (String) -> Unit
    ) {
        if (recording) return
        try {
            val format = AudioFormat(
                AudioFormat.Encoding.PCM_SIGNED,
                sampleRate.toFloat(),
                16,
                1,
                2,
                sampleRate.toFloat(),
                false
            )
            val info = DataLine.Info(TargetDataLine::class.java, format)
            if (!AudioSystem.isLineSupported(info)) {
                onError("16kHz mono PCM microphone capture is not supported by the system audio device.")
                return
            }
            val targetLine = AudioSystem.getLine(info) as TargetDataLine
            val samplesPerChunk = ((sampleRate * chunkDurationMs) / 1000).coerceAtLeast(512)
            val bufferBytes = samplesPerChunk * 2

            targetLine.open(format, bufferBytes * 4)
            targetLine.start()
            line = targetLine
            recording = true

            worker = thread(start = true, isDaemon = true, name = "SherpaMicCapture") {
                val byteBuf = ByteArray(bufferBytes)
                val shortBuf = ShortArray(samplesPerChunk)
                try {
                    while (recording) {
                        val bytesRead = targetLine.read(byteBuf, 0, byteBuf.size)
                        if (bytesRead > 0) {
                            val count = bytesRead / 2
                            ByteBuffer.wrap(byteBuf, 0, count * 2)
                                .order(ByteOrder.LITTLE_ENDIAN)
                                .asShortBuffer()
                                .get(shortBuf, 0, count)
                            val floats = FloatArray(count) { i -> shortBuf[i] / 32768.0f }
                            onSamples(floats)
                        }
                    }
                } catch (e: Exception) {
                    if (recording) onError(e.message ?: "Microphone capture error")
                }
            }
        } catch (e: Exception) {
            recording = false
            onError(e.message ?: "Failed to open microphone")
        }
    }

    actual fun stop() {
        recording = false
        try {
            line?.stop()
            line?.close()
        } catch (_: Exception) {}
        line = null
        worker = null
    }

    actual fun isRecording(): Boolean = recording
}
