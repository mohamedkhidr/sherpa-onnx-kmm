package transcription.manager

import transcription.model.TranscriptionConfig

/**
 * Model presence & catalog registry for on-device Sherpa-ONNX models.
 * Downloading and archive extraction are delegated to the host platform; this manager
 * tracks model metadata, checks availability / paths via [ModelStorageProvider],
 * and resolves the best-fit model for Auto Router mode.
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

    /**
     * Identifies whether a model is a language-specific dedicated model for [language]
     * (e.g., SenseVoice Cantonese/CJK or any custom non-Parakeet/non-Whisper model
     * registered for a specific language such as `yue`, `ja`, `ko`, `zh`, etc.).
     * Note: English (`en`) is handled preferentially by Parakeet unless a dedicated
     * non-multilingual custom model explicitly pins `"en"`.
     */
    fun isLanguageSpecificModel(model: AsrModelInfo, language: String): Boolean {
        val clean = normalizeLanguage(language)
        if (clean.isBlank() || clean == "auto") return false
        if (model.engineType !in setOf(ModelEngineType.SENSE_VOICE, ModelEngineType.PARAKEET, ModelEngineType.WHISPER)) {
            return false
        }
        val isGenericWildcard = model.supportedLanguages.contains("*") || model.supportedLanguages.contains("all")
        if (isGenericWildcard) return false

        val supportsLang = model.supportsLanguage(clean)
        if (!supportsLang) return false

        return when {
            model.pinnedLanguage?.equals(clean, ignoreCase = true) == true -> true
            model.engineType == ModelEngineType.SENSE_VOICE && clean != "en" -> true
            model.engineType == ModelEngineType.WHISPER && !isGenericWildcard && clean != "en" -> true
            else -> false
        }
    }

    /**
     * Finds the best matching language-specific model (preferring downloaded/present models).
     */
    fun findLanguageSpecificModel(
        language: String,
        preferredSpecificId: String? = null,
        requireDownloaded: Boolean = true
    ): AsrModelInfo? {
        val clean = normalizeLanguage(language)
        if (clean.isBlank() || clean == "auto") return null

        val specificCandidates = modelsRegistry.values.filter { isLanguageSpecificModel(it, clean) }
        val pool = if (requireDownloaded) specificCandidates.filter { isModelPresent(it) } else specificCandidates
        if (pool.isEmpty()) return null

        val preferred = preferredSpecificId?.let { id -> pool.firstOrNull { it.id == id } }
        if (preferred != null) return preferred
        return pool.firstOrNull { it.pinnedLanguage.equals(clean, ignoreCase = true) } ?: pool.first()
    }

    /**
     * Auto Best-Fit Model Selection:
     * 1. Language-specific model if present (e.g. SenseVoice for Cantonese `yue`, Mandarin `zh`, Japanese `ja`, Korean `ko`).
     * 2. Parakeet for English (`en`) & 25 European languages (`PARAKEET_TDT_0_6B_V3_EURO` for non-EN Euro).
     * 3. Whisper for all other languages (or as fallback when Parakeet isn't downloaded).
     */
    fun resolveBestFitModel(
        language: String,
        preferredParakeetId: String? = null,
        preferredWhisperId: String? = null,
        preferredSpecificId: String? = null
    ): AsrModelInfo {
        val clean = normalizeLanguage(language)

        // 1. Dedicated language-specific model (e.g. Cantonese, CJK, or custom language-pinned model)
        findLanguageSpecificModel(clean, preferredSpecificId, requireDownloaded = true)?.let { return it }

        val downloadedParakeets = getModelsByEngine(ModelEngineType.PARAKEET).filter { isModelPresent(it) }
        val downloadedWhispers = getModelsByEngine(ModelEngineType.WHISPER).filter { isModelPresent(it) }

        val bestWhisper = (preferredWhisperId?.let { id -> downloadedWhispers.firstOrNull { it.id == id } })
            ?: downloadedWhispers.firstOrNull { it.id == DefaultModelsCatalog.WHISPER_SMALL.id }
            ?: downloadedWhispers.firstOrNull { it.id == DefaultModelsCatalog.WHISPER_BASE.id }
            ?: downloadedWhispers.firstOrNull()

        // 2. English & European languages -> Parakeet best fit
        if (clean == "en") {
            val preferredEn = preferredParakeetId?.let { id ->
                downloadedParakeets.firstOrNull { it.id == id && it.supportsLanguage("en") }
            }
            if (preferredEn != null) return preferredEn
            downloadedParakeets.firstOrNull { it.supportsLanguage("en") }?.let { return it }
            if (bestWhisper != null) return bestWhisper
            return preferredParakeetId?.let { getModelById(it) } ?: DefaultModelsCatalog.PARAKEET_TDT_110M
        }

        if (clean in TranscriptionConfig.DEFAULT_PARAKEET_EURO_LANGUAGES) {
            // Non-English Euro requires a multilingual Parakeet model (0.6B v3 Euro), NOT English-only 110M/v2
            val euroParakeet = preferredParakeetId
                ?.let { id -> downloadedParakeets.firstOrNull { it.id == id && it.supportsLanguage(clean) } }
                ?: downloadedParakeets.firstOrNull { it.supportsLanguage(clean) }
            if (euroParakeet != null) return euroParakeet
            if (bestWhisper != null) return bestWhisper
            return DefaultModelsCatalog.PARAKEET_TDT_0_6B_V3_EURO
        }

        // If a language-specific model wasn't downloaded yet for yue/zh/ja/ko, prefer Whisper if downloaded, else catalog specific
        val unprovisionedSpecific = findLanguageSpecificModel(clean, preferredSpecificId, requireDownloaded = false)
        if (unprovisionedSpecific != null) {
            return bestWhisper ?: unprovisionedSpecific
        }

        // 3. All other languages -> Whisper best fit
        return bestWhisper
            ?: (preferredWhisperId?.let { getModelById(it) })
            ?: DefaultModelsCatalog.WHISPER_TINY
    }

    fun getRecommendedModel(language: String): AsrModelInfo = resolveBestFitModel(language)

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

    companion object {
        fun normalizeLanguage(raw: String): String {
            val clean = raw.trim().lowercase().replace('_', '-')
            return when {
                clean == "zh-hk" || clean == "cantonese" || clean == "yue" -> "yue"
                clean.startsWith("en") || clean == "english" -> "en"
                clean.startsWith("fr") || clean == "french" -> "fr"
                clean.startsWith("de") || clean == "german" -> "de"
                clean.startsWith("es") || clean == "spanish" -> "es"
                clean.startsWith("it") || clean == "italian" -> "it"
                clean.startsWith("pt") || clean == "portuguese" -> "pt"
                clean.startsWith("nl") || clean == "dutch" -> "nl"
                clean.startsWith("pl") || clean == "polish" -> "pl"
                clean.startsWith("ru") || clean == "russian" -> "ru"
                clean.startsWith("uk") || clean == "ukrainian" -> "uk"
                clean.startsWith("ar") || clean == "arabic" -> "ar"
                clean == "zh-tw" || clean == "zh-cn" || clean == "chinese" || clean == "mandarin" || clean == "zh" -> "zh"
                clean.startsWith("ja") || clean == "japanese" -> "ja"
                clean.startsWith("ko") || clean == "korean" -> "ko"
                else -> clean.substringBefore('-')
            }
        }
    }
}
