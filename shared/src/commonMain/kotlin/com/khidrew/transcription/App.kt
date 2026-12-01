package com.khidrew.transcription

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.khidrew.transcription.platform.AudioDecoder
import com.khidrew.transcription.platform.PlatformDownloader
import com.khidrew.transcription.platform.PlatformModelStorage
import com.khidrew.transcription.platform.createPlatformAudioDecoder
import com.khidrew.transcription.platform.createPlatformDownloader
import com.khidrew.transcription.platform.createPlatformModelStorage
import com.khidrew.transcription.state.SampleTab
import com.khidrew.transcription.state.SherpaSampleController
import transcription.manager.ModelStorageProvider
import com.khidrew.transcription.ui.BenchmarkScreen
import com.khidrew.transcription.ui.DiarizationScreen
import com.khidrew.transcription.ui.HardwareTelemetryBanner
import com.khidrew.transcription.ui.MediaFileScreen
import com.khidrew.transcription.ui.ModelsScreen
import com.khidrew.transcription.ui.RealtimeScreen
import com.khidrew.transcription.ui.SherpaStudioTheme
import com.khidrew.transcription.ui.SpeakerIdScreen

private fun tabBadge(tab: SampleTab): String = when (tab) {
    SampleTab.MEDIA_FILE -> "File"
    SampleTab.REALTIME -> "Mic"
    SampleTab.DIARIZATION -> "Diar"
    SampleTab.SPEAKER_ID -> "ID"
    SampleTab.BENCHMARK -> "Bench"
    SampleTab.MODELS -> "Model"
}

@Composable
@Preview
fun App(
    audioDecoder: AudioDecoder = remember { createPlatformAudioDecoder() },
    storageProvider: PlatformModelStorage = remember { createPlatformModelStorage() },
    downloaderFactory: (ModelStorageProvider) -> PlatformDownloader = { storage -> createPlatformDownloader(storage) }
) {
    val controller = remember(audioDecoder, storageProvider, downloaderFactory) {
        SherpaSampleController(
            storageProvider = storageProvider,
            downloader = downloaderFactory(storageProvider),
            audioDecoder = audioDecoder
        )
    }
    val state by controller.state.collectAsState()
    val platform = remember { getPlatform() }

    SherpaStudioTheme(themeMode = state.themeMode) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .safeDrawingPadding()
        ) {
            val useRail = maxWidth >= 780.dp

            Scaffold(
                topBar = {
                    HardwareTelemetryBanner(
                        hardwareInfo = state.activeHardwareInfo,
                        isRunning = state.isInferenceRunning,
                        activeTaskLabel = state.activeTaskLabel,
                        platformName = platform.name,
                        themeMode = state.themeMode,
                        onCycleTheme = { controller.cycleThemeMode() }
                    )
                },
                bottomBar = {
                    if (!useRail) {
                        NavigationBar {
                            SampleTab.entries.forEach { tab ->
                                NavigationBarItem(
                                    selected = state.activeTab == tab,
                                    onClick = { controller.selectTab(tab) },
                                    icon = { Text(tabBadge(tab)) },
                                    label = { Text(tab.label, maxLines = 1) }
                                )
                            }
                        }
                    }
                }
            ) { innerPadding ->
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                ) {
                    if (useRail) {
                        NavigationRail(
                            modifier = Modifier
                        ) {
                            SampleTab.entries.forEach { tab ->
                                NavigationRailItem(
                                    selected = state.activeTab == tab,
                                    onClick = { controller.selectTab(tab) },
                                    icon = { Text(tabBadge(tab)) },
                                    label = { Text(tab.label) }
                                )
                            }
                        }
                    }

                    Column(modifier = Modifier.fillMaxSize().weight(1f)) {
                        // Apply innerPadding cleanly on content area
                        val contentModifier = Modifier.fillMaxSize()
                        when (state.activeTab) {
                            SampleTab.MEDIA_FILE -> MediaFileScreen(state, controller, contentModifier)
                            SampleTab.REALTIME -> RealtimeScreen(state, controller, contentModifier)
                            SampleTab.DIARIZATION -> DiarizationScreen(state, controller, contentModifier)
                            SampleTab.SPEAKER_ID -> SpeakerIdScreen(state, controller, contentModifier)
                            SampleTab.BENCHMARK -> BenchmarkScreen(state, controller, contentModifier)
                            SampleTab.MODELS -> ModelsScreen(state, controller, contentModifier)
                        }
                    }
                }
            }
        }
    }
}
