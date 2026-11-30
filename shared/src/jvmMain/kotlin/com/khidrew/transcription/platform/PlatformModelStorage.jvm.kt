package com.khidrew.transcription.platform

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import transcription.manager.DefaultModelsCatalog
import transcription.manager.ModelStorageProvider
import transcription.manager.SpeakerProfileCodec
import transcription.manager.SpeakerProfileStore
import transcription.model.SpeakerProfile
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

class JvmModelStorageProvider : PlatformModelStorage {

    override fun getModelsRootDirectory(): String {
        val home = System.getProperty("user.home") ?: "."
        val dir = File(File(home, ".transcription"), "asr_models")
        if (!dir.exists()) {
            dir.mkdirs()
        }
        return dir.absolutePath
    }

    override fun getModelDirectoryPath(dirName: String): String {
        val root = File(getModelsRootDirectory())
        val modelDir = File(root, dirName)
        if (!modelDir.exists()) {
            modelDir.mkdirs()
        }
        return modelDir.absolutePath
    }

    override fun doesFileExist(dirName: String, fileName: String): Boolean {
        val modelDirPath = getModelDirectoryPath(dirName)
        val direct = File(modelDirPath, fileName)
        if (direct.exists() && direct.length() > 0) return true

        val nested = File(File(modelDirPath, dirName), fileName)
        if (nested.exists() && nested.length() > 0) return true

        return false
    }

    override fun areExpectedFilesPresent(dirName: String, expectedFiles: List<String>): Boolean {
        if (expectedFiles.isNotEmpty()) {
            return expectedFiles.all { doesFileExist(dirName, it) }
        }
        val dir = File(getModelDirectoryPath(dirName))
        return dir.exists() && (dir.listFiles()?.isNotEmpty() == true)
    }

    override fun extractArchiveIfNeeded(archiveFileName: String, targetDirName: String): Boolean {
        val catalogModel = DefaultModelsCatalog.getModelByIdOrFileName(targetDirName)
            ?: DefaultModelsCatalog.getModelByIdOrFileName(archiveFileName)

        if (catalogModel != null && catalogModel.expectedFiles.isNotEmpty()) {
            if (catalogModel.expectedFiles.all { doesFileExist(targetDirName, it) }) {
                return true
            }
        }

        val targetDir = File(getModelDirectoryPath(targetDirName))
        val archiveInRoot = File(getModelsRootDirectory(), archiveFileName)
        val archiveInTarget = File(targetDir, archiveFileName)

        val archiveFile = when {
            archiveInRoot.exists() && archiveInRoot.length() > 0 -> archiveInRoot
            archiveInTarget.exists() && archiveInTarget.length() > 0 -> archiveInTarget
            else -> return false
        }

        return try {
            val success = when {
                archiveFileName.endsWith(".tar.bz2", ignoreCase = true) -> extractTarBz2(archiveFile, targetDir)
                archiveFileName.endsWith(".zip", ignoreCase = true) -> extractZip(archiveFile, targetDir)
                else -> false
            }
            if (success) {
                try { archiveFile.delete() } catch (_: Exception) {}
            }
            success
        } catch (e: Exception) {
            e.printStackTrace()
            false
        }
    }

    private fun extractTarBz2(archiveFile: File, targetDir: File): Boolean {
        FileInputStream(archiveFile).use { fis ->
            BufferedInputStream(fis).use { bis ->
                BZip2CompressorInputStream(bis).use { bzIn ->
                    TarArchiveInputStream(bzIn).use { tarIn ->
                        var entry: TarArchiveEntry? = tarIn.nextEntry
                        val buffer = ByteArray(8192)
                        while (entry != null) {
                            val entryName = entry.name
                            if (!entryName.startsWith("._") && !entryName.contains("/._")) {
                                val outFile = File(targetDir, entryName)
                                if (entry.isDirectory) {
                                    outFile.mkdirs()
                                } else {
                                    outFile.parentFile?.mkdirs()
                                    FileOutputStream(outFile).use { fos ->
                                        var len: Int
                                        while (tarIn.read(buffer).also { len = it } != -1) {
                                            fos.write(buffer, 0, len)
                                        }
                                    }
                                    val simpleName = entryName.substringAfterLast("/")
                                    val flatFile = File(targetDir, simpleName)
                                    if (!flatFile.exists() && outFile.exists() && outFile.isFile) {
                                        try { outFile.copyTo(flatFile, overwrite = false) } catch (_: Exception) {}
                                    }
                                }
                            }
                            entry = tarIn.nextEntry
                        }
                    }
                }
            }
        }
        return true
    }

    private fun extractZip(archiveFile: File, targetDir: File): Boolean {
        ZipInputStream(BufferedInputStream(FileInputStream(archiveFile))).use { zipIn ->
            var entry = zipIn.nextEntry
            val buffer = ByteArray(8192)
            while (entry != null) {
                val entryName = entry.name
                if (!entryName.startsWith("._") && !entryName.contains("/._")) {
                    val outFile = File(targetDir, entryName)
                    if (entry.isDirectory) {
                        outFile.mkdirs()
                    } else {
                        outFile.parentFile?.mkdirs()
                        FileOutputStream(outFile).use { fos ->
                            var len: Int
                            while (zipIn.read(buffer).also { len = it } != -1) {
                                fos.write(buffer, 0, len)
                            }
                        }
                        val simpleName = entryName.substringAfterLast("/")
                        val flatFile = File(targetDir, simpleName)
                        if (!flatFile.exists() && outFile.exists() && outFile.isFile) {
                            try { outFile.copyTo(flatFile, overwrite = false) } catch (_: Exception) {}
                        }
                    }
                }
                zipIn.closeEntry()
                entry = zipIn.nextEntry
            }
        }
        return true
    }

    override fun deleteModelDirectory(dirName: String): Boolean {
        val dir = File(getModelDirectoryPath(dirName))
        return if (dir.exists()) dir.deleteRecursively() else true
    }

    override fun getModelDiskSize(dirName: String): Long {
        val dir = File(getModelDirectoryPath(dirName))
        if (!dir.exists()) return 0L
        return dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
    }

    override fun importLocalDirectory(sourcePath: String, targetDirName: String): Boolean {
        val src = File(sourcePath)
        if (!src.exists()) return false
        val dst = File(getModelDirectoryPath(targetDirName))
        return try {
            if (src.isFile) {
                src.copyTo(File(dst, src.name), overwrite = true)
            } else {
                src.copyRecursively(dst, overwrite = true)
            }
            true
        } catch (_: Exception) {
            false
        }
    }

    override fun writeBytesToModelRoot(fileName: String, bytes: ByteArray): String {
        val file = File(getModelsRootDirectory(), fileName)
        file.writeBytes(bytes)
        return file.absolutePath
    }
}

class JvmSpeakerProfileStore(
    storageProvider: ModelStorageProvider
) : SpeakerProfileStore {
    private val file = File(storageProvider.getModelsRootDirectory(), "enrolled_speakers.json")

    override fun saveProfiles(profiles: List<SpeakerProfile>) {
        file.parentFile?.mkdirs()
        file.writeText(SpeakerProfileCodec.encode(profiles))
    }

    override fun loadProfiles(): List<SpeakerProfile> {
        if (!file.exists()) return emptyList()
        return SpeakerProfileCodec.decode(file.readText())
    }
}

actual fun createPlatformModelStorage(): PlatformModelStorage = JvmModelStorageProvider()

actual fun createPlatformSpeakerProfileStore(storageProvider: ModelStorageProvider): SpeakerProfileStore =
    JvmSpeakerProfileStore(storageProvider)
