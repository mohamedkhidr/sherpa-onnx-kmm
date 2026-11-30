package com.khidrew.transcription.platform

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import transcription.manager.ModelStorageProvider
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream

actual fun createPlatformHttpClient(): HttpClient = HttpClient(CIO) {
    followRedirects = true
    install(HttpTimeout) {
        requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
        connectTimeoutMillis = 30_000L
        socketTimeoutMillis = 120_000L
    }
    engine {
        requestTimeout = 0L
        endpoint.connectTimeout = 30_000L
        endpoint.socketTimeout = 120_000L
    }
}

actual suspend fun streamResponseToModelFile(
    storageProvider: ModelStorageProvider,
    targetSubDir: String?,
    fileName: String,
    writer: suspend (writeChunk: suspend (ByteArray, Int) -> Unit) -> Unit
) {
    val dir = if (targetSubDir != null) {
        File(storageProvider.getModelDirectoryPath(targetSubDir))
    } else {
        File(storageProvider.getModelsRootDirectory())
    }
    if (!dir.exists()) dir.mkdirs()

    val partFile = File(dir, "$fileName.part")
    val finalFile = File(dir, fileName)
    if (partFile.exists()) partFile.delete()

    BufferedOutputStream(FileOutputStream(partFile), 128 * 1024).use { bos ->
        writer { bytes, length ->
            withContext(Dispatchers.IO) {
                bos.write(bytes, 0, length)
            }
        }
        withContext(Dispatchers.IO) {
            bos.flush()
        }
    }

    if (finalFile.exists()) finalFile.delete()
    if (!partFile.renameTo(finalFile)) {
        partFile.copyTo(finalFile, overwrite = true)
        partFile.delete()
    }
}

actual fun deleteStreamedFile(
    storageProvider: ModelStorageProvider,
    targetSubDir: String?,
    fileName: String
) {
    val dir = if (targetSubDir != null) {
        File(storageProvider.getModelDirectoryPath(targetSubDir))
    } else {
        File(storageProvider.getModelsRootDirectory())
    }
    File(dir, "$fileName.part").takeIf { it.exists() }?.delete()
    File(dir, fileName).takeIf { it.exists() }?.delete()
}
