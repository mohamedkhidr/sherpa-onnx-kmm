package com.khidrew.transcription.platform

/**
 * Platform audio/media decoder owned by the host platform layer (:shared / app),
 * kept completely outside the :sherpa-onnx inference module.
 */
interface AudioDecoder {
    suspend fun decodeToFloatArray(filePath: String, targetSampleRate: Int = 16000): FloatArray

    suspend fun decodeStreaming(
        filePath: String,
        targetSampleRate: Int = 16000,
        onChunk: suspend (chunk: FloatArray, totalAudioSec: Float) -> Unit
    )
}

class DelegatingAudioDecoder(
    private val onDecodeToFloatArray: suspend (filePath: String, targetSampleRate: Int) -> FloatArray,
    private val onDecodeStreaming: suspend (
        filePath: String,
        targetSampleRate: Int,
        onChunk: suspend (chunk: FloatArray, totalAudioSec: Float) -> Unit
    ) -> Unit
) : AudioDecoder {

    override suspend fun decodeToFloatArray(filePath: String, targetSampleRate: Int): FloatArray =
        onDecodeToFloatArray(filePath, targetSampleRate)

    override suspend fun decodeStreaming(
        filePath: String,
        targetSampleRate: Int,
        onChunk: suspend (chunk: FloatArray, totalAudioSec: Float) -> Unit
    ) = onDecodeStreaming(filePath, targetSampleRate, onChunk)
}

expect fun createPlatformAudioDecoder(): AudioDecoder
