package transcription.manager

/**
 * Storage contract delegated to the host platform.
 * The :sherpa-onnx module uses this interface solely to check whether model files
 * are present, resolve local model paths, inspect size, import, or delete model directories.
 */
interface ModelStorageProvider {
    fun getModelsRootDirectory(): String
    fun getModelDirectoryPath(dirName: String): String
    fun doesFileExist(dirName: String, fileName: String): Boolean
    fun areExpectedFilesPresent(dirName: String, expectedFiles: List<String>): Boolean
    fun deleteModelDirectory(dirName: String): Boolean
    fun getModelDiskSize(dirName: String): Long
    fun importLocalDirectory(sourcePath: String, targetDirName: String): Boolean
    fun writeBytesToModelRoot(fileName: String, bytes: ByteArray): String
}
