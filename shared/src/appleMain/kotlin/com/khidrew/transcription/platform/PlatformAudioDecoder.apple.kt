package com.khidrew.transcription.platform

import kotlinx.cinterop.ByteVar
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.value
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.AVFAudio.AVFormatIDKey
import platform.AVFAudio.AVLinearPCMBitDepthKey
import platform.AVFAudio.AVLinearPCMIsBigEndianKey
import platform.AVFAudio.AVLinearPCMIsFloatKey
import platform.AVFAudio.AVLinearPCMIsNonInterleaved
import platform.AVFAudio.AVNumberOfChannelsKey
import platform.AVFAudio.AVSampleRateKey
import platform.AVFoundation.AVAsset
import platform.AVFoundation.AVAssetReader
import platform.AVFoundation.AVAssetReaderStatusCompleted
import platform.AVFoundation.AVAssetReaderStatusReading
import platform.AVFoundation.AVAssetReaderTrackOutput
import platform.AVFoundation.AVMediaTypeAudio
import platform.AVFoundation.tracksWithMediaType
import platform.CoreAudioTypes.kAudioFormatLinearPCM
import platform.CoreMedia.CMBlockBufferGetDataLength
import platform.CoreMedia.CMBlockBufferGetDataPointer
import platform.CoreMedia.CMSampleBufferGetDataBuffer
import platform.CoreMedia.CMTimeGetSeconds
import platform.Foundation.NSURL
import platform.posix.int16_tVar

@OptIn(ExperimentalForeignApi::class)
class AppleAudioDecoder : AudioDecoder {

    override suspend fun decodeStreaming(
        filePath: String,
        targetSampleRate: Int,
        onChunk: suspend (chunk: FloatArray, totalAudioSec: Float) -> Unit
    ) = withContext(Dispatchers.Default) {
        val url = NSURL.fileURLWithPath(filePath)
        val asset = AVAsset.assetWithURL(url)
        val tracks = asset.tracksWithMediaType(AVMediaTypeAudio)
        val audioTrack = tracks.firstOrNull() as? platform.AVFoundation.AVAssetTrack
            ?: throw IllegalArgumentException("No audio track found in $filePath")

        val totalAudioSec = CMTimeGetSeconds(asset.duration).toFloat().coerceAtLeast(0f)

        val settings = mapOf<Any?, Any?>(
            AVFormatIDKey to kAudioFormatLinearPCM.toInt(),
            AVSampleRateKey to targetSampleRate.toDouble(),
            AVNumberOfChannelsKey to 1,
            AVLinearPCMBitDepthKey to 16,
            AVLinearPCMIsFloatKey to false,
            AVLinearPCMIsBigEndianKey to false,
            AVLinearPCMIsNonInterleaved to false
        )

        val reader = AVAssetReader.assetReaderWithAsset(asset, error = null)
            ?: throw IllegalStateException("Failed to create AVAssetReader for $filePath")
        val output = AVAssetReaderTrackOutput.assetReaderTrackOutputWithTrack(audioTrack, outputSettings = settings)
        output.alwaysCopiesSampleData = false
        reader.addOutput(output)
        if (!reader.startReading()) {
            throw IllegalStateException("AVAssetReader failed to start: ${reader.error?.localizedDescription}")
        }

        val chunkAccumulator = mutableListOf<FloatArray>()
        var accumulatedSamples = 0
        val flushThreshold = targetSampleRate * 2 // 2s chunks

        while (reader.status == AVAssetReaderStatusReading) {
            val sampleBuffer = output.copyNextSampleBuffer() ?: break
            val blockBuffer = CMSampleBufferGetDataBuffer(sampleBuffer)
            if (blockBuffer != null) {
                memScoped {
                    val dataLength = CMBlockBufferGetDataLength(blockBuffer).toInt()
                    val dataPtr = alloc<kotlinx.cinterop.CPointerVar<ByteVar>>()
                    CMBlockBufferGetDataPointer(
                        theBuffer = blockBuffer,
                        offset = 0u,
                        lengthAtOffsetOut = null,
                        totalLengthOut = null,
                        dataPointerOut = dataPtr.ptr
                    )
                    val ptr = dataPtr.value
                    if (ptr != null && dataLength >= 2) {
                        val sampleCount = dataLength / 2
                        val shortPtr = ptr.reinterpret<int16_tVar>()
                        val floats = FloatArray(sampleCount) { idx ->
                            shortPtr[idx].toFloat() / 32768.0f
                        }
                        chunkAccumulator.add(floats)
                        accumulatedSamples += sampleCount
                        if (accumulatedSamples >= flushThreshold) {
                            onChunk(flatten(chunkAccumulator, accumulatedSamples), totalAudioSec)
                            chunkAccumulator.clear()
                            accumulatedSamples = 0
                        }
                    }
                }
            }
        }

        if (accumulatedSamples > 0) {
            onChunk(flatten(chunkAccumulator, accumulatedSamples), totalAudioSec)
        }

        if (reader.status != AVAssetReaderStatusCompleted && reader.error != null) {
            throw IllegalStateException("AVAssetReader error: ${reader.error?.localizedDescription}")
        }
    }

    override suspend fun decodeToFloatArray(filePath: String, targetSampleRate: Int): FloatArray {
        val chunks = mutableListOf<FloatArray>()
        var totalLength = 0
        decodeStreaming(filePath, targetSampleRate) { chunk, _ ->
            chunks.add(chunk)
            totalLength += chunk.size
        }
        return flatten(chunks, totalLength)
    }

    private fun flatten(chunks: List<FloatArray>, total: Int): FloatArray {
        val out = FloatArray(total)
        var pos = 0
        for (c in chunks) {
            c.copyInto(out, pos)
            pos += c.size
        }
        return out
    }
}

actual fun createPlatformAudioDecoder(): AudioDecoder = AppleAudioDecoder()
