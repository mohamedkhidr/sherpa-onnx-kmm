package transcription.audio

import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.sqrt

object AudioResampler {

    /**
     * Resample a mono FloatArray from inRate to outRate using linear interpolation.
     */
    fun resampleLinear(input: FloatArray, inRate: Int, outRate: Int): FloatArray {
        if (inRate == outRate || input.isEmpty()) return input

        val ratio = inRate.toDouble() / outRate.toDouble()
        val outLength = (input.size / ratio).toInt().coerceAtLeast(1)
        val output = FloatArray(outLength)

        for (i in 0 until outLength) {
            val srcPos = i * ratio
            val srcIndex = floor(srcPos).toInt().coerceIn(0, input.size - 1)
            val frac = (srcPos - srcIndex).toFloat()

            val s0 = input[srcIndex]
            val s1 = if (srcIndex + 1 < input.size) input[srcIndex + 1] else s0

            output[i] = (s0 + frac * (s1 - s0)).coerceIn(-1.0f, 1.0f)
        }

        return output
    }

    /**
     * Compute RMS level in dBFS for metering and SNR comparisons.
     */
    fun computeRmsDb(samples: FloatArray): Float {
        if (samples.isEmpty()) return -96f
        var sumSq = 0.0
        for (s in samples) {
            sumSq += s * s
        }
        val rms = sqrt(sumSq / samples.size)
        if (rms <= 1e-6) return -96f
        return (20.0 * log10(rms)).toFloat().coerceIn(-96f, 0f)
    }

    /**
     * Encode 16kHz mono FloatArray into a standard 16-bit PCM WAV byte array.
     */
    fun encodePcmToWav(samples: FloatArray, sampleRate: Int = 16000): ByteArray {
        val channels = 1
        val bitsPerSample = 16
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = channels * (bitsPerSample / 8)
        val dataSize = samples.size * 2
        val totalSize = 36 + dataSize

        val header = ByteArray(44)
        header[0] = 'R'.code.toByte(); header[1] = 'I'.code.toByte(); header[2] = 'F'.code.toByte(); header[3] = 'F'.code.toByte()
        header[4] = (totalSize and 0xff).toByte()
        header[5] = ((totalSize shr 8) and 0xff).toByte()
        header[6] = ((totalSize shr 16) and 0xff).toByte()
        header[7] = ((totalSize shr 24) and 0xff).toByte()
        header[8] = 'W'.code.toByte(); header[9] = 'A'.code.toByte(); header[10] = 'V'.code.toByte(); header[11] = 'E'.code.toByte()

        header[12] = 'f'.code.toByte(); header[13] = 'm'.code.toByte(); header[14] = 't'.code.toByte(); header[15] = ' '.code.toByte()
        header[16] = 16; header[17] = 0; header[18] = 0; header[19] = 0
        header[20] = 1; header[21] = 0
        header[22] = channels.toByte(); header[23] = 0
        header[24] = (sampleRate and 0xff).toByte()
        header[25] = ((sampleRate shr 8) and 0xff).toByte()
        header[26] = ((sampleRate shr 16) and 0xff).toByte()
        header[27] = ((sampleRate shr 24) and 0xff).toByte()
        header[28] = (byteRate and 0xff).toByte()
        header[29] = ((byteRate shr 8) and 0xff).toByte()
        header[30] = ((byteRate shr 16) and 0xff).toByte()
        header[31] = ((byteRate shr 24) and 0xff).toByte()
        header[32] = blockAlign.toByte(); header[33] = 0
        header[34] = bitsPerSample.toByte(); header[35] = 0

        header[36] = 'd'.code.toByte(); header[37] = 'a'.code.toByte(); header[38] = 't'.code.toByte(); header[39] = 'a'.code.toByte()
        header[40] = (dataSize and 0xff).toByte()
        header[41] = ((dataSize shr 8) and 0xff).toByte()
        header[42] = ((dataSize shr 16) and 0xff).toByte()
        header[43] = ((dataSize shr 24) and 0xff).toByte()

        val pcmData = ByteArray(dataSize)
        var pcmIdx = 0
        for (sample in samples) {
            val clamped = sample.coerceIn(-1.0f, 1.0f)
            val s = (clamped * 32767.0f).toInt().toShort()
            pcmData[pcmIdx++] = (s.toInt() and 0xff).toByte()
            pcmData[pcmIdx++] = ((s.toInt() shr 8) and 0xff).toByte()
        }

        return header + pcmData
    }
}
