package com.khidrew.transcription.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import transcription.audio.AudioResampler
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

class JvmAudioDecoder : AudioDecoder {

    override suspend fun decodeStreaming(
        filePath: String,
        targetSampleRate: Int,
        onChunk: suspend (chunk: FloatArray, totalAudioSec: Float) -> Unit
    ) = withContext(Dispatchers.IO) {
        val file = File(filePath)
        if (!file.exists()) {
            throw IllegalArgumentException("Media file does not exist: $filePath")
        }

        val ext = file.extension.lowercase()
        if (ext == "wav" || ext == "wave") {
            val samples = decodeWavFile(file, targetSampleRate)
            val totalSec = samples.size / targetSampleRate.toFloat()
            val chunkSize = targetSampleRate * 2
            var offset = 0
            while (offset < samples.size) {
                val end = (offset + chunkSize).coerceAtMost(samples.size)
                onChunk(samples.copyOfRange(offset, end), totalSec)
                offset = end
            }
            return@withContext
        }

        // Use ffmpeg for MP3, M4A, AAC, OGG, OPUS, FLAC, WMA, MP4, MKV, WEBM, MOV, AVI, etc.
        decodeWithFfmpegStreaming(file, targetSampleRate, onChunk)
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

    private fun decodeWavFile(file: File, targetSampleRate: Int): FloatArray {
        val bytes = file.readBytes()
        if (bytes.size < 44) throw IllegalArgumentException("Invalid WAV file (too small): ${file.name}")

        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val riff = String(bytes, 0, 4)
        val wave = String(bytes, 8, 4)
        if (riff != "RIFF" || wave != "WAVE") {
            throw IllegalArgumentException("Not a RIFF/WAVE file: ${file.name}")
        }

        var audioFormat = 1
        var channels = 1
        var sampleRate = 16000
        var bitsPerSample = 16
        var dataOffset = -1
        var dataSize = 0

        var pos = 12
        while (pos + 8 <= bytes.size) {
            val chunkId = String(bytes, pos, 4)
            val chunkSize = buf.getInt(pos + 4)
            val chunkDataStart = pos + 8
            when (chunkId) {
                "fmt " -> {
                    if (chunkDataStart + 16 <= bytes.size) {
                        audioFormat = buf.getShort(chunkDataStart).toInt() and 0xFFFF
                        channels = (buf.getShort(chunkDataStart + 2).toInt() and 0xFFFF).coerceAtLeast(1)
                        sampleRate = buf.getInt(chunkDataStart + 4)
                        bitsPerSample = buf.getShort(chunkDataStart + 14).toInt() and 0xFFFF
                    }
                }
                "data" -> {
                    dataOffset = chunkDataStart
                    dataSize = chunkSize.coerceAtMost(bytes.size - chunkDataStart)
                    break
                }
            }
            pos = chunkDataStart + chunkSize + (chunkSize and 1)
        }

        if (dataOffset < 0 || dataSize <= 0) {
            throw IllegalArgumentException("WAV file has no audio data chunk: ${file.name}")
        }

        val bytesPerSample = (bitsPerSample / 8).coerceAtLeast(1)
        val totalFrames = dataSize / (bytesPerSample * channels)
        val mono = FloatArray(totalFrames)

        var idx = dataOffset
        for (frame in 0 until totalFrames) {
            var sum = 0f
            for (ch in 0 until channels) {
                val sampleFloat = when {
                    audioFormat == 3 && bitsPerSample == 32 -> buf.getFloat(idx)
                    bitsPerSample == 16 -> buf.getShort(idx) / 32768.0f
                    bitsPerSample == 8 -> ((bytes[idx].toInt() and 0xFF) - 128) / 128.0f
                    bitsPerSample == 24 -> {
                        val b0 = bytes[idx].toInt() and 0xFF
                        val b1 = bytes[idx + 1].toInt() and 0xFF
                        val b2 = bytes[idx + 2].toInt()
                        ((b2 shl 16) or (b1 shl 8) or b0) / 8388608.0f
                    }
                    bitsPerSample == 32 -> buf.getInt(idx) / 2147483648.0f
                    else -> 0f
                }
                sum += sampleFloat
                idx += bytesPerSample
            }
            mono[frame] = (sum / channels).coerceIn(-1.0f, 1.0f)
        }

        return if (sampleRate != targetSampleRate) {
            AudioResampler.resampleLinear(mono, sampleRate, targetSampleRate)
        } else {
            mono
        }
    }

    private suspend fun decodeWithFfmpegStreaming(
        file: File,
        targetSampleRate: Int,
        onChunk: suspend (chunk: FloatArray, totalAudioSec: Float) -> Unit
    ) {
        val totalDurationSec = probeDurationWithFfprobe(file)
        val pb = ProcessBuilder(
            "ffmpeg",
            "-v", "error",
            "-i", file.absolutePath,
            "-vn",
            "-acodec", "pcm_s16le",
            "-ac", "1",
            "-ar", targetSampleRate.toString(),
            "-f", "s16le",
            "pipe:1"
        )
        val process = try {
            pb.start()
        } catch (e: Exception) {
            if (isMacOs()) {
                val decoded = tryDecodeWithMacAfconvert(file, targetSampleRate)
                if (decoded != null) {
                    val totalSec = decoded.size / targetSampleRate.toFloat()
                    val chunkSize = targetSampleRate * 2
                    var offset = 0
                    while (offset < decoded.size) {
                        val end = (offset + chunkSize).coerceAtMost(decoded.size)
                        onChunk(decoded.copyOfRange(offset, end), totalSec)
                        offset = end
                    }
                    return
                }
            }
            throw IllegalStateException(
                "FFmpeg is required on desktop to decode '.${file.extension}' media files. " +
                    "Install FFmpeg and ensure it is on PATH (or convert to .wav).",
                e
            )
        }

        val errStream = ByteArrayOutputStream()
        val errThread = Thread {
            process.errorStream.copyTo(errStream)
        }.apply { start() }

        BufferedInputStream(process.inputStream, 64 * 1024).use { input ->
            val chunkBytes = ByteArray(targetSampleRate * 2 * 2) // 2s chunks of 16-bit mono
            val leftover = ByteArray(1)
            var hasLeftover = false

            while (true) {
                val read = input.read(chunkBytes)
                if (read <= 0) break

                val totalBytes = read + if (hasLeftover) 1 else 0
                val usableBytes = totalBytes - (totalBytes % 2)
                val samplesCount = usableBytes / 2
                if (samplesCount > 0) {
                    val floats = FloatArray(samplesCount)
                    var srcPos = 0
                    var outPos = 0
                    if (hasLeftover) {
                        val lo = leftover[0].toInt() and 0xFF
                        val hi = chunkBytes[0].toInt()
                        val s = ((hi shl 8) or lo).toShort()
                        floats[outPos++] = s / 32768.0f
                        srcPos = 1
                        hasLeftover = false
                    }
                    while (srcPos + 1 < read && outPos < samplesCount) {
                        val lo = chunkBytes[srcPos].toInt() and 0xFF
                        val hi = chunkBytes[srcPos + 1].toInt()
                        val s = ((hi shl 8) or lo).toShort()
                        floats[outPos++] = s / 32768.0f
                        srcPos += 2
                    }
                    if (srcPos < read) {
                        leftover[0] = chunkBytes[srcPos]
                        hasLeftover = true
                    }
                    onChunk(floats, totalDurationSec)
                }
            }
        }

        val exitCode = process.waitFor()
        errThread.join(1000)
        if (exitCode != 0) {
            val errMsg = errStream.toString(Charsets.UTF_8.name()).trim()
            throw IllegalStateException("FFmpeg failed decoding ${file.name} (code $exitCode): $errMsg")
        }
    }

    private fun probeDurationWithFfprobe(file: File): Float {
        return try {
            val p = ProcessBuilder(
                "ffprobe",
                "-v", "error",
                "-show_entries", "format=duration",
                "-of", "default=noprint_wrappers=1:nokey=1",
                file.absolutePath
            ).start()
            val out = p.inputStream.bufferedReader().readText().trim()
            p.waitFor()
            out.toFloatOrNull() ?: 0f
        } catch (_: Exception) {
            0f
        }
    }

    private fun isMacOs(): Boolean =
        (System.getProperty("os.name") ?: "").contains("mac", ignoreCase = true)

    private fun tryDecodeWithMacAfconvert(file: File, targetSampleRate: Int): FloatArray? {
        val tempWav = File.createTempFile("sherpa_afconvert_", ".wav")
        return try {
            val proc = ProcessBuilder(
                "afconvert",
                "-f", "WAVE",
                "-d", "LEI16@$targetSampleRate",
                "-c", "1",
                file.absolutePath,
                tempWav.absolutePath
            ).start()
            if (proc.waitFor() == 0 && tempWav.exists() && tempWav.length() > 44) {
                decodeWavFile(tempWav, targetSampleRate)
            } else null
        } catch (_: Exception) {
            null
        } finally {
            tempWav.delete()
        }
    }
}

actual fun createPlatformAudioDecoder(): AudioDecoder = JvmAudioDecoder()
