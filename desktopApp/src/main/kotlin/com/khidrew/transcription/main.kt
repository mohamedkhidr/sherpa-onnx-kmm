package com.khidrew.transcription

import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = "Sherpa-ONNX Studio — Desktop (Windows & macOS)",
        state = rememberWindowState(width = 1240.dp, height = 840.dp)
    ) {
        App()
    }
}