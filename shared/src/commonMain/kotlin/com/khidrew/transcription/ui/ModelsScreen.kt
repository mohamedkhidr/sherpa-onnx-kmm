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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.khidrew.transcription.platform.rememberDirectoryPicker
import com.khidrew.transcription.state.SampleUiState
import com.khidrew.transcription.state.SherpaSampleController
import com.khidrew.transcription.platform.ModelDownloadStatus
import transcription.manager.AsrModelInfo

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ModelsScreen(
    state: SampleUiState,
    controller: SherpaSampleController,
    modifier: Modifier = Modifier
) {
    var pendingImportModel by remember { mutableStateOf<AsrModelInfo?>(null) }
    val pickDir = rememberDirectoryPicker { dirPath ->
        val model = pendingImportModel
        pendingImportModel = null
        if (dirPath != null && model != null) {
            controller.importLocalModel(model, dirPath)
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
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Sherpa-ONNX Model Manager", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Text(
                        "Models directory: ${state.modelRootPath}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (state.modelActionMessage.isNotBlank()) {
                        Text(
                            state.modelActionMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    OutlinedButton(onClick = { controller.refreshModels() }) {
                        Text("Refresh Disk Status")
                    }
                }
            }
        }

        items(state.models) { model ->
            val status = state.modelStatuses[model.id] ?: ModelDownloadStatus.NotDownloaded
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = if (status is ModelDownloadStatus.Downloaded) {
                        MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.45f)
                    } else {
                        MaterialTheme.colorScheme.surface
                    }
                )
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(
                            model.name,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            "${model.sizeMB} MB",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(model.description, style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Type: ${model.engineType.name} • Languages: ${model.supportedLanguages.take(6).joinToString(", ")}${if (model.supportedLanguages.size > 6) "..." else ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    when (status) {
                        is ModelDownloadStatus.NotDownloaded -> {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { controller.downloadModel(model) }) {
                                    Text("Download")
                                }
                                OutlinedButton(onClick = {
                                    pendingImportModel = model
                                    pickDir()
                                }) {
                                    Text("Import Folder")
                                }
                            }
                        }
                        is ModelDownloadStatus.Downloading -> {
                            LinearProgressIndicator(
                                progress = { (status.progressPercent / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "${status.progressPercent.toInt()}% (${status.downloadedMB} / ${status.totalMB})",
                                    style = MaterialTheme.typography.labelSmall
                                )
                                OutlinedButton(onClick = { controller.cancelDownload(model) }) {
                                    Text("Cancel")
                                }
                            }
                        }
                        is ModelDownloadStatus.Extracting -> {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(status.message, style = MaterialTheme.typography.labelSmall)
                        }
                        is ModelDownloadStatus.Downloaded -> {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "Downloaded ✓",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = MaterialTheme.colorScheme.primary,
                                    fontWeight = FontWeight.Bold
                                )
                                OutlinedButton(onClick = { controller.deleteModel(model) }) {
                                    Text("Delete")
                                }
                            }
                        }
                        is ModelDownloadStatus.Error -> {
                            Text("Error: ${status.message}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                            Button(onClick = { controller.downloadModel(model) }) {
                                Text("Retry Download")
                            }
                        }
                    }
                }
            }
        }
    }
}
