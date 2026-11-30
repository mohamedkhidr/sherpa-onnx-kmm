package com.khidrew.transcription.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.khidrew.transcription.platform.rememberMediaFilePicker
import com.khidrew.transcription.state.SampleTab
import com.khidrew.transcription.state.SampleUiState
import com.khidrew.transcription.state.SherpaSampleController
import kotlin.math.roundToInt

private val SPEAKER_PALETTE = listOf(
    Color(0xFF1E88E5),
    Color(0xFFD81B60),
    Color(0xFF43A047),
    Color(0xFFFB8C00),
    Color(0xFF8E24AA),
    Color(0xFF00ACC1)
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DiarizationScreen(
    state: SampleUiState,
    controller: SherpaSampleController,
    modifier: Modifier = Modifier
) {
    val pickMedia = rememberMediaFilePicker { picked ->
        if (picked != null) {
            controller.setDiarizationFile(picked.path, picked.name)
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Speaker Diarization (Pyannote 3.0 + 3D-Speaker)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(onClick = pickMedia, enabled = !state.isInferenceRunning) {
                            Text("Pick Media File")
                        }
                        OutlinedButton(
                            onClick = { controller.generateSampleAudioFile(SampleTab.DIARIZATION) },
                            enabled = !state.isInferenceRunning
                        ) {
                            Text("Generate Test WAV")
                        }
                        Button(
                            onClick = { controller.runDiarization() },
                            enabled = state.diarizationFilePath != null && !state.isInferenceRunning
                        ) {
                            Text("Run Diarization")
                        }
                    }

                    if (state.diarizationFileName != null) {
                        Text(
                            text = "File: ${state.diarizationFileName}",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Expected Speakers: ${if (state.diarizationNumSpeakers <= 0) "Auto" else state.diarizationNumSpeakers}",
                                style = MaterialTheme.typography.labelMedium
                            )
                            Slider(
                                value = if (state.diarizationNumSpeakers <= 0) 0f else state.diarizationNumSpeakers.toFloat(),
                                onValueChange = {
                                    val v = it.roundToInt()
                                    controller.setDiarizationNumSpeakers(if (v == 0) -1 else v)
                                },
                                valueRange = 0f..6f,
                                steps = 5
                            )
                        }
                        Column(modifier = Modifier.weight(1f)) {
                            val thRound = (state.diarizationThreshold * 100f).roundToInt() / 100f
                            Text("Clustering Threshold: $thRound", style = MaterialTheme.typography.labelMedium)
                            Slider(
                                value = state.diarizationThreshold,
                                onValueChange = { controller.setDiarizationThreshold(it) },
                                valueRange = 0.2f..0.9f
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = state.diarizationRunWithAsr,
                            onCheckedChange = { controller.setDiarizationRunWithAsr(it) }
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Transcribe each speaker segment with ASR", style = MaterialTheme.typography.bodySmall)
                    }

                    if (state.diarizationProgress > 0f && state.diarizationProgress < 1f) {
                        LinearProgressIndicator(
                            progress = { state.diarizationProgress },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Text(
                        text = state.diarizationStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        if (state.diarizationSegments.isNotEmpty() && state.diarizationDurationSec > 0f) {
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Speaker Timeline", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        val total = state.diarizationDurationSec
                        Canvas(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant)
                        ) {
                            for (seg in state.diarizationSegments) {
                                val x0 = (seg.startSec / total).coerceIn(0f, 1f) * size.width
                                val x1 = (seg.endSec / total).coerceIn(0f, 1f) * size.width
                                val color = SPEAKER_PALETTE[seg.speakerId % SPEAKER_PALETTE.size]
                                drawRect(
                                    color = color,
                                    topLeft = Offset(x0, 0f),
                                    size = Size((x1 - x0).coerceAtLeast(2f), size.height)
                                )
                            }
                        }
                    }
                }
            }
        }

        items(state.diarizationSegments) { seg ->
            val color = SPEAKER_PALETTE[seg.speakerId % SPEAKER_PALETTE.size]
            val startStr = ((seg.startSec * 100f).roundToInt() / 100f).toString()
            val endStr = ((seg.endSec * 100f).roundToInt() / 100f).toString()
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(modifier = Modifier.size(10.dp).clip(CircleShape).background(color))
                        Text(
                            text = "${seg.speakerLabel}  [${startStr}s - ${endStr}s]",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = color
                        )
                        if (seg.confidence > -1.5f) {
                            val conf = (seg.confidence * 100f).roundToInt() / 100f
                            Text(
                                text = "conf: $conf",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    if (seg.text.isNotBlank()) {
                        Text(text = seg.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}
