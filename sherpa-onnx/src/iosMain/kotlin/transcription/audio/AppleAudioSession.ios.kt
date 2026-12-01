package transcription.audio

import kotlinx.cinterop.ExperimentalForeignApi
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionCategoryRecord
import platform.AVFAudio.AVAudioSessionModeMeasurement
import platform.AVFAudio.setActive

@OptIn(ExperimentalForeignApi::class)
internal actual fun configureAppleAudioSession(activate: Boolean): Boolean {
    return try {
        val session = AVAudioSession.sharedInstance()
        if (activate) {
            session.setCategory(AVAudioSessionCategoryRecord, mode = AVAudioSessionModeMeasurement, options = 0u, error = null)
            session.setActive(true, error = null)
        } else {
            session.setActive(false, error = null)
        }
        true
    } catch (_: Exception) {
        false
    }
}
