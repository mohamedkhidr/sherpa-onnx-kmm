package transcription.manager

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import transcription.model.SpeakerProfile

/**
 * Contract for persisting enrolled speaker voiceprint profiles.
 */
interface SpeakerProfileStore {
    fun saveProfiles(profiles: List<SpeakerProfile>)
    fun loadProfiles(): List<SpeakerProfile>
}

object SpeakerProfileCodec {
    val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    fun encode(profiles: List<SpeakerProfile>): String = json.encodeToString(profiles)
    fun decode(raw: String): List<SpeakerProfile> = runCatching {
        json.decodeFromString<List<SpeakerProfile>>(raw)
    }.getOrDefault(emptyList())
}
