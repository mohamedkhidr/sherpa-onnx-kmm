package com.khidrew.transcription.platform

import androidx.compose.runtime.Composable

data class PickedMediaFile(
    val path: String,
    val name: String
)

@Composable
expect fun rememberMediaFilePicker(onPicked: (PickedMediaFile?) -> Unit): () -> Unit

@Composable
expect fun rememberDirectoryPicker(onPicked: (String?) -> Unit): () -> Unit

expect fun saveReportFile(fileName: String, content: String): String?
