package com.khidrew.transcription.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.khidrew.transcription.platform.ModelDownloadStatus
import com.khidrew.transcription.platform.rememberMediaFilePicker
import com.khidrew.transcription.platform.saveReportFile
import com.khidrew.transcription.state.SampleTab
import com.khidrew.transcription.state.SampleUiState
import com.khidrew.transcription.state.SherpaSampleController
import transcription.benchmark.BenchmarkRunner
import transcription.manager.ModelEngineType
import transcription.model.HardwareAccelerator
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun BenchmarkScreen(
    state: SampleUiState,
    controller: SherpaSampleController,
    modifier: Modifier = Modifier
) {
    val clipboard = LocalClipboardManager.current
    val pickMedia = rememberMediaFilePicker { picked ->
        if (picked != null) {
            controller.setBenchmarkFile(picked.path, picked.name)
        }
    }
    val asrModels = state.models.filter {
        it.engineType == ModelEngineType.PARAKEET ||
            it.engineType == ModelEngineType.WHISPER ||
            it.engineType == ModelEngineType.SENSE_VOICE
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Hardware Inference Configuration",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text("Platform: ${state.hardwareCaps.platformName}", style = MaterialTheme.typography.bodySmall)
                    Text("CPU: ${state.hardwareCaps.cpuDescription}", style = MaterialTheme.typography.bodySmall)
                    Text("GPU: ${state.hardwareCaps.gpuDescription}", style = MaterialTheme.typography.bodySmall)
                    Text("NPU: ${state.hardwareCaps.npuDescription}", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Sherpa-ONNX ${state.hardwareCaps.sherpaVersion} • ORT ${state.hardwareCaps.ortVersion} • Providers: ${state.hardwareCaps.supportedProviders.joinToString(", ")}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Text("Active Inference Hardware:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HardwareAccelerator.entries.forEach { acc ->
                            FilterChip(
                                selected = state.selectedAccelerator == acc,
                                onClick = { controller.setAccelerator(acc) },
                                label = { Text(acc.label) }
                            )
                        }
                    }

                    Text("Inference Threads: ${state.numThreads} / ${state.hardwareCaps.cpuCores}", style = MaterialTheme.typography.labelSmall)
                    Slider(
                        value = state.numThreads.toFloat(),
                        onValueChange = { controller.setNumThreads(it.roundToInt()) },
                        valueRange = 1f..state.hardwareCaps.cpuCores.toFloat().coerceAtLeast(1f),
                        steps = (state.hardwareCaps.cpuCores - 2).coerceAtLeast(0)
                    )

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedButton(
                            onClick = { controller.verifyHardwareAcceleration() },
                            enabled = !state.isVerifyingHardware
                        ) {
                            Text(if (state.isVerifyingHardware) "Verifying Hardware..." else "Verify Hardware / QNN")
                        }
                    }

                    state.hardwareVerificationReport?.let { report ->
                        Surface(
                            color = if (report.probeSucceeded && !report.fallbackOccurred) {
                                MaterialTheme.colorScheme.primaryContainer
                            } else {
                                MaterialTheme.colorScheme.surfaceVariant
                            },
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(10.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)
                            ) {
                                Text(
                                    text = report.summary,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Verified Provider: ${report.verifiedProvider.uppercase()} • QNN Device=${report.qnnSupportedOnDevice} • QNN Libs=${report.qnnBackendLibsPresent} • NNAPI=${report.nnapiAvailable}",
                                    style = MaterialTheme.typography.labelSmall
                                )
                                report.checks.forEach { chk ->
                                    Text("• $chk", style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Benchmark Lab (Side-by-Side Comparison)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Button(onClick = pickMedia, enabled = !state.benchmarkRunning) {
                            Text("Pick Benchmark Media")
                        }
                        OutlinedButton(
                            onClick = { controller.generateSampleAudioFile(SampleTab.BENCHMARK) },
                            enabled = !state.benchmarkRunning
                        ) {
                            Text("Generate Test WAV")
                        }
                        Button(
                            onClick = { controller.runBenchmarkSuite() },
                            enabled = !state.benchmarkRunning && (state.benchmarkFilePath != null || state.selectedMediaPath != null)
                        ) {
                            Text(if (state.benchmarkRunning) "Running..." else "Run Comparison Suite")
                        }
                    }

                    val activeFile = state.benchmarkFileName ?: state.selectedMediaName
                    if (activeFile != null) {
                        Text("Benchmark Audio: $activeFile", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text("Select Models to Compare:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        OutlinedButton(onClick = { controller.selectDownloadedBenchmarkModels() }) {
                            Text("Select Downloaded", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        asrModels.forEach { m ->
                            val isReady = state.modelStatuses[m.id] is ModelDownloadStatus.Downloaded
                            val shortName = m.name.substringBefore(" (")
                            FilterChip(
                                selected = m.id in state.benchmarkSelectedModelIds,
                                onClick = { controller.toggleBenchmarkModel(m.id) },
                                label = { Text(if (isReady) "$shortName ✓" else "$shortName (Missing)") }
                            )
                        }
                    }

                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.Center
                    ) {
                        Text("Select Hardware Targets:", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                        OutlinedButton(
                            onClick = {
                                controller.selectBenchmarkAcceleratorsPreset(
                                    setOf(HardwareAccelerator.CPU, HardwareAccelerator.GPU, HardwareAccelerator.NPU)
                                )
                            }
                        ) {
                            Text("CPU + GPU + NPU", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(HardwareAccelerator.CPU, HardwareAccelerator.GPU, HardwareAccelerator.NPU).forEach { acc ->
                            FilterChip(
                                selected = acc in state.benchmarkAccelerators,
                                onClick = { controller.toggleBenchmarkAccelerator(acc) },
                                label = { Text(acc.label) }
                            )
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = state.benchmarkCompareVad,
                            onCheckedChange = { controller.setBenchmarkCompareVad(it) }
                        )
                        Text("Compare VAD ON vs OFF", style = MaterialTheme.typography.bodySmall)
                        Spacer(modifier = Modifier.width(12.dp))
                        Checkbox(
                            checked = state.benchmarkCompareEnhancement,
                            onCheckedChange = { controller.setBenchmarkCompareEnhancement(it) }
                        )
                        Text("Include GTCRN Enhance", style = MaterialTheme.typography.bodySmall)
                    }

                    if (state.benchmarkProgressText.isNotBlank()) {
                        Text(state.benchmarkProgressText, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        if (state.benchmarkResults.isNotEmpty()) {
            val validResults = state.benchmarkResults.filter { it.error == null && it.processingTimeMs > 0 }
            if (validResults.isNotEmpty()) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("RTF Comparison (lower is faster)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            val maxRtf = (validResults.maxOf { it.rtf }.coerceAtLeast(0.05f))
                            for (r in validResults) {
                                val rtfStr = ((r.rtf * 1000f).roundToInt() / 1000f).toString()
                                val spdStr = "${((r.speedupX * 10f).roundToInt() / 10f)}x"
                                Column {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween
                                    ) {
                                        Text("${r.label} [${r.hardwareActual.label}/${r.providerUsed}]", style = MaterialTheme.typography.labelSmall)
                                        Text("RTF $rtfStr ($spdStr) • ${r.processingTimeMs}ms", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold)
                                    }
                                    val fraction = (r.rtf / maxRtf).coerceIn(0.03f, 1f)
                                    val barColor = when (r.hardwareActual) {
                                        HardwareAccelerator.NPU -> Color(0xFF7B1FA2)
                                        HardwareAccelerator.GPU -> Color(0xFF1565C0)
                                        else -> Color(0xFF00695C)
                                    }
                                    val trackColor = MaterialTheme.colorScheme.surfaceVariant
                                    Canvas(modifier = Modifier.fillMaxWidth().height(12.dp)) {
                                        drawRect(color = trackColor, size = size)
                                        drawRect(color = barColor, topLeft = Offset.Zero, size = Size(size.width * fraction, size.height))
                                    }
                                }
                            }

                            Spacer(modifier = Modifier.height(4.dp))
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = {
                                    val md = BenchmarkRunner.exportMarkdown(state.benchmarkResults)
                                    clipboard.setText(AnnotatedString(md))
                                    val path = saveReportFile("benchmark_report.md", md)
                                    controller.setBenchmarkExportMessage("Copied Markdown & saved: $path")
                                }) {
                                    Text("Export Markdown")
                                }
                                OutlinedButton(onClick = {
                                    val csv = BenchmarkRunner.exportCsv(state.benchmarkResults)
                                    clipboard.setText(AnnotatedString(csv))
                                    val path = saveReportFile("benchmark_report.csv", csv)
                                    controller.setBenchmarkExportMessage("Copied CSV & saved: $path")
                                }) {
                                    Text("Export CSV")
                                }
                                OutlinedButton(onClick = {
                                    val js = BenchmarkRunner.exportJson(state.benchmarkResults)
                                    clipboard.setText(AnnotatedString(js))
                                    val path = saveReportFile("benchmark_report.json", js)
                                    controller.setBenchmarkExportMessage("Copied JSON & saved: $path")
                                }) {
                                    Text("Export JSON")
                                }
                            }
                            if (state.benchmarkExportMessage.isNotBlank()) {
                                Text(state.benchmarkExportMessage, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }

            items(state.benchmarkResults.groupBy { it.modelName }.entries.toList()) { (modelName, runs) ->
                if (runs.size > 1) {
                    val cpuBaseline = runs.firstOrNull { it.hardwareRequested == HardwareAccelerator.CPU && it.error == null && it.processingTimeMs > 0 }
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("Model Comparison: $modelName", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                            runs.forEach { r ->
                                val rtfStr = ((r.rtf * 1000f).roundToInt() / 1000f).toString()
                                val vsCpu = if (cpuBaseline != null && r.error == null && r.processingTimeMs > 0) {
                                    val ratio = ((cpuBaseline.processingTimeMs.toFloat() / r.processingTimeMs.toFloat()) * 100f).roundToInt() / 100f
                                    " • ${ratio}x vs CPU"
                                } else ""
                                val fallbackTag = if (r.fallbackOccurred) " [Fallback->${r.providerUsed.uppercase()}]" else ""
                                Text(
                                    text = "${r.hardwareRequested.label} (${r.providerUsed.uppercase()}$fallbackTag): ${if (r.error != null) "ERR ${r.error}" else "${r.processingTimeMs}ms • RTF $rtfStr$vsCpu"}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (r.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }

            items(state.benchmarkResults) { res ->
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = if (res.error == null) MaterialTheme.colorScheme.surface else MaterialTheme.colorScheme.errorContainer
                    )
                ) {
                    Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(res.label, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        if (res.error != null) {
                            Text("Error: ${res.error}", style = MaterialTheme.typography.bodySmall)
                        } else {
                            val rtfStr = ((res.rtf * 1000f).roundToInt() / 1000f).toString()
                            val memStr = ((res.memoryDeltaMB * 10f).roundToInt() / 10f).toString()
                            val fallbackTag = if (res.fallbackOccurred) " • FALLBACK" else ""
                            Text(
                                "Req: ${res.hardwareRequested.label} → Actual: ${res.hardwareActual.label} (${res.providerUsed}$fallbackTag) • Init: ${res.initTimeMs}ms • Decode: ${res.processingTimeMs}ms • RTF: $rtfStr • Mem Δ: ${memStr}MB • Words: ${res.wordCount}",
                                style = MaterialTheme.typography.labelSmall,
                                color = if (res.fallbackOccurred) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary
                            )
                            if (res.hardwareNotes.isNotBlank()) {
                                Text(res.hardwareNotes, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (res.transcriptPreview.isNotBlank()) {
                                Text(res.transcriptPreview, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }
}
