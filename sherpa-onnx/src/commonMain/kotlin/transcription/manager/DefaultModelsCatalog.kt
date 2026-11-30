package transcription.manager

/**
 * Built-in catalog of Sherpa-ONNX ASR, Streaming, VAD, SLID, Speech Enhancement,
 * Speaker Diarization, and Speaker Identification models.
 */
object DefaultModelsCatalog {

    val PARAKEET_TDT_110M = AsrModelInfo(
        id = "parakeet-tdt-110m",
        name = "NVIDIA Parakeet-TDT 110M (EN)",
        description = "Ultra-fast English CTC/TDT ASR (~0.02x RTF, minimal memory)",
        engineType = ModelEngineType.PARAKEET,
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8.tar.bz2",
        dirName = "sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8",
        sizeMB = 99.5f,
        supportedLanguages = listOf("en"),
        expectedFiles = listOf("model.int8.onnx", "tokens.txt"),
        isArchive = true,
        isDefault = true
    )

    val PARAKEET_TDT_0_6B_V2 = AsrModelInfo(
        id = "parakeet-tdt-0.6b-v2",
        name = "NVIDIA Parakeet-TDT 0.6B v2 (EN)",
        description = "High-accuracy English Transducer ASR with word timestamps",
        engineType = ModelEngineType.PARAKEET,
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8.tar.bz2",
        dirName = "sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8",
        sizeMB = 460.1f,
        supportedLanguages = listOf("en"),
        expectedFiles = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
        isArchive = true
    )

    val PARAKEET_TDT_0_6B_V3_EURO = AsrModelInfo(
        id = "parakeet-tdt-0.6b-v3-euro",
        name = "NVIDIA Parakeet-TDT 0.6B v3 (EN + 24 Euro)",
        description = "Multilingual Parakeet supporting English and 24 European languages (FR, DE, ES, IT, PT, PL, NL, etc.)",
        engineType = ModelEngineType.PARAKEET,
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8.tar.bz2",
        dirName = "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
        sizeMB = 465.0f,
        supportedLanguages = listOf(
            "bg", "hr", "cs", "da", "nl", "en", "et", "fi", "fr", "de",
            "el", "hu", "it", "lv", "lt", "mt", "pl", "pt", "ro", "sk",
            "sl", "es", "sv", "ru", "uk"
        ),
        expectedFiles = listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
        isArchive = true
    )

    val WHISPER_TINY = AsrModelInfo(
        id = "whisper-tiny-onnx",
        name = "Whisper Tiny Multilingual ONNX",
        description = "Fast, compact multilingual ASR (99+ languages: Arabic, Asian, Euro, etc.)",
        engineType = ModelEngineType.WHISPER,
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2",
        dirName = "sherpa-onnx-whisper-tiny",
        sizeMB = 110.8f,
        supportedLanguages = listOf("*"),
        expectedFiles = listOf("tiny-tokens.txt"),
        isArchive = true,
        isDefault = true
    )

    val WHISPER_BASE = AsrModelInfo(
        id = "whisper-base-onnx",
        name = "Whisper Base Multilingual ONNX",
        description = "Balanced accuracy & speed for 99+ languages",
        engineType = ModelEngineType.WHISPER,
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-base.tar.bz2",
        dirName = "sherpa-onnx-whisper-base",
        sizeMB = 197.9f,
        supportedLanguages = listOf("*"),
        expectedFiles = listOf("base-tokens.txt"),
        isArchive = true
    )

    val WHISPER_SMALL = AsrModelInfo(
        id = "whisper-small-onnx",
        name = "Whisper Small Multilingual ONNX",
        description = "High accuracy multilingual model for complex vocabulary and noisy audio",
        engineType = ModelEngineType.WHISPER,
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-small.tar.bz2",
        dirName = "sherpa-onnx-whisper-small",
        sizeMB = 609.8f,
        supportedLanguages = listOf("*"),
        expectedFiles = listOf("small-tokens.txt"),
        isArchive = true
    )

    val SENSE_VOICE_CANTONESE = AsrModelInfo(
        id = "sense-voice-cantonese",
        name = "SenseVoice Cantonese / CJK",
        description = "Dedicated high-accuracy, ultra-fast ASR for Cantonese (yue / zh-HK), Mandarin, English, Japanese & Korean",
        engineType = ModelEngineType.SENSE_VOICE,
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09.tar.bz2",
        dirName = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2025-09-09",
        sizeMB = 158.1f,
        supportedLanguages = listOf("yue", "zh-hk", "zh_hk", "cantonese", "zh", "en", "ja", "ko"),
        expectedFiles = listOf("model.int8.onnx", "tokens.txt"),
        isArchive = true,
        pinnedLanguage = "yue",
        isDefault = true
    )

    val STREAMING_ZIPFORMER_EN = AsrModelInfo(
        id = "streaming-zipformer-en-20m",
        name = "Streaming Zipformer 20M (EN)",
        description = "Native O(N) forward-only real-time streaming English Transducer",
        engineType = ModelEngineType.ONLINE_STREAMING,
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-en-20M-2023-02-17.tar.bz2",
        dirName = "sherpa-onnx-streaming-zipformer-en-20M-2023-02-17",
        sizeMB = 63.0f,
        supportedLanguages = listOf("en"),
        expectedFiles = listOf("tokens.txt"),
        isArchive = true
    )

    val SILERO_VAD = AsrModelInfo(
        id = "silero-vad",
        name = "Silero Neural VAD v4",
        description = "Real-time voice activity detection & silence pause endpointing",
        engineType = ModelEngineType.VAD,
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx",
        dirName = "silero-vad",
        sizeMB = 0.61f,
        supportedLanguages = listOf("*"),
        expectedFiles = listOf("silero_vad.onnx"),
        isArchive = false,
        isDefault = true
    )

    val WHISPER_SLID_TINY = AsrModelInfo(
        id = "whisper-slid-tiny",
        name = "Whisper SLID Tiny (Language ID)",
        description = "Spoken language identification across 99 languages",
        engineType = ModelEngineType.SLID,
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-tiny.tar.bz2",
        dirName = "sherpa-onnx-whisper-tiny",
        sizeMB = 110.8f,
        supportedLanguages = listOf("*"),
        expectedFiles = listOf("tiny-tokens.txt"),
        isArchive = true,
        isDefault = true
    )

    val GTCRN_SPEECH_ENHANCER = AsrModelInfo(
        id = "gtcrn-speech-denoiser",
        name = "GTCRN Speech Enhancer (16kHz)",
        description = "Ultra-lightweight neural background noise suppression & speech enhancement",
        engineType = ModelEngineType.SPEECH_ENHANCEMENT,
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speech-enhancement-models/gtcrn_simple.onnx",
        dirName = "gtcrn-speech-denoiser",
        sizeMB = 0.55f,
        supportedLanguages = listOf("*"),
        expectedFiles = listOf("gtcrn_simple.onnx"),
        isArchive = false,
        isDefault = true
    )

    val PYANNOTE_SEGMENTATION_3 = AsrModelInfo(
        id = "pyannote-segmentation-3.0",
        name = "Pyannote Speaker Segmentation 3.0",
        description = "Speaker change & turn segmentation model for offline speaker diarization",
        engineType = ModelEngineType.DIARIZATION_SEGMENTATION,
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-segmentation-models/sherpa-onnx-pyannote-segmentation-3-0.tar.bz2",
        dirName = "sherpa-onnx-pyannote-segmentation-3-0",
        sizeMB = 5.7f,
        supportedLanguages = listOf("*"),
        expectedFiles = listOf("model.onnx"),
        isArchive = true,
        isDefault = true
    )

    val SPEAKER_3DSPEAKER_ERES2NET = AsrModelInfo(
        id = "3dspeaker-eres2net-base",
        name = "3D-Speaker ERes2Net Embedding",
        description = "Speaker voiceprint embedding model for diarization clustering & speaker identification",
        engineType = ModelEngineType.SPEAKER_EMBEDDING,
        url = "https://github.com/k2-fsa/sherpa-onnx/releases/download/speaker-recongition-models/3dspeaker_speech_eres2net_base_sv_zh-cn_3dspeaker_16k.onnx",
        dirName = "3dspeaker-eres2net-base",
        sizeMB = 38.0f,
        supportedLanguages = listOf("*"),
        expectedFiles = listOf("3dspeaker_speech_eres2net_base_sv_zh-cn_3dspeaker_16k.onnx"),
        isArchive = false,
        isDefault = true
    )

    val ALL_MODELS = listOf(
        PARAKEET_TDT_110M,
        PARAKEET_TDT_0_6B_V2,
        PARAKEET_TDT_0_6B_V3_EURO,
        WHISPER_TINY,
        WHISPER_BASE,
        WHISPER_SMALL,
        SENSE_VOICE_CANTONESE,
        STREAMING_ZIPFORMER_EN,
        SILERO_VAD,
        WHISPER_SLID_TINY,
        GTCRN_SPEECH_ENHANCER,
        PYANNOTE_SEGMENTATION_3,
        SPEAKER_3DSPEAKER_ERES2NET
    )

    fun getModelByIdOrFileName(query: String): AsrModelInfo? {
        val q = query.trim().lowercase()
        return ALL_MODELS.find {
            it.id.equals(q, ignoreCase = true) ||
                it.name.equals(q, ignoreCase = true) ||
                it.dirName.equals(q, ignoreCase = true) ||
                it.fileName.equals(q, ignoreCase = true)
        }
    }
}
