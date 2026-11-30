package transcription.audio

/**
 * Multiplatform real-time 16kHz mono PCM microphone capture.
 * Android: AudioRecord
 * Windows/JVM: javax.sound.sampled TargetDataLine
 */
expect class RealtimeAudioRecorder() {
    fun hasPermission(): Boolean
    fun start(
        sampleRate: Int = 16000,
        chunkDurationMs: Int = 100,
        onSamples: (FloatArray) -> Unit,
        onError: (String) -> Unit = {}
    )
    fun stop()
    fun isRecording(): Boolean
}
