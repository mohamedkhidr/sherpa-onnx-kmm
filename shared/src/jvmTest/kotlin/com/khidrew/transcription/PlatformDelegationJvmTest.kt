package com.khidrew.transcription

import com.khidrew.transcription.platform.KtorModelDownloader
import com.khidrew.transcription.platform.createPlatformAudioDecoder
import com.khidrew.transcription.platform.createPlatformModelStorage
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.test.runTest
import transcription.audio.AudioResampler
import java.io.File
import java.net.InetSocketAddress
import kotlin.math.PI
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PlatformDelegationJvmTest {

    @Test
    fun testPlatformAudioDecoderWavRoundTrip() = runTest {
        val sampleRate = 16000
        val samples = FloatArray(sampleRate) { idx ->
            (0.2 * sin(2.0 * PI * 440.0 * idx / sampleRate)).toFloat()
        }
        val tmp = File.createTempFile("sherpa_platform_decode_", ".wav")
        try {
            tmp.writeBytes(AudioResampler.encodePcmToWav(samples, sampleRate))
            val decoded = createPlatformAudioDecoder().decodeToFloatArray(tmp.absolutePath, 16000)
            assertEquals(sampleRate, decoded.size)
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun testPlatformKtorModelDownloaderStreamsWithoutRequestTimeout() = runTest {
        val payload = ByteArray(512 * 1024) { (it % 127).toByte() }
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/silero_vad.onnx") { exchange ->
            exchange.responseHeaders.add("Content-Length", payload.size.toString())
            exchange.sendResponseHeaders(200, payload.size.toLong())
            exchange.responseBody.use { it.write(payload) }
        }
        server.start()
        val storage = createPlatformModelStorage()
        val downloader = KtorModelDownloader(storage)
        try {
            val url = "http://127.0.0.1:${server.address.port}/silero_vad.onnx"
            downloader.startDownload(url, "test_platform_download_vad.bin", 1L)
            var succeeded = false
            var failedMsg: String? = null
            downloader.trackDownloadProgress(
                fileName = "test_platform_download_vad.bin",
                onProgressUpdated = { _, _, _ -> },
                onSuccess = { succeeded = true },
                onFailed = { failedMsg = it }
            )
            assertTrue(succeeded, "Expected download to succeed, got error: $failedMsg")
            val downloadedFile = File(storage.getModelsRootDirectory(), "test_platform_download_vad.bin")
            assertTrue(downloadedFile.exists())
            assertEquals(payload.size.toLong(), downloadedFile.length())
            downloadedFile.delete()
        } finally {
            server.stop(0)
        }
    }
}
