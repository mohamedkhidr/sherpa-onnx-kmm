package transcription.audio

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import transcription.manager.AndroidContextHolder
import kotlin.concurrent.thread

actual class RealtimeAudioRecorder actual constructor() {
    @Volatile
    private var recording = false
    private var audioRecord: AudioRecord? = null
    private var worker: Thread? = null

    actual fun hasPermission(): Boolean {
        val ctx = AndroidContextHolder.appContext ?: return false
        return ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    actual fun start(
        sampleRate: Int,
        chunkDurationMs: Int,
        onSamples: (FloatArray) -> Unit,
        onError: (String) -> Unit
    ) {
        if (recording) return
        if (!hasPermission()) {
            onError("RECORD_AUDIO permission is required for microphone capture.")
            return
        }

        try {
            val minBytes = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            val samplesPerChunk = ((sampleRate * chunkDurationMs) / 1000).coerceAtLeast(512)
            val bufferBytes = maxOf(minBytes * 2, samplesPerChunk * 4)

            val recorder = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferBytes
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                onError("Failed to initialize AudioRecord at ${sampleRate}Hz.")
                return
            }

            audioRecord = recorder
            recording = true
            recorder.startRecording()

            worker = thread(start = true, isDaemon = true, name = "SherpaAndroidMic") {
                val shortBuf = ShortArray(samplesPerChunk)
                try {
                    while (recording) {
                        val read = recorder.read(shortBuf, 0, shortBuf.size)
                        if (read > 0) {
                            val floats = FloatArray(read) { i -> shortBuf[i] / 32768.0f }
                            onSamples(floats)
                        }
                    }
                } catch (e: Exception) {
                    if (recording) onError(e.message ?: "AudioRecord capture error")
                }
            }
        } catch (e: Exception) {
            recording = false
            onError(e.message ?: "Failed to start microphone")
        }
    }

    actual fun stop() {
        recording = false
        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null
        worker = null
    }

    actual fun isRecording(): Boolean = recording
}
