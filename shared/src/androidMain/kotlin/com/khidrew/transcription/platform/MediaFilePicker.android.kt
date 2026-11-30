package com.khidrew.transcription.platform

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import transcription.manager.AndroidContextHolder
import java.io.File
import java.io.FileOutputStream

@Composable
actual fun rememberMediaFilePicker(onPicked: (PickedMediaFile?) -> Unit): () -> Unit {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) {
            onPicked(null)
        } else {
            scope.launch {
                val copied = withContext(Dispatchers.IO) {
                    copyUriToCache(context, uri)
                }
                onPicked(copied)
            }
        }
    }
    return {
        launcher.launch(arrayOf("audio/*", "video/*"))
    }
}

@Composable
actual fun rememberDirectoryPicker(onPicked: (String?) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        onPicked(uri?.path)
    }
    return { launcher.launch(null) }
}

actual fun saveReportFile(fileName: String, content: String): String? {
    val ctx = AndroidContextHolder.appContext
    val dir = if (ctx != null) {
        File(ctx.getExternalFilesDir(null) ?: ctx.filesDir, "reports")
    } else {
        File(createPlatformModelStorage().getModelsRootDirectory(), "reports")
    }
    if (!dir.exists()) dir.mkdirs()
    val file = File(dir, fileName)
    file.writeText(content)
    return file.absolutePath
}

private fun copyUriToCache(context: Context, uri: Uri): PickedMediaFile? {
    val name = resolveDisplayName(context, uri)
    val dir = File(context.cacheDir, "picked_media")
    if (!dir.exists()) dir.mkdirs()
    val outFile = File(dir, name)
    return try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(outFile).use { output ->
                input.copyTo(output)
            }
        } ?: return null
        PickedMediaFile(path = outFile.absolutePath, name = name)
    } catch (_: Exception) {
        null
    }
}

private fun resolveDisplayName(context: Context, uri: Uri): String {
    var name = uri.lastPathSegment?.substringAfterLast('/') ?: "media_file.wav"
    runCatching {
        if (uri.scheme == "content") {
            context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx != -1 && cursor.moveToFirst()) {
                    val v = cursor.getString(idx)
                    if (!v.isNullOrBlank()) name = v
                }
            }
        }
    }
    return name
}
