package com.khidrew.transcription.platform

import io.ktor.client.HttpClient
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.contentLength
import io.ktor.http.isSuccess
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import transcription.manager.DefaultModelsCatalog
import transcription.manager.ModelStorageProvider
import kotlin.math.roundToInt

expect fun createPlatformHttpClient(): HttpClient

expect suspend fun streamResponseToModelFile(
    storageProvider: ModelStorageProvider,
    targetSubDir: String?,
    fileName: String,
    writer: suspend (writeChunk: suspend (ByteArray, Int) -> Unit) -> Unit
)

expect fun deleteStreamedFile(
    storageProvider: ModelStorageProvider,
    targetSubDir: String?,
    fileName: String
)

fun createPlatformDownloader(storageProvider: ModelStorageProvider): PlatformDownloader =
    KtorModelDownloader(storageProvider)

private class DownloadTaskState {
    var job: Job? = null
    @Volatile var isRunning: Boolean = true
    @Volatile var progress: Int = 0
    @Volatile var downloadedMB: String = "0.00 MB"
    @Volatile var totalMB: String = "0.00 MB"
    @Volatile var finishedSuccess: Boolean = false
    @Volatile var failedMessage: String? = null
}

/**
 * Platform-layer Ktor HTTP downloader implementation injected into ModelManager.
 */
class KtorModelDownloader(
    private val storageProvider: ModelStorageProvider,
    private val httpClient: HttpClient = createPlatformHttpClient()
) : PlatformDownloader {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val tasks = mutableMapOf<String, DownloadTaskState>()

    override suspend fun startDownload(url: String, fileName: String, fileSizeMB: Long) {
        tasks[fileName]?.job?.cancel()
        val task = DownloadTaskState().apply {
            totalMB = if (fileSizeMB > 0) "${fileSizeMB}.00 MB" else "Unknown"
        }
        tasks[fileName] = task

        val targetSubDir = DefaultModelsCatalog.getModelByIdOrFileName(fileName)
            ?.takeIf { !it.isArchive }
            ?.dirName

        task.job = scope.launch {
            try {
                deleteStreamedFile(storageProvider, targetSubDir, fileName)
                val maxAttempts = 2
                var lastError: Exception? = null
                var succeeded = false

                for (attempt in 1..maxAttempts) {
                    try {
                        httpClient.prepareGet(url) {
                            header(HttpHeaders.UserAgent, "SherpaOnnxKmpDownloader/1.0")
                            timeout {
                                requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                                connectTimeoutMillis = 30_000L
                                socketTimeoutMillis = 120_000L
                            }
                        }.execute { response ->
                            if (!response.status.isSuccess()) {
                                throw IllegalStateException("HTTP ${response.status.value}: ${response.status.description}")
                            }
                            val totalBytes = response.contentLength()
                                ?: (fileSizeMB * 1024L * 1024L).takeIf { it > 0L }
                                ?: 0L
                            task.totalMB = if (totalBytes > 0L) formatMb(totalBytes) else "Unknown"

                            val channel = response.bodyAsChannel()
                            val buffer = ByteArray(128 * 1024)
                            var downloaded = 0L

                            streamResponseToModelFile(storageProvider, targetSubDir, fileName) { writeChunk ->
                                while (!channel.isClosedForRead) {
                                    val read = channel.readAvailable(buffer, 0, buffer.size)
                                    if (read <= 0) break
                                    writeChunk(buffer, read)
                                    downloaded += read
                                    task.downloadedMB = formatMb(downloaded)
                                    if (totalBytes > 0L) {
                                        task.progress = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                    }
                                }
                            }
                        }
                        succeeded = true
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        lastError = e
                        deleteStreamedFile(storageProvider, targetSubDir, fileName)
                        if (attempt < maxAttempts) {
                            delay(1000)
                        }
                    }
                }

                if (succeeded) {
                    task.progress = 100
                    task.finishedSuccess = true
                } else {
                    throw lastError ?: IllegalStateException("Download failed")
                }
            } catch (e: CancellationException) {
                deleteStreamedFile(storageProvider, targetSubDir, fileName)
                task.failedMessage = "Download cancelled"
            } catch (e: Exception) {
                deleteStreamedFile(storageProvider, targetSubDir, fileName)
                task.failedMessage = e.message ?: "Download failed"
            } finally {
                task.isRunning = false
            }
        }
    }

    override suspend fun hasRunningDownload(): Boolean = tasks.values.any { it.isRunning }

    override suspend fun trackDownloadProgress(
        fileName: String,
        onProgressUpdated: (progress: Int, downloadedMB: String, totalMB: String) -> Unit,
        onSuccess: () -> Unit,
        onFailed: (String) -> Unit
    ) {
        val task = tasks[fileName]
        if (task == null) {
            onFailed("Download task not found for $fileName")
            return
        }
        while (task.isRunning) {
            onProgressUpdated(task.progress, task.downloadedMB, task.totalMB)
            delay(150)
        }
        onProgressUpdated(task.progress, task.downloadedMB, task.totalMB)
        when {
            task.finishedSuccess -> onSuccess()
            task.failedMessage != null -> onFailed(task.failedMessage!!)
            else -> onFailed("Download terminated unexpectedly")
        }
    }

    override suspend fun cancelDownload() {
        tasks.values.forEach {
            it.job?.cancel()
            it.isRunning = false
        }
    }

    private fun formatMb(bytes: Long): String {
        val mb = bytes / (1024.0 * 1024.0)
        val rounded = (mb * 100.0).roundToInt() / 100.0
        return "$rounded MB"
    }
}
