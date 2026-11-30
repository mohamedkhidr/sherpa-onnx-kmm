package transcription.cloud

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.request.forms.formData
import io.ktor.client.request.forms.submitFormWithBinaryData
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.http.ContentType
import io.ktor.http.Headers
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlinx.serialization.Serializable
import transcription.audio.AudioResampler
import transcription.engine.AsrEngine
import transcription.model.CloudProvider
import transcription.model.TranscriptionConfig

@Serializable
data class OpenAiWhisperResponse(
    val text: String = "",
    val language: String? = null,
    val duration: Float? = null,
    val segments: List<OpenAiSegment> = emptyList()
)

@Serializable
data class OpenAiSegment(
    val id: Int = 0,
    val start: Float = 0f,
    val end: Float = 0f,
    val text: String = ""
)

@Serializable
data class DeepgramResponse(
    val results: DeepgramResults? = null
)

@Serializable
data class DeepgramResults(
    val channels: List<DeepgramChannel> = emptyList()
)

@Serializable
data class DeepgramChannel(
    val alternatives: List<DeepgramAlternative> = emptyList()
)

@Serializable
data class DeepgramAlternative(
    val transcript: String = ""
)

class CloudTranscriptionService(
    private val httpClient: HttpClient,
    private val config: TranscriptionConfig
) : AsrEngine {

    override val name: String = "Cloud-${config.cloudProvider.name}"
    override val isMonotonic: Boolean = false

    override suspend fun decode(
        samples: FloatArray,
        sampleRate: Int,
        language: String?,
        prompt: String?
    ): String {
        val wavBytes = AudioResampler.encodePcmToWav(samples, sampleRate)
        return when (config.cloudProvider) {
            CloudProvider.OPENAI_WHISPER -> transcribeOpenAi(wavBytes, language, prompt)
            CloudProvider.SUPABASE_EDGE -> transcribeSupabase(wavBytes, language, prompt)
            CloudProvider.DEEPGRAM -> transcribeDeepgram(wavBytes, language)
            CloudProvider.ASSEMBLY_AI -> transcribeOpenAi(wavBytes, language, prompt)
            CloudProvider.NONE -> ""
        }
    }

    private suspend fun transcribeOpenAi(
        wavBytes: ByteArray,
        language: String?,
        prompt: String?
    ): String {
        val url = if (config.cloudBaseUrl.isNotBlank()) {
            "${config.cloudBaseUrl}/v1/audio/transcriptions"
        } else {
            "https://api.openai.com/v1/audio/transcriptions"
        }

        val targetLang = language ?: if (config.language != "auto") config.language else null
        val response: HttpResponse = httpClient.submitFormWithBinaryData(
            url = url,
            formData = formData {
                append("file", wavBytes, Headers.build {
                    append(HttpHeaders.ContentType, "audio/wav")
                    append(HttpHeaders.ContentDisposition, "filename=audio.wav")
                })
                append("model", "whisper-1")
                append("response_format", "verbose_json")
                if (!targetLang.isNullOrBlank()) append("language", targetLang)
                val promptText = if (!prompt.isNullOrBlank()) prompt else config.promptContext
                if (promptText.isNotBlank()) append("prompt", promptText)
                append("temperature", "0.0")
            }
        ) {
            header(HttpHeaders.Authorization, "Bearer ${config.cloudApiKey}")
        }

        if (response.status == HttpStatusCode.OK) {
            val whisperResponse: OpenAiWhisperResponse = response.body()
            return whisperResponse.text
        } else {
            throw RuntimeException("OpenAI Whisper API failed with status ${response.status}")
        }
    }

    private suspend fun transcribeSupabase(
        wavBytes: ByteArray,
        language: String?,
        prompt: String?
    ): String {
        val url = "${config.cloudBaseUrl}/functions/v1/transcribe-audio"
        val response: HttpResponse = httpClient.submitFormWithBinaryData(
            url = url,
            formData = formData {
                append("file", wavBytes, Headers.build {
                    append(HttpHeaders.ContentType, "audio/wav")
                    append(HttpHeaders.ContentDisposition, "filename=audio.wav")
                })
                append("model", "whisper-1")
                append("response_format", "verbose_json")
                if (!language.isNullOrBlank() && language != "auto") append("language", language)
                val promptText = if (!prompt.isNullOrBlank()) prompt else config.promptContext
                if (promptText.isNotBlank()) append("prompt", promptText)
            }
        ) {
            header("Authorization", "Bearer ${config.cloudApiKey}")
            header("apikey", config.cloudApiKey)
        }

        if (response.status == HttpStatusCode.OK) {
            val res: OpenAiWhisperResponse = response.body()
            return res.text
        } else {
            throw RuntimeException("Supabase Edge Transcription failed with status ${response.status}")
        }
    }

    private suspend fun transcribeDeepgram(
        wavBytes: ByteArray,
        language: String?
    ): String {
        val langQuery = if (!language.isNullOrBlank() && language != "auto") "&language=$language" else ""
        val url = "https://api.deepgram.com/v1/listen?model=nova-2&smart_format=true&punctuate=true$langQuery"

        val response: HttpResponse = httpClient.post(url) {
            header(HttpHeaders.Authorization, "Token ${config.cloudApiKey}")
            contentType(ContentType.parse("audio/wav"))
            setBody(wavBytes)
        }

        if (response.status == HttpStatusCode.OK) {
            val deepgramResponse: DeepgramResponse = response.body()
            return deepgramResponse.results?.channels?.firstOrNull()?.alternatives?.firstOrNull()?.transcript ?: ""
        } else {
            throw RuntimeException("Deepgram API failed with status ${response.status}")
        }
    }
}
