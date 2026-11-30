package transcription.pipeline

import java.util.regex.Pattern

actual class SentenceProcessor actual constructor() {
    private val sentencePattern = Pattern.compile("(?<=[.!?])\\s+")

    actual fun restructure(text: String): String {
        if (text.isBlank()) return ""
        val rawSentences = sentencePattern.split(text.trim())
        return rawSentences.mapNotNull { sentence ->
            val trimmed = sentence.trim()
            if (trimmed.isEmpty()) null
            else trimmed.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }
        }.joinToString(" ")
    }
}
