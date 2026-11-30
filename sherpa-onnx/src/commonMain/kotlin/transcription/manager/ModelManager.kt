package transcription.manager

/**
 * Model presence & catalog registry for on-device Sherpa-ONNX models.
 * Downloading and archive extraction are delegated to the host platform; this manager
 * only tracks model metadata and checks availability / paths via [ModelStorageProvider].
 */
class ModelManager(
    private val storageProvider: ModelStorageProvider,
    customCatalog: List<AsrModelInfo> = emptyList()
) {
    private val modelsRegistry = mutableMapOf<String, AsrModelInfo>()

    init {
        for (model in DefaultModelsCatalog.ALL_MODELS) {
            modelsRegistry[model.id] = model
        }
        for (model in customCatalog) {
            modelsRegistry[model.id] = model
        }
    }

    fun getAvailableModels(): List<AsrModelInfo> = modelsRegistry.values.toList()

    fun getModelsByEngine(type: ModelEngineType): List<AsrModelInfo> =
        modelsRegistry.values.filter { it.engineType == type }

    fun getRecommendedModel(language: String): AsrModelInfo {
        val cleanLang = language.trim().lowercase()
        return when {
            cleanLang == "en" -> DefaultModelsCatalog.PARAKEET_TDT_110M
            cleanLang == "yue" || cleanLang == "zh-hk" || cleanLang == "zh_hk" || cleanLang == "cantonese" ->
                DefaultModelsCatalog.SENSE_VOICE_CANTONESE
            cleanLang in setOf("fr", "de", "es", "it", "pt", "nl", "pl", "ru", "uk", "sv", "da", "fi", "cs", "el", "ro", "hu") -> {
                if (isModelPresent(DefaultModelsCatalog.PARAKEET_TDT_0_6B_V3_EURO)) {
                    DefaultModelsCatalog.PARAKEET_TDT_0_6B_V3_EURO
                } else {
                    DefaultModelsCatalog.WHISPER_TINY
                }
            }
            else -> DefaultModelsCatalog.WHISPER_TINY
        }
    }

    fun getModelById(id: String): AsrModelInfo? = modelsRegistry[id]

    fun registerModel(model: AsrModelInfo) {
        modelsRegistry[model.id] = model
    }

    fun isModelPresent(model: AsrModelInfo): Boolean =
        storageProvider.areExpectedFilesPresent(model.dirName, model.expectedFiles)

    fun isModelDownloaded(model: AsrModelInfo): Boolean = isModelPresent(model)

    fun importLocalModelFolder(model: AsrModelInfo, sourceDirPath: String): Boolean =
        storageProvider.importLocalDirectory(sourceDirPath, model.dirName)

    fun getStorageProvider(): ModelStorageProvider = storageProvider

    fun getModelDirectoryPath(model: AsrModelInfo): String =
        storageProvider.getModelDirectoryPath(model.dirName)

    fun deleteModel(model: AsrModelInfo): Boolean =
        storageProvider.deleteModelDirectory(model.dirName)
}
