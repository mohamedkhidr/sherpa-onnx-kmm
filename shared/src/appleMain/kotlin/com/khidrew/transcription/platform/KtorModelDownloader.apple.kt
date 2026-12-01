package com.khidrew.transcription.platform

import io.ktor.client.HttpClient
import io.ktor.client.engine.darwin.Darwin
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import platform.Foundation.NSData
import platform.Foundation.NSFileHandle
import platform.Foundation.NSFileManager
import platform.Foundation.create
import platform.Foundation.fileHandleForWritingAtPath
import transcription.manager.ModelStorageProvider

actual fun createPlatformHttpClient(): HttpClient = HttpClient(Darwin) {
    followRedirects = true
    install(HttpTimeout) {
        requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
        connectTimeoutMillis = 30_000L
        socketTimeoutMillis = 120_000L
    }
    engine {
        configureRequest {
            setTimeoutInterval(3600.0)
        }
    }
}

@OptIn(ExperimentalForeignApi::class)
actual suspend fun streamResponseToModelFile(
    storageProvider: ModelStorageProvider,
    targetSubDir: String?,
    fileName: String,
    writer: suspend (writeChunk: suspend (ByteArray, Int) -> Unit) -> Unit
) {
    val dirPath = if (targetSubDir != null) {
        storageProvider.getModelDirectoryPath(targetSubDir)
    } else {
        storageProvider.getModelsRootDirectory()
    }
    val fm = NSFileManager.defaultManager
    fm.createDirectoryAtPath(dirPath, withIntermediateDirectories = true, attributes = null, error = null)

    val partPath = "$dirPath/$fileName.part"
    val finalPath = "$dirPath/$fileName"
    if (fm.fileExistsAtPath(partPath)) fm.removeItemAtPath(partPath, error = null)
    fm.createFileAtPath(partPath, contents = null, attributes = null)

    val handle = NSFileHandle.fileHandleForWritingAtPath(partPath)
        ?: throw IllegalStateException("Unable to open $partPath for writing")
    try {
        writer { bytes, length ->
            withContext(Dispatchers.Default) {
                bytes.usePinned { pinned ->
                    val data = NSData.create(bytes = pinned.addressOf(0), length = length.toULong())
                    handle.writeData(data)
                }
            }
        }
        handle.synchronizeFile()
    } finally {
        handle.closeFile()
    }

    if (fm.fileExistsAtPath(finalPath)) fm.removeItemAtPath(finalPath, error = null)
    fm.moveItemAtPath(partPath, toPath = finalPath, error = null)
}

@OptIn(ExperimentalForeignApi::class)
actual fun deleteStreamedFile(
    storageProvider: ModelStorageProvider,
    targetSubDir: String?,
    fileName: String
) {
    val dirPath = if (targetSubDir != null) {
        storageProvider.getModelDirectoryPath(targetSubDir)
    } else {
        storageProvider.getModelsRootDirectory()
    }
    val fm = NSFileManager.defaultManager
    val partPath = "$dirPath/$fileName.part"
    val finalPath = "$dirPath/$fileName"
    if (fm.fileExistsAtPath(partPath)) fm.removeItemAtPath(partPath, error = null)
    if (fm.fileExistsAtPath(finalPath)) fm.removeItemAtPath(finalPath, error = null)
}
