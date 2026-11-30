package com.khidrew.transcription.platform

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import transcription.audio.AudioResampler
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class AndroidAudioDecoder : AudioDecoder {

    override suspend fun decodeStreaming(
        filePath: String,
        targetSampleRate: Int,
        onChunk: suspend (chunk: FloatArray, totalAudioSec: Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists()) {
            throw IllegalArgumentException("Media file does not exist at $filePath")
        }

        val extractor = MediaExtractor()
        var codec: MediaCodec? = null

        try {
            extractor.setDataSource(filePath)

            var audioTrackIndex = -1
            var inputFormat: MediaFormat? = null

            for (i in 0 until extractor.trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: ""
                if (mime.startsWith("audio/")) {
                    audioTrackIndex = i
                    inputFormat = format
                    break
                }
            }

            if (audioTrackIndex < 0 || inputFormat == null) {
                throw IllegalArgumentException("No audio track found in media file $filePath")
            }

            extractor.selectTrack(audioTrackIndex)

            val mime = inputFormat.getString(MediaFormat.KEY_MIME) ?: ""
            val inSampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else 16000
            val channelCount = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT).coerceAtLeast(1)
            } else 1
            val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION)
            } else 0L
            val totalAudioSec = if (durationUs > 0) durationUs / 1_000_000.0f else 0.0f

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            val bufferInfo = MediaCodec.BufferInfo()
            var isInputEOS = false
            var isOutputEOS = false
            val timeoutUs = 10000L

            while (!isOutputEOS) {
                if (!isInputEOS) {
                    val inIndex = codec.dequeueInputBuffer(timeoutUs)
                    if (inIndex >= 0) {
                        val inputBuffer: ByteBuffer? = codec.getInputBuffer(inIndex)
                        if (inputBuffer != null) {
                            val sampleSize = extractor.readSampleData(inputBuffer, 0)
                            if (sampleSize < 0) {
                                codec.queueInputBuffer(inIndex, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                isInputEOS = true
                            } else {
                                codec.queueInputBuffer(inIndex, 0, sampleSize, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                        }
                    }
                }

                var outIndex = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
                while (outIndex >= 0) {
                    val outputBuffer: ByteBuffer? = codec.getOutputBuffer(outIndex)
                    if (outputBuffer != null && bufferInfo.size > 0) {
                        outputBuffer.position(bufferInfo.offset)
                        outputBuffer.limit(bufferInfo.offset + bufferInfo.size)
                        outputBuffer.order(ByteOrder.LITTLE_ENDIAN)

                        val shortCount = bufferInfo.size / 2
                        val tempShorts = ShortArray(shortCount)
                        outputBuffer.asShortBuffer().get(tempShorts)

                        val monoCount = shortCount / channelCount
                        if (monoCount > 0) {
                            val chunkFloats = FloatArray(monoCount)
                            if (channelCount == 1) {
                                for (i in 0 until monoCount) {
                                    chunkFloats[i] = tempShorts[i] / 32768.0f
                                }
                            } else {
                                for (i in 0 until monoCount) {
                                    var sum = 0f
                                    val base = i * channelCount
                                    for (ch in 0 until channelCount) {
                                        sum += tempShorts[base + ch]
                                    }
                                    chunkFloats[i] = (sum / channelCount) / 32768.0f
                                }
                            }

                            val finalChunk = if (inSampleRate != targetSampleRate) {
                                AudioResampler.resampleLinear(chunkFloats, inSampleRate, targetSampleRate)
                            } else chunkFloats

                            if (finalChunk.isNotEmpty()) {
                                onChunk(finalChunk, totalAudioSec)
                            }
                        }
                    }

                    codec.releaseOutputBuffer(outIndex, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        isOutputEOS = true
                        break
                    }
                    outIndex = codec.dequeueOutputBuffer(bufferInfo, timeoutUs)
                }
            }
        } finally {
            try {
                codec?.stop()
                codec?.release()
            } catch (_: Exception) {}
            try {
                extractor.release()
            } catch (_: Exception) {}
        }
    }

    override suspend fun decodeToFloatArray(filePath: String, targetSampleRate: Int): FloatArray {
        val chunks = mutableListOf<FloatArray>()
        var totalLength = 0
        decodeStreaming(filePath, targetSampleRate) { chunk, _ ->
            chunks.add(chunk)
            totalLength += chunk.size
        }
        val result = FloatArray(totalLength)
        var offset = 0
        for (chunk in chunks) {
            System.arraycopy(chunk, 0, result, offset, chunk.size)
            offset += chunk.size
        }
        return result
    }
}

actual fun createPlatformAudioDecoder(): AudioDecoder = AndroidAudioDecoder()
