package transcription.manager

import kotlinx.serialization.Serializable

@Serializable
enum class ModelEngineType {
    PARAKEET,                  // Fast monotonic ASR (English & European languages)
    WHISPER,                   // Multilingual autoregressive ASR (99+ languages)
    SENSE_VOICE,               // Ultra-fast non-autoregressive ASR (Cantonese, Mandarin, English, Japanese, Korean)
    ONLINE_STREAMING,          // Forward-only streaming Zipformer/Transducer
    VAD,                       // Voice Activity Detection (Silero VAD)
    SLID,                      // Spoken Language Identification (Whisper SLID)
    SPEECH_ENHANCEMENT,        // Speech Denoiser (GTCRN / DPDFNet)
    DIARIZATION_SEGMENTATION,  // Pyannote speaker segmentation 3.0
    SPEAKER_EMBEDDING          // Speaker embedding extractor (3D-Speaker ERes2Net / NeMo TitaNet)
}

@Serializable
data class AsrModelInfo(
    val id: String,
    val name: String,
    val description: String,
    val engineType: ModelEngineType,
    val url: String,
    val dirName: String,
    val sizeMB: Float,
    val supportedLanguages: List<String> = listOf("en"),
    val expectedFiles: List<String> = emptyList(),
    val isArchive: Boolean = false,
    val isDefault: Boolean = false,
    val pinnedLanguage: String? = null,
    val extraMetadata: Map<String, String> = emptyMap()
) {
    val fileName: String
        get() = url.substringAfterLast("/")

    fun supportsLanguage(lang: String): Boolean {
        if (supportedLanguages.contains("*") || supportedLanguages.contains("all")) return true
        return supportedLanguages.any { it.equals(lang, ignoreCase = true) }
    }
}
