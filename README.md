# Sherpa-ONNX Kotlin Multiplatform Module & Sample App (Android, iOS, Windows & macOS)

This repository provides a reusable Kotlin Multiplatform `:sherpa-onnx` library module along with a Compose Multiplatform sample application for **Android** (`:androidApp`), **iOS** (`iosApp`), and **Windows / macOS Desktop** (`:desktopApp`).

## Modules

- [`:sherpa-onnx`](./sherpa-onnx) — Reusable KMP speech & audio AI module (`android`, `jvm` [Windows + macOS], `iosArm64`, `iosSimulatorArm64`, `macosArm64`):
  - Pure inference, routing, VAD, diarization, speaker ID, and storage/profile contracts (`ModelStorageProvider`, `SpeakerProfileStore`) — checks model presence and resolves paths via contracts without owning model downloads, archive extraction, or media file decoding
  - Real-time microphone capture (`AudioRecord` on Android, `javax.sound.sampled` on Desktop, `AVAudioEngine` on iOS/macOS)
  - Auto Best-Fit Smart Routing (`ModelManager.resolveBestFitModel` & `SmartHybridRouter`): dedicated language-specific model first (e.g. SenseVoice for Cantonese `yue`), NVIDIA Parakeet for English (`110M`/`v2`) and 24 European languages (`0.6B v3 Euro`), and Whisper for all other languages
  - Hardware execution telemetry & verification (`CPU` / `GPU` / `NPU`: Android NNAPI + Qualcomm QNN HTP with `QnnConfig` & `prependAdspLibraryPath`, Apple CoreML, Desktop CUDA/OpenVINO/CoreML)
  - Side-by-side multi-model & multi-hardware Benchmark Runner (`CPU` vs `GPU` vs `NPU`, RTF, speedup, fallback reporting, Markdown/CSV/JSON export)
- [`:shared`](./shared) — Shared Compose Multiplatform UI (with Light / Dark / System Material 3 theme toggle), state controller, and platform delegates (storage & archive extraction, Ktor OkHttp/CIO/Darwin downloader, and MediaCodec/WAV+ffmpeg+afconvert/AVFoundation audio decoders).
- [`:androidApp`](./androidApp) — Android sample host application.
- [`:desktopApp`](./desktopApp) — Windows & macOS Desktop JVM sample host application.
- [`iosApp`](./iosApp) — SwiftUI iOS host entrypoint wrapping `MainViewControllerKt.MainViewController()`.

## Build & Run

- **Windows / macOS Desktop Sample**:
  ```powershell
  .\gradlew.bat :desktopApp:run
  ```
- **Android Debug APK**:
  ```powershell
  .\gradlew.bat :androidApp:assembleDebug
  ```
- **Run Tests**:
  ```powershell
  .\gradlew.bat :sherpa-onnx:jvmTest :shared:jvmTest
  ```
- **iOS Build (requires macOS + Xcode + `SherpaOnnx.xcframework`)**:
  Open `iosApp/` in Xcode, link `SherpaOnnx.xcframework` + `SherpaOnnx.swift` into `SherpaOnnxSwiftBridge.swift`, and run `linkDebugFrameworkIosSimulatorArm64` / Xcode build.
