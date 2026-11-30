package transcription

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import transcription.model.TranscriptionResult

/**
 * Compatibility wrapper around [UnifiedTranscriber].
 * Audio file decoding is delegated externally via [decodeFileStreaming] or passed directly
 * as PCM samples to [startWithSamples].
 */
class WhisperCompatTranscriber(
    private val unifiedTranscriber: UnifiedTranscriber,
    private val scope: CoroutineScope = CoroutineScope(Dispatchers.Default),
    private val decodeFileStreaming: (suspend (
        filePath: String,
        sampleRate: Int,
        emitChunk: suspend (FloatArray, Float) -> Unit
    ) -> Unit)? = null
) {
    private var isTranscribing = false
    private var activeJob: Job? = null

    fun doesModelExists(modelFileName: String): Boolean = true
    fun isValidModel(modelFileName: String): Boolean = true

    suspend fun initialize(modelFileName: String) {}

    suspend fun stop() {
        isTranscribing = false
        activeJob?.cancel()
    }

    suspend fun finish() = stop()

    fun hasRecordingPermission(): Boolean = true
    suspend fun requestRecordingPermission(): Boolean = true

    suspend fun start(
        filePath: String,
        language: String,
        onProgress: (Int) -> Unit,
        onNewSegment: (Long, Long, String) -> Unit,
        onComplete: () -> Unit,
        onError: () -> Unit
    ) {
        val decoder = decodeFileStreaming
        if (decoder == null) {
            onError()
            return
        }
        val fileName = filePath.substringAfterLast('/').substringAfterLast('\\')
        launchTranscription(onProgress, onNewSegment, onComplete, onError) { handleProgress, handleSegment ->
            unifiedTranscriber.transcribeAudioStream(
                fileName = fileName,
                language = language,
                onProgress = handleProgress,
                onSegment = handleSegment,
                streamAudio = { emitChunk ->
                    decoder(filePath, unifiedTranscriber.config.sampleRate, emitChunk)
                }
            )
        }
    }

    suspend fun startWithSamples(
        samples: FloatArray,
        fileName: String = "audio.wav",
        language: String,
        onProgress: (Int) -> Unit,
        onNewSegment: (Long, Long, String) -> Unit,
        onComplete: () -> Unit,
        onError: () -> Unit
    ) {
        launchTranscription(onProgress, onNewSegment, onComplete, onError) { handleProgress, handleSegment ->
            unifiedTranscriber.transcribeSamples(
                samples = samples,
                fileName = fileName,
                language = language,
                onProgress = handleProgress,
                onSegment = handleSegment
            )
        }
    }

    private fun launchTranscription(
        onProgress: (Int) -> Unit,
        onNewSegment: (Long, Long, String) -> Unit,
        onComplete: () -> Unit,
        onError: () -> Unit,
        block: suspend (
            onProgress: (Int, String) -> Unit,
            onSegment: (transcription.model.TranscriptionSegment, Int) -> Unit
        ) -> TranscriptionResult
    ) {
        isTranscribing = true
        activeJob = scope.launch {
            try {
                val result = block(
                    { progress, _ -> onProgress(progress) },
                    { segment, progress ->
                        if (isTranscribing) {
                            onProgress(progress)
                            onNewSegment(segment.startMs, segment.endMs, segment.text)
                        }
                    }
                )
                if (!isTranscribing) return@launch
                when (result) {
                    is TranscriptionResult.Success -> {
                        onProgress(100)
                        onComplete()
                    }
                    is TranscriptionResult.Error -> onError()
                    else -> {}
                }
            } catch (_: Exception) {
                onError()
            } finally {
                isTranscribing = false
            }
        }
    }
}
