package transcription.pipeline

class TranscriptCleaner(
    private val removeFillers: Boolean = true
) {
    private val hallucinationPatterns = listOf(
        Regex("""\[.*?\]""", RegexOption.IGNORE_CASE),
        Regex("""\(.*?\)""", RegexOption.IGNORE_CASE),
        Regex("""<\|.*?\|>""", RegexOption.IGNORE_CASE),
        Regex("""\b(thank you for watching|thanks for watching|please subscribe|subscribe to my channel)\b""", RegexOption.IGNORE_CASE)
    )

    private val fillerWords = setOf("um", "uh", "erm", "ah")

    fun clean(rawTranscript: String): String {
        if (rawTranscript.isBlank()) return ""

        var text = rawTranscript
        for (pattern in hallucinationPatterns) {
            text = text.replace(pattern, " ")
        }
        text = text.replace(Regex("""\s+"""), " ").trim()

        val words = text.split(" ").filter { it.isNotBlank() }
        val deduplicated = mutableListOf<String>()

        for (word in words) {
            val cleanWord = word.trim().lowercase().filter { it.isLetterOrDigit() }
            val lastClean = deduplicated.lastOrNull()?.trim()?.lowercase()?.filter { it.isLetterOrDigit() }
            if (cleanWord.isNotBlank() && cleanWord == lastClean) continue
            if (removeFillers && fillerWords.contains(cleanWord)) continue
            deduplicated.add(word)
        }

        return deduplicated.joinToString(" ").trim()
    }
}
