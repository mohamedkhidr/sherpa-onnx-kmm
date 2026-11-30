package com.khidrew.transcription.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.khidrew.transcription.platform.rememberMediaFilePicker
import com.khidrew.transcription.state.SampleUiState
import com.khidrew.transcription.state.SherpaSampleController
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpeakerIdScreen(
    state: SampleUiState,
    controller: SherpaSampleController,
    modifier: Modifier = Modifier
) {
    val pickEnrollFile = rememberMediaFilePicker { picked ->
        if (picked != null) {
            controller.enrollSpeakerFromFile(picked.path, picked.name)
        }
    }
    val pickIdentifyFile = rememberMediaFilePicker { picked ->
        if (picked != null) {
            controller.identifySpeakerFromFile(picked.path)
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
                        text = "Speaker Identification & Enrollment",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )

                    OutlinedTextField(
                        value = state.speakerNameInput,
                        onValueChange = { controller.setSpeakerNameInput(it) },
                        label = { Text("Speaker Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { controller.toggleRecordSpeakerSample() },
                            colors = if (state.isRecordingSpeakerSample) {
                                ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                            } else {
                                ButtonDefaults.buttonColors()
                            }
                        ) {
                            Text(if (state.isRecordingSpeakerSample) "Stop Sample" else "Record Mic Sample")
                        }

                        Button(
                            onClick = { controller.enrollPendingSpeaker() },
                            enabled = state.speakerNameInput.isNotBlank() && state.enrolledSampleCountPending > 0 && !state.isInferenceRunning
                        ) {
                            Text("Enroll (${state.enrolledSampleCountPending})")
                        }

                        OutlinedButton(
                            onClick = pickEnrollFile,
                            enabled = !state.isInferenceRunning
                        ) {
                            Text("Enroll from File")
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Identify Speaker",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold
                    )

                    val thRound = (state.speakerIdThreshold * 100f).roundToInt() / 100f
                    Text("Cosine Similarity Threshold: $thRound", style = MaterialTheme.typography.labelMedium)
                    Slider(
                        value = state.speakerIdThreshold,
                        onValueChange = { controller.setSpeakerIdThreshold(it) },
                        valueRange = 0.1f..0.95f
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(
                            onClick = { controller.toggleRecordAndIdentifySpeaker() },
                            colors = if (state.isRecordingVerify) {
                                ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
                            } else {
                                ButtonDefaults.buttonColors()
                            }
                        ) {
                            Text(if (state.isRecordingVerify) "Stop & Identify" else "Identify from Mic")
                        }

                        OutlinedButton(
                            onClick = pickIdentifyFile,
                            enabled = !state.isInferenceRunning
                        ) {
                            Text("Identify from File")
                        }
                    }

                    Text(
                        text = state.speakerIdStatus,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    state.speakerIdResult?.let { res ->
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = if (res.isMatch) MaterialTheme.colorScheme.primaryContainer
                                else MaterialTheme.colorScheme.errorContainer
                            ),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(modifier = Modifier.padding(12.dp)) {
                                Text(
                                    text = if (res.isMatch) "Matched Speaker: ${res.matchedName}" else "Unknown Speaker",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Latency: ${res.latencyMs}ms • Threshold: ${res.threshold} • ${res.hardwareInfo?.shortBadge().orEmpty()}",
                                    style = MaterialTheme.typography.labelSmall
                                )
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = "Enrolled Speakers (${state.enrolledProfiles.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
        }

        items(state.enrolledProfiles) { profile ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(profile.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Text(
                            "${profile.sampleCount} voiceprint sample(s) • dim=${profile.embeddingDim}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(onClick = { controller.removeEnrolledSpeaker(profile.name) }) {
                        Text("Remove")
                    }
                }
            }
        }
    }
}
