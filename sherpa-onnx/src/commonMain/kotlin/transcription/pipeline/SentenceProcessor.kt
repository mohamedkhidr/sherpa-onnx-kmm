package transcription.pipeline

expect class SentenceProcessor() {
    fun restructure(text: String): String
}
