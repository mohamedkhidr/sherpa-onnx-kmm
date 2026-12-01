package com.khidrew.transcription.platform

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSApplicationSupportDirectory
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSFileSize
import platform.Foundation.NSNumber
import platform.Foundation.NSString
import platform.Foundation.NSURL
import platform.Foundation.NSUTF8StringEncoding
import platform.Foundation.NSUserDomainMask
import platform.Foundation.create
import platform.Foundation.stringWithContentsOfFile
import platform.Foundation.writeToFile
import transcription.manager.ModelStorageProvider
import transcription.manager.SpeakerProfileCodec
import transcription.manager.SpeakerProfileStore
import transcription.model.SpeakerProfile

/**
 * Optional archive extraction hook registered by Swift (e.g., ZIPFoundation / SWCompression on iOS
 * or Process(`/usr/bin/tar`) on macOS) for extracting downloaded `.tar.bz2` / `.zip` model archives.
 */
object AppleArchiveExtractorRegistry {
    var onExtractArchive: ((archivePath: String, targetDirPath: String) -> Boolean)? = null
}

@OptIn(ExperimentalForeignApi::class)
class AppleModelStorageProvider : PlatformModelStorage {
    private val fm = NSFileManager.defaultManager

    override fun getModelsRootDirectory(): String {
        val baseUrl = fm.URLsForDirectory(NSApplicationSupportDirectory, NSUserDomainMask).firstOrNull() as? NSURL
        val rootPath = "${baseUrl?.path ?: "/tmp"}/SherpaOnnxStudio/asr_models"
        fm.createDirectoryAtPath(rootPath, withIntermediateDirectories = true, attributes = null, error = null)
        return rootPath
    }

    override fun getModelDirectoryPath(dirName: String): String {
        val path = "${getModelsRootDirectory()}/$dirName"
        fm.createDirectoryAtPath(path, withIntermediateDirectories = true, attributes = null, error = null)
        return path
    }

    override fun doesFileExist(dirName: String, fileName: String): Boolean {
        val modelDir = getModelDirectoryPath(dirName)
        val direct = "$modelDir/$fileName"
        if (fm.fileExistsAtPath(direct)) return true
        val nested = "$modelDir/$dirName/$fileName"
        return fm.fileExistsAtPath(nested)
    }

    override fun areExpectedFilesPresent(dirName: String, expectedFiles: List<String>): Boolean {
        if (expectedFiles.isNotEmpty()) {
            return expectedFiles.all { doesFileExist(dirName, it) }
        }
        val contents = fm.contentsOfDirectoryAtPath(getModelDirectoryPath(dirName), error = null)
        return !contents.isNullOrEmpty()
    }

    override fun extractArchiveIfNeeded(archiveFileName: String, targetDirName: String): Boolean {
        val targetDir = getModelDirectoryPath(targetDirName)
        val inRoot = "${getModelsRootDirectory()}/$archiveFileName"
        val inTarget = "$targetDir/$archiveFileName"
        val archivePath = when {
            fm.fileExistsAtPath(inRoot) -> inRoot
            fm.fileExistsAtPath(inTarget) -> inTarget
            else -> return false
        }
        val extractor = AppleArchiveExtractorRegistry.onExtractArchive ?: return false
        val ok = extractor(archivePath, targetDir)
        if (ok) {
            fm.removeItemAtPath(archivePath, error = null)
        }
        return ok
    }

    override fun deleteModelDirectory(dirName: String): Boolean {
        val path = getModelDirectoryPath(dirName)
        return if (fm.fileExistsAtPath(path)) {
            fm.removeItemAtPath(path, error = null)
        } else true
    }

    override fun getModelDiskSize(dirName: String): Long {
        val dir = getModelDirectoryPath(dirName)
        val enumerator = fm.enumeratorAtPath(dir) ?: return 0L
        var total = 0L
        while (true) {
            val rel = enumerator.nextObject() as? String ?: break
            val attrs = fm.attributesOfItemAtPath("$dir/$rel", error = null)
            val size = (attrs?.get(NSFileSize) as? NSNumber)?.longLongValue ?: 0L
            total += size
        }
        return total
    }

    override fun importLocalDirectory(sourcePath: String, targetDirName: String): Boolean {
        if (!fm.fileExistsAtPath(sourcePath)) return false
        val dstDir = getModelDirectoryPath(targetDirName)
        val items = fm.contentsOfDirectoryAtPath(sourcePath, error = null)
        return if (items != null) {
            var copiedAll = true
            for (item in items) {
                val name = item as? String ?: continue
                val srcItem = "$sourcePath/$name"
                val dstItem = "$dstDir/$name"
                if (fm.fileExistsAtPath(dstItem)) fm.removeItemAtPath(dstItem, error = null)
                if (!fm.copyItemAtPath(srcItem, toPath = dstItem, error = null)) copiedAll = false
            }
            copiedAll
        } else {
            val fileName = sourcePath.substringAfterLast('/')
            val dstFile = "$dstDir/$fileName"
            if (fm.fileExistsAtPath(dstFile)) fm.removeItemAtPath(dstFile, error = null)
            fm.copyItemAtPath(sourcePath, toPath = dstFile, error = null)
        }
    }

    override fun writeBytesToModelRoot(fileName: String, bytes: ByteArray): String {
        val path = "${getModelsRootDirectory()}/$fileName"
        bytes.usePinned { pinned ->
            val data = NSData.create(bytes = pinned.addressOf(0), length = bytes.size.toULong())
            data.writeToFile(path, atomically = true)
        }
        return path
    }
}

@OptIn(ExperimentalForeignApi::class)
class AppleSpeakerProfileStore(
    storageProvider: ModelStorageProvider
) : SpeakerProfileStore {
    private val filePath = "${storageProvider.getModelsRootDirectory()}/enrolled_speakers.json"

    override fun saveProfiles(profiles: List<SpeakerProfile>) {
        val encoded = NSString.create(string = SpeakerProfileCodec.encode(profiles))
        encoded.writeToFile(filePath, atomically = true, encoding = NSUTF8StringEncoding, error = null)
    }

    override fun loadProfiles(): List<SpeakerProfile> {
        if (!NSFileManager.defaultManager.fileExistsAtPath(filePath)) return emptyList()
        val content = NSString.stringWithContentsOfFile(filePath, encoding = NSUTF8StringEncoding, error = null)
            ?: return emptyList()
        return SpeakerProfileCodec.decode(content)
    }
}

actual fun createPlatformModelStorage(): PlatformModelStorage = AppleModelStorageProvider()

actual fun createPlatformSpeakerProfileStore(storageProvider: ModelStorageProvider): SpeakerProfileStore =
    AppleSpeakerProfileStore(storageProvider)
