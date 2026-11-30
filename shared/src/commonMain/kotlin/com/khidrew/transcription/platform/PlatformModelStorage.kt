package com.khidrew.transcription.platform

import transcription.manager.ModelStorageProvider
import transcription.manager.SpeakerProfileStore

/**
 * Extended platform storage capability including archive extraction for model provisioning,
 * kept in the platform/app layer outside :sherpa-onnx.
 */
interface PlatformModelStorage : ModelStorageProvider {
    fun extractArchiveIfNeeded(archiveFileName: String, targetDirName: String): Boolean
}

expect fun createPlatformModelStorage(): PlatformModelStorage

expect fun createPlatformSpeakerProfileStore(storageProvider: ModelStorageProvider): SpeakerProfileStore
