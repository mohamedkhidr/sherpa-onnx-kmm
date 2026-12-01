package transcription.pipeline

import kotlinx.cinterop.ExperimentalForeignApi
import platform.Foundation.NSMakeRange
import platform.NaturalLanguage.NLTokenUnitSentence
import platform.NaturalLanguage.NLTokenizer

@OptIn(ExperimentalForeignApi::class)
actual class SentenceProcessor actual constructor() {
    actual fun segmentSentences(text: String): List<String> {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return emptyList()

        val tokenizer = NLTokenizer(unit = NLTokenUnitSentence)
        tokenizer.string = trimmed
        val sentences = mutableListOf<String>()
        tokenizer.enumerateTokensInRange(NSMakeRange(0u, trimmed.length.toULong())) { range, _, _ ->
            val start = range.location.toInt()
            val end = (range.location + range.length).toInt().coerceAtMost(trimmed.length)
            if (end > start) {
                val part = trimmed.substring(start, end).trim()
                if (part.isNotEmpty()) sentences.add(part)
            }
            true
        }
        return if (sentences.isEmpty()) listOf(trimmed) else sentences
    }
}
