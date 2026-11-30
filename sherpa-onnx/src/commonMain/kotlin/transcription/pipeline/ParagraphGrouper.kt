package transcription.pipeline

import transcription.model.TranscriptionSegment

class ParagraphGrouper {
    fun groupSegments(
        segments: List<TranscriptionSegment>
    ): Pair<String, List<Pair<Long, Long>>> {
        if (segments.isEmpty()) return Pair("", emptyList())

        val paragraphs = mutableListOf<String>()
        val timestamps = mutableListOf<Pair<Long, Long>>()

        var currentParagraph = StringBuilder()
        var paragraphStartMs = segments.first().startMs
        var lastEndMs = segments.first().startMs
        var lastSpeaker: String? = segments.first().speaker

        for (segment in segments) {
            val pauseMs = segment.startMs - lastEndMs
            val paragraphDurationMs = lastEndMs - paragraphStartMs
            val speakerChanged = segment.speaker != null && segment.speaker != lastSpeaker

            if (currentParagraph.isNotEmpty()) {
                val text = currentParagraph.toString().trimEnd()
                val endsWithSentence = text.endsWith(".") || text.endsWith("!") || text.endsWith("?") ||
                    text.endsWith("。") || text.endsWith("！") || text.endsWith("？")
                val shouldBreak = speakerChanged || (endsWithSentence && (pauseMs >= 500 || paragraphDurationMs >= 3000))

                if (shouldBreak) {
                    val prefix = if (lastSpeaker != null) "[$lastSpeaker] " else ""
                    paragraphs.add("$prefix${text.trim()}")
                    timestamps.add(Pair(paragraphStartMs, lastEndMs))
                    currentParagraph = StringBuilder()
                    paragraphStartMs = segment.startMs
                    lastSpeaker = segment.speaker
                }
            }

            currentParagraph.append(if (currentParagraph.isEmpty()) segment.text else " ${segment.text}")
            lastEndMs = segment.endMs
        }

        if (currentParagraph.isNotEmpty()) {
            val prefix = if (lastSpeaker != null) "[$lastSpeaker] " else ""
            paragraphs.add("$prefix${currentParagraph.toString().trim()}")
            timestamps.add(Pair(paragraphStartMs, lastEndMs))
        }

        return Pair(paragraphs.joinToString("\n\n"), timestamps)
    }
}
