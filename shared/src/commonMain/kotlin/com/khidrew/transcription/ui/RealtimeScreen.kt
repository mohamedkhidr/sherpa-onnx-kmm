package com.khidrew.transcription.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.khidrew.transcription.state.SampleUiState
import com.khidrew.transcription.state.SherpaSampleController
import com.khidrew.transcription.platform.ModelDownloadStatus
import transcription.manager.DefaultModelsCatalog
import transcription.model.RealtimeStrategyType

@Composable
fun RealtimeScreen(
    state: SampleUiState,
    controller: SherpaSampleController,
    modifier: Modifier = Modifier
) {
    val vadReady = state.modelStatuses[DefaultModelsCatalog.SILERO_VAD.id] is ModelDownloadStatus.Downloaded
    val enhancerReady = state.modelStatuses[DefaultModelsCatalog.GTCRN_SPEECH_ENHANCER.id] is ModelDownloadStatus.Downloaded

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .padding(14.dp)
    ) {
        val isWide = maxWidth >= 820.dp

        if (isWide) {
            Row(
                modifier = Modifier.fillMaxSize(),
                horizontalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Column(
                    modifier = Modifier
                        .weight(0.95f)
                        .fillMaxHeight()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    RealtimeControlsCard(state = state, controller = controller)
                    EngineAndLanguageConfigCard(
                        state = state,
                        controller = controller,
                        vadReady = vadReady,
                        enhancerReady = enhancerReady,
                        showDiarizationToggle = false
                    )
                }

                LiveTranscriptCard(
                    state = state,
                    scrollable = true,
                    modifier = Modifier
                        .weight(1.05f)
                        .fillMaxHeight()
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                RealtimeControlsCard(state = state, controller = controller)
                EngineAndLanguageConfigCard(
                    state = state,
                    controller = controller,
                    vadReady = vadReady,
                    enhancerReady = enhancerReady,
                    showDiarizationToggle = false
                )
                LiveTranscriptCard(
                    state = state,
                    scrollable = false,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RealtimeControlsCard(
    state: SampleUiState,
    controller: SherpaSampleController
) {
    val clipboard = LocalClipboardManager.current
    val levelFraction = ((state.realtimeMicLevelDb + 60f) / 60f).coerceIn(0f, 1f)

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Real-Time Microphone Transcription",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )

            Text("Streaming Strategy:", style = MaterialTheme.typography.labelSmall)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                RealtimeStrategyType.entries.forEach { strategy ->
                    FilterChip(
                        selected = state.realtimeStrategy == strategy,
                        onClick = { if (!state.isRecordingRealtime) controller.setRealtimeStrategy(strategy) },
                        enabled = !state.isRecordingRealtime,
                        label = { Text(strategy.shortName) }
                    )
                }
            }
            Text(
                text = state.realtimeStrategy.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { controller.toggleRealtimeRecording() },
                    colors = if (state.isRecordingRealtime) {
                        ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                    } else {
                        ButtonDefaults.buttonColors()
                    }
                ) {
                    Text(if (state.isRecordingRealtime) "Stop Microphone" else "Start Live Mic")
                }

                OutlinedButton(
                    onClick = {
                        val combined = listOf(state.realtimeConfirmedText, state.realtimeInProgressText)
                            .filter { it.isNotBlank() }
                            .joinToString(" ")
                        if (combined.isNotBlank()) clipboard.setText(AnnotatedString(combined))
                    },
                    enabled = state.realtimeConfirmedText.isNotBlank() || state.realtimeInProgressText.isNotBlank()
                ) {
                    Text("Copy")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Surface(
                    color = if (state.realtimeSpeechActive) Color(0xFF2E7D32) else MaterialTheme.colorScheme.surfaceVariant,
                    shape = RoundedCornerShape(6.dp)
                ) {
                    Text(
                        text = if (state.realtimeSpeechActive) "VAD: SPEECH" else "VAD: SILENCE",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (state.realtimeSpeechActive) Color.White else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                    )
                }

                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(10.dp)
                        .clip(RoundedCornerShape(5.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(levelFraction)
                            .fillMaxHeight()
                            .background(
                                if (state.realtimeSpeechActive) MaterialTheme.colorScheme.primary
                                else MaterialTheme.colorScheme.secondary
                            )
                    )
                }

                Text(
                    text = "${state.realtimeMicLevelDb.toInt()} dB",
                    style = MaterialTheme.typography.labelSmall
                )
            }

            FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                state.realtimeDetectedLang?.let {
                    Text(
                        text = "Detected Lang: $it",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold
                    )
                }
                if (state.realtimeLastDecodeMs > 0) {
                    Text(
                        text = "Last Decode: ${state.realtimeLastDecodeMs}ms",
                        style = MaterialTheme.typography.labelMedium
                    )
                }
                Text(
                    text = state.realtimeDebugInfo,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun LiveTranscriptCard(
    state: SampleUiState,
    scrollable: Boolean,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        val innerModifier = if (scrollable) {
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)
        } else {
            Modifier.fillMaxWidth().padding(16.dp)
        }
        Column(
            modifier = innerModifier,
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text("Live Transcript", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
            Spacer(modifier = Modifier.height(4.dp))
            if (state.realtimeConfirmedText.isBlank() && state.realtimeInProgressText.isBlank()) {
                Text(
                    text = "Press 'Start Live Mic' and speak into your microphone...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                if (state.realtimeConfirmedText.isNotBlank()) {
                    Text(
                        text = state.realtimeConfirmedText,
                        style = MaterialTheme.typography.bodyLarge
                    )
                }
                if (state.realtimeInProgressText.isNotBlank()) {
                    Text(
                        text = "${state.realtimeInProgressText} ...",
                        style = MaterialTheme.typography.bodyLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}
