package com.khidrew.transcription.platform

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.swing.JFileChooser
import javax.swing.filechooser.FileNameExtensionFilter

@Composable
actual fun rememberMediaFilePicker(onPicked: (PickedMediaFile?) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    return {
        scope.launch {
            val picked = withContext(Dispatchers.IO) {
                var result: PickedMediaFile? = null
                javax.swing.SwingUtilities.invokeAndWait {
                    val chooser = JFileChooser().apply {
                        dialogTitle = "Select Audio or Video Media File"
                        fileFilter = FileNameExtensionFilter(
                            "Audio & Video Media (wav, mp3, m4a, aac, ogg, opus, flac, mp4, mkv, webm, mov)",
                            "wav", "wave", "mp3", "m4a", "aac", "ogg", "opus", "flac", "wma",
                            "mp4", "mkv", "webm", "mov", "avi"
                        )
                    }
                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        val f = chooser.selectedFile
                        result = PickedMediaFile(path = f.absolutePath, name = f.name)
                    }
                }
                result
            }
            onPicked(picked)
        }
    }
}

@Composable
actual fun rememberDirectoryPicker(onPicked: (String?) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    return {
        scope.launch {
            val picked = withContext(Dispatchers.IO) {
                var dirPath: String? = null
                javax.swing.SwingUtilities.invokeAndWait {
                    val chooser = JFileChooser().apply {
                        dialogTitle = "Select Local Sherpa-ONNX Model Directory"
                        fileSelectionMode = JFileChooser.DIRECTORIES_ONLY
                    }
                    if (chooser.showOpenDialog(null) == JFileChooser.APPROVE_OPTION) {
                        dirPath = chooser.selectedFile.absolutePath
                    }
                }
                dirPath
            }
            onPicked(picked)
        }
    }
}

actual fun saveReportFile(fileName: String, content: String): String? {
    val dir = File(createPlatformModelStorage().getModelsRootDirectory(), "reports")
    if (!dir.exists()) dir.mkdirs()
    val file = File(dir, fileName)
    file.writeText(content)
    return file.absolutePath
}
