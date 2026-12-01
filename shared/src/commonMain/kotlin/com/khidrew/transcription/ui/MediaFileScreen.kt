package com.khidrew.transcription.ui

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.khidrew.transcription.platform.rememberMediaFilePicker
import com.khidrew.transcription.state.SampleTab
import com.khidrew.transcription.state.SampleUiState
import com.khidrew.transcription.state.SherpaSampleController
import com.khidrew.transcription.platform.ModelDownloadStatus
import transcription.manager.DefaultModelsCatalog
import transcription.model.TranscriptLine
import transcription.model.TranscriptionEngineType
import kotlin.math.roundToInt

private val LANGUAGE_PRESETS = listOf(
    "auto" to "Auto (SLID)",
    "en" to "English",
    "yue" to "Cantonese (yue)",
    "fr" to "French (Euro)",
    "de" to "German (Euro)",
    "es" to "Spanish (Euro)",
    "it" to "Italian (Euro)",
    "pt" to "Portuguese (Euro)",
    "ar" to "Arabic",
    "zh" to "Mandarin",
    "ja" to "Japanese",
    "ko" to "Korean"
)

@Composable
fun MediaFileScreen(
    state: SampleUiState,
    controller: SherpaSampleController,
    modifier: Modifier = Modifier
) {
    val pickMedia = rememberMediaFilePicker { picked ->
        if (picked != null) {
            controller.setMediaFile(picked.path, picked.name)
        }
    }
    val enhancerReady = state.modelStatuses[DefaultModelsCatalog.GTCRN_SPEECH_ENHANCER.id] is ModelDownloadStatus.Downloaded
    val vadReady = state.modelStatuses[DefaultModelsCatalog.SILERO_VAD.id] is ModelDownloadStatus.Downloaded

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
                    MediaPickerCard(
                        state = state,
                        controller = controller,
                        enhancerReady = enhancerReady,
                        onPickMedia = pickMedia
                    )
                    EngineAndLanguageConfigCard(
                        state = state,
                        controller = controller,
                        vadReady = vadReady,
                        enhancerReady = enhancerReady
                    )
                }

                Column(
                    modifier = Modifier
                        .weight(1.05f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    MediaActionAndMetricsCard(state = state, controller = controller)
                    MediaTranscriptListCard(
                        lines = state.fileLines,
                        hasMedia = state.selectedMediaPath != null,
                        modifier = Modifier.fillMaxWidth().weight(1f)
                    )
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                item {
                    MediaPickerCard(
                        state = state,
                        controller = controller,
                        enhancerReady = enhancerReady,
                        onPickMedia = pickMedia
                    )
                }
                item {
                    EngineAndLanguageConfigCard(
                        state = state,
                        controller = controller,
                        vadReady = vadReady,
                        enhancerReady = enhancerReady
                    )
                }
                item {
                    MediaActionAndMetricsCard(state = state, controller = controller)
                }
                items(state.fileLines) { line ->
                    TranscriptLineCard(line = line)
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MediaPickerCard(
    state: SampleUiState,
    controller: SherpaSampleController,
    enhancerReady: Boolean,
    onPickMedia: () -> Unit
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "Media File Transcription (Audio & Video)",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Supports WAV, MP3, M4A, AAC, OGG, OPUS, FLAC, MP4, MKV, WEBM, MOV.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Button(onClick = onPickMedia, enabled = !state.isInferenceRunning) {
                    Text("Pick Media File")
                }
                OutlinedButton(
                    onClick = { controller.generateSampleAudioFile(SampleTab.MEDIA_FILE) },
                    enabled = !state.isInferenceRunning
                ) {
                    Text("Generate Test WAV")
                }
                OutlinedButton(
                    onClick = { controller.detectLanguageOnSelectedFile() },
                    enabled = state.selectedMediaPath != null && !state.isInferenceRunning
                ) {
                    Text("Detect Language (SLID)")
                }
                OutlinedButton(
                    onClick = { controller.runSpeechEnhancementPreview() },
                    enabled = state.selectedMediaPath != null && enhancerReady && !state.isInferenceRunning
                ) {
                    Text(if (enhancerReady) "Enhance Audio (GTCRN)" else "Enhancer Not Downloaded")
                }
            }

            if (state.selectedMediaName != null) {
                Text(
                    text = "Selected: ${state.selectedMediaName}",
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun MediaActionAndMetricsCard(
    state: SampleUiState,
    controller: SherpaSampleController
) {
    val clipboard = LocalClipboardManager.current
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = { controller.transcribeSelectedMediaFile() },
                    enabled = state.selectedMediaPath != null && !state.isInferenceRunning
                ) {
                    Text(if (state.isInferenceRunning) "Running..." else "Transcribe Media")
                }
                OutlinedButton(
                    onClick = {
                        val text = state.fileFullText.ifBlank {
                            state.fileLines.joinToString("\n") { "${it.formatTimestamp()} ${it.text}" }
                        }
                        if (text.isNotBlank()) {
                            clipboard.setText(AnnotatedString(text))
                        }
                    },
                    enabled = state.fileLines.isNotEmpty() || state.fileFullText.isNotBlank()
                ) {
                    Text("Copy Transcript")
                }
            }

            if (state.fileProgressPercent in 1..99) {
                LinearProgressIndicator(
                    progress = { state.fileProgressPercent / 100f },
                    modifier = Modifier.fillMaxWidth()
                )
            }

            Text(
                text = state.fileStatusText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (state.fileDetectedLanguage != null || state.fileEngineUsed.isNotBlank()) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    state.fileDetectedLanguage?.let { lang ->
                        Text(
                            text = "Language: ${lang.displayName} (${lang.languageCode})",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    if (state.fileEngineUsed.isNotBlank()) {
                        val rtfRound = (state.fileRtf * 1000f).roundToInt() / 1000f
                        val durRound = (state.fileAudioDurationSec * 10f).roundToInt() / 10f
                        Text(
                            text = "Engine: ${state.fileEngineUsed} • ${durRound}s audio in ${state.fileProcessingMs}ms (RTF $rtfRound)",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    if (state.fileEnhancementMs > 0) {
                        Text(
                            text = "Enhanced in ${state.fileEnhancementMs}ms",
                            style = MaterialTheme.typography.labelMedium
                        )
                    }
                }
            }

            state.enhancementPreview?.let { enh ->
                val inDb = (enh.inputRmsDb * 10f).roundToInt() / 10f
                val outDb = (enh.outputRmsDb * 10f).roundToInt() / 10f
                Text(
                    text = "GTCRN Preview: ${enh.processingTimeMs}ms • RMS ${inDb}dBFS -> ${outDb}dBFS • ${enh.hardwareInfo?.shortBadge().orEmpty()}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.tertiary
                )
            }
        }
    }
}

@Composable
private fun MediaTranscriptListCard(
    lines: List<TranscriptLine>,
    hasMedia: Boolean,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(14.dp)) {
            Text(
                text = "Transcription Output (${lines.size})",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            if (lines.isEmpty()) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (hasMedia) {
                            "Media ready. Click 'Transcribe Media' to start."
                        } else {
                            "Pick a media file or generate a test WAV on the left to begin."
                        },
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(lines) { line ->
                        TranscriptLineCard(line = line)
                    }
                }
            }
        }
    }
}

@Composable
private fun TranscriptLineCard(line: TranscriptLine) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f))
    ) {
        Column(modifier = Modifier.padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = line.formatTimestamp(),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Bold
                )
                if (!line.speaker.isNullOrBlank()) {
                    Text(
                        text = line.speaker!!,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.tertiary,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = line.text,
                style = MaterialTheme.typography.bodyLarge
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun EngineAndLanguageConfigCard(
    state: SampleUiState,
    controller: SherpaSampleController,
    vadReady: Boolean,
    enhancerReady: Boolean,
    showDiarizationToggle: Boolean = true
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = "Model Routing, Language & Pipeline",
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )

            Text("Engine Mode:", style = MaterialTheme.typography.labelSmall)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    TranscriptionEngineType.AUTO_ROUTER to "Auto Router",
                    TranscriptionEngineType.PARAKEET_ONNX to "Parakeet (EN/Euro)",
                    TranscriptionEngineType.WHISPER_ONNX to "Whisper (99+)",
                    TranscriptionEngineType.SENSE_VOICE_ONNX to "SenseVoice (Cantonese/CJK)"
                ).forEach { (mode, label) ->
                    FilterChip(
                        selected = state.engineMode == mode,
                        onClick = { controller.setEngineMode(mode) },
                        label = { Text(label) }
                    )
                }
            }

            if (state.engineMode == TranscriptionEngineType.AUTO_ROUTER) {
                val resolvedModel = controller.resolveAutoBestFitPreview(state.selectedLanguage)
                val autoSummary = if (resolvedModel != null) {
                    "Auto Best-Fit (${state.selectedLanguage}) → ${resolvedModel.name}"
                } else {
                    "Auto Best-Fit (SLID): Language-Specific (e.g. Cantonese) → Parakeet (EN / 25 Euro) → Whisper (Other)"
                }
                Text(
                    text = autoSummary,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Text("Parakeet Model (EN / Euro):", style = MaterialTheme.typography.labelSmall)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    DefaultModelsCatalog.PARAKEET_TDT_110M,
                    DefaultModelsCatalog.PARAKEET_TDT_0_6B_V2,
                    DefaultModelsCatalog.PARAKEET_TDT_0_6B_V3_EURO
                ).forEach { m ->
                    FilterChip(
                        selected = state.selectedParakeetId == m.id,
                        onClick = { controller.setSelectedParakeet(m.id) },
                        label = { Text(m.name.removePrefix("NVIDIA ")) }
                    )
                }
            }

            Text("Whisper Model:", style = MaterialTheme.typography.labelSmall)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                listOf(
                    DefaultModelsCatalog.WHISPER_TINY,
                    DefaultModelsCatalog.WHISPER_BASE,
                    DefaultModelsCatalog.WHISPER_SMALL
                ).forEach { m ->
                    FilterChip(
                        selected = state.selectedWhisperId == m.id,
                        onClick = { controller.setSelectedWhisper(m.id) },
                        label = { Text(m.name.removeSuffix(" Multilingual ONNX")) }
                    )
                }
            }

            Text("Target Language:", style = MaterialTheme.typography.labelSmall)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                LANGUAGE_PRESETS.forEach { (code, label) ->
                    FilterChip(
                        selected = state.selectedLanguage == code,
                        onClick = { controller.setSelectedLanguage(code) },
                        label = { Text(label) }
                    )
                }
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(16.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = state.enableVad && vadReady,
                        onCheckedChange = { controller.setEnableVad(it) },
                        enabled = vadReady
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (vadReady) "Silero VAD" else "VAD (not downloaded)", style = MaterialTheme.typography.bodySmall)
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    Switch(
                        checked = state.enableEnhancement && enhancerReady,
                        onCheckedChange = { controller.setEnableEnhancement(it) },
                        enabled = enhancerReady
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(if (enhancerReady) "Speech Enhance (GTCRN)" else "Enhancer (not downloaded)", style = MaterialTheme.typography.bodySmall)
                }

                if (showDiarizationToggle) {
                    val diarizeReady = state.modelStatuses[DefaultModelsCatalog.PYANNOTE_SEGMENTATION_3.id] is ModelDownloadStatus.Downloaded &&
                        state.modelStatuses[DefaultModelsCatalog.SPEAKER_3DSPEAKER_ERES2NET.id] is ModelDownloadStatus.Downloaded
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = state.enableDiarizationInFile && diarizeReady,
                            onCheckedChange = { controller.setEnableDiarizationInFile(it) },
                            enabled = diarizeReady
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(if (diarizeReady) "Speaker Diarization" else "Diarize (models missing)", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}
