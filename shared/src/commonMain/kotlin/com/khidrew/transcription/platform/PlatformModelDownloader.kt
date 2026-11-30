package com.khidrew.transcription.platform

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import transcription.manager.AsrModelInfo
import transcription.manager.ModelManager

sealed class ModelDownloadStatus {
    object NotDownloaded : ModelDownloadStatus()
    data class Downloading(
        val progressPercent: Float,
        val downloadedMB: String,
        val totalMB: String
    ) : ModelDownloadStatus()

    data class Extracting(val message: String = "Extracting model archive...") : ModelDownloadStatus()
    data class Downloaded(val absolutePath: String) : ModelDownloadStatus()
    data class Error(val message: String) : ModelDownloadStatus()
}

interface PlatformDownloader {
    suspend fun startDownload(url: String, fileName: String, fileSizeMB: Long = 0)

    suspend fun hasRunningDownload(): Boolean

    suspend fun trackDownloadProgress(
        fileName: String,
        onProgressUpdated: (progress: Int, downloadedMB: String, totalMB: String) -> Unit,
        onSuccess: () -> Unit,
        onFailed: (String) -> Unit
    )

    suspend fun cancelDownload()
}

class DelegatingPlatformDownloader(
    private val onStartDownload: suspend (url: String, fileName: String, fileSizeMB: Long) -> Unit,
    private val onHasRunningDownload: suspend () -> Boolean,
    private val onTrackDownloadProgress: suspend (
        fileName: String,
        onProgressUpdated: (progress: Int, downloadedMB: String, totalMB: String) -> Unit,
        onSuccess: () -> Unit,
        onFailed: (String) -> Unit
    ) -> Unit,
    private val onCancelDownload: suspend () -> Unit
) : PlatformDownloader {

    override suspend fun startDownload(url: String, fileName: String, fileSizeMB: Long) =
        onStartDownload(url, fileName, fileSizeMB)

    override suspend fun hasRunningDownload(): Boolean =
        onHasRunningDownload()

    override suspend fun trackDownloadProgress(
        fileName: String,
        onProgressUpdated: (progress: Int, downloadedMB: String, totalMB: String) -> Unit,
        onSuccess: () -> Unit,
        onFailed: (String) -> Unit
    ) = onTrackDownloadProgress(fileName, onProgressUpdated, onSuccess, onFailed)

    override suspend fun cancelDownload() =
        onCancelDownload()
}

/**
 * Platform-layer download and archive extraction orchestrator.
 * :sherpa-onnx only checks presence via ModelManager.isModelPresent(model).
 */
fun downloadAndProvisionModelFlow(
    model: AsrModelInfo,
    downloader: PlatformDownloader,
    storage: PlatformModelStorage,
    modelManager: ModelManager
): Flow<ModelDownloadStatus> = callbackFlow {
    try {
        downloader.startDownload(model.url, model.fileName, model.sizeMB.toLong())
        var completed = false
        var errorMessage: String? = null

        downloader.trackDownloadProgress(
            fileName = model.fileName,
            onProgressUpdated = { progressInt, downloadedMB, totalMB ->
                trySend(ModelDownloadStatus.Downloading(progressInt.toFloat(), downloadedMB, totalMB))
            },
            onSuccess = {
                completed = true
            },
            onFailed = { error ->
                errorMessage = error
            }
        )

        val err = errorMessage
        if (err != null) {
            trySend(ModelDownloadStatus.Error(err))
        } else if (completed) {
            if (model.isArchive) {
                trySend(ModelDownloadStatus.Extracting("Extracting ${model.fileName}..."))
                val extracted = withContext(Dispatchers.Default) {
                    storage.extractArchiveIfNeeded(model.fileName, model.dirName)
                }
                if (!extracted && !modelManager.isModelPresent(model)) {
                    trySend(ModelDownloadStatus.Error("Failed to extract ${model.fileName}"))
                    channel.close()
                    return@callbackFlow
                }
            }
            val path = modelManager.getModelDirectoryPath(model)
            trySend(ModelDownloadStatus.Downloaded(path))
        }
        channel.close()
    } catch (e: Exception) {
        trySend(ModelDownloadStatus.Error(e.message ?: "Download failed"))
        channel.close()
    }

    awaitClose {}
}
