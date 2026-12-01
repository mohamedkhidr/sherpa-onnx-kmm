package transcription.model

import kotlinx.serialization.Serializable

@Serializable
enum class TranscriptionMode {
    FILE_TRANSCRIPTION,
    REALTIME_DICTATION,
    MEETING
}

@Serializable
enum class TranscriptionEngineType {
    AUTO_ROUTER,      // Parakeet for English/Euro, SenseVoice for Cantonese/CJK, Whisper for multilingual
    WHISPER_ONNX,     // Force Whisper ONNX
    PARAKEET_ONNX,    // Force Parakeet ONNX
    SENSE_VOICE_ONNX, // Force SenseVoice ONNX
    ONLINE_STREAMING, // Force native streaming OnlineRecognizer
    CLOUD_API         // Force Cloud API (OpenAI, Supabase, Deepgram, AssemblyAI)
}

@Serializable
enum class CloudProvider {
    NONE,
    OPENAI_WHISPER,
    SUPABASE_EDGE,
    DEEPGRAM,
    ASSEMBLY_AI
}

@Serializable
enum class HardwareAccelerator(val label: String) {
    AUTO("Auto"),
    CPU("CPU"),
    GPU("GPU"),
    NPU("NPU")
}

@Serializable
data class HardwareExecutionInfo(
    val requestedAccelerator: HardwareAccelerator = HardwareAccelerator.AUTO,
    val requestedProvider: String = "cpu",
    val activeAccelerator: HardwareAccelerator = HardwareAccelerator.CPU,
    val activeProvider: String = "cpu",
    val deviceSummary: String = "CPU",
    val sherpaVersion: String = "",
    val ortVersion: String = "",
    val threadsUsed: Int = 2,
    val fallbackOccurred: Boolean = false,
    val notes: String = ""
) {
    fun shortBadge(): String {
        val fb = if (fallbackOccurred) " (fallback)" else ""
        return "${activeAccelerator.label} • ${activeProvider.uppercase()}$fb"
    }
}

@Serializable
enum class RealtimeStrategyType(
    val title: String,
    val shortName: String,
    val description: String
) {
    VAD_REDECODING(
        title = "VAD Re-decoding",
        shortName = "VAD",
        description = "Silero VAD-gated utterance capture with periodic interim decode and pause finalization."
    ),
    LOCAL_AGREEMENT(
        title = "Local Agreement (N=2)",
        shortName = "Local Agreement",
        description = "Commits prefix words once 2 consecutive decodes agree; minimizes flicker on Whisper."
    ),
    SLIDING_WINDOW(
        title = "Sliding Window",
        shortName = "Sliding Window",
        description = "Decodes fixed 2.0s windows with 1.5s hop regardless of pauses."
    ),
    NATIVE_STREAMING(
        title = "Native Streaming",
        shortName = "Native Stream",
        description = "Forward-only O(N) streaming Zipformer/Paraformer or monotonic Parakeet chunking."
    )
}

@Serializable
enum class TranscriptionErrorType {
    INITIALIZATION_FAILED,
    AUDIO_DECODE_FAILED,
    NETWORK_ERROR,
    UNAUTHORIZED,
    RATE_LIMITED,
    UNSUPPORTED_LANGUAGE,
    OUT_OF_MEMORY,
    CANCELLED,
    UNKNOWN
}

@Serializable
data class TimestampedWord(
    val start: Float,
    val end: Float,
    val text: String
)

@Serializable
data class TranscriptionSegment(
    val startMs: Long,
    val endMs: Long,
    val text: String,
    val speaker: String? = null,
    val speakerConfidence: Float? = null
)

@Serializable
data class TranscriptLine(
    val index: Int,
    val startTimeSec: Float,
    val endTimeSec: Float,
    val text: String,
    val speaker: String? = null
) {
    fun formatTimestamp(): String {
        val startMin = (startTimeSec / 60).toInt().toString().padStart(2, '0')
        val startSec = (startTimeSec % 60).toInt().toString().padStart(2, '0')
        val endMin = (endTimeSec / 60).toInt().toString().padStart(2, '0')
        val endSec = (endTimeSec % 60).toInt().toString().padStart(2, '0')
        return "[$startMin:$startSec - $endMin:$endSec]"
    }
}

@Serializable
data class AudioMetadata(
    val fileName: String,
    val durationSeconds: Float,
    val sampleRate: Int,
    val channels: Int,
    val mimeType: String = "audio/wav"
)

@Serializable
data class DiarizedSegment(
    val startSec: Float,
    val endSec: Float,
    val speakerId: Int,
    val speakerLabel: String,
    val confidence: Float = -2f,
    val text: String = ""
)

@Serializable
data class SpeakerProfile(
    val name: String,
    val sampleCount: Int = 1,
    val embeddingDim: Int = 0,
    val embeddings: List<List<Float>> = emptyList()
)

@Serializable
data class SpeakerIdentificationResult(
    val matchedName: String?,
    val isMatch: Boolean,
    val threshold: Float,
    val latencyMs: Long,
    val hardwareInfo: HardwareExecutionInfo? = null
)

@Serializable
data class LanguageDetectionResult(
    val languageCode: String,
    val displayName: String,
    val latencyMs: Long,
    val hardwareInfo: HardwareExecutionInfo? = null
)

data class SpeechEnhancementResult(
    val enhancedSamples: FloatArray,
    val sampleRate: Int,
    val processingTimeMs: Long,
    val rtf: Float,
    val inputRmsDb: Float,
    val outputRmsDb: Float,
    val hardwareInfo: HardwareExecutionInfo? = null
)

@Serializable
data class BenchmarkRunResult(
    val id: String,
    val label: String,
    val modelId: String,
    val modelName: String,
    val hardwareRequested: HardwareAccelerator,
    val hardwareActual: HardwareAccelerator,
    val providerUsed: String,
    val vadEnabled: Boolean,
    val enhancementEnabled: Boolean,
    val strategy: String,
    val audioDurationSec: Float,
    val initTimeMs: Long,
    val processingTimeMs: Long,
    val rtf: Float,
    val speedupX: Float,
    val memoryDeltaMB: Float,
    val detectedLanguage: String?,
    val wordCount: Int,
    val transcriptPreview: String,
    val fallbackOccurred: Boolean = false,
    val hardwareNotes: String = "",
    val error: String? = null
)

sealed class TranscriptionResult {
    data class Success(
        val fullText: String,
        val lines: List<TranscriptLine>,
        val segments: List<TranscriptionSegment>,
        val detectedLanguage: String?,
        val audioDurationSec: Float,
        val processingTimeMs: Long,
        val rtf: Float,
        val engineUsed: String,
        val hardwareInfo: HardwareExecutionInfo? = null,
        val diarizedSegments: List<DiarizedSegment> = emptyList(),
        val enhancementTimeMs: Long = 0L
    ) : TranscriptionResult()

    data class Interim(
        val confirmedText: String,
        val inProgressText: String,
        val latestWords: List<TimestampedWord> = emptyList(),
        val detectedLanguage: String? = null,
        val hardwareInfo: HardwareExecutionInfo? = null,
        val isSpeechActive: Boolean = false,
        val lastDecodeMs: Long = 0L,
        val debugInfo: String = ""
    ) : TranscriptionResult() {
        val fullInterimText: String
            get() = if (inProgressText.isBlank()) confirmedText else "$confirmedText $inProgressText".trim()
    }

    data class Error(
        val message: String,
        val errorType: TranscriptionErrorType,
        val cause: Throwable? = null
    ) : TranscriptionResult()
}
