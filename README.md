# Sherpa-ONNX Kotlin Multiplatform Module & Sample App (Android & Windows)

This repository provides a reusable Kotlin Multiplatform `:sherpa-onnx` library module (adapted and extended from NotelyVoicePro's transcription module and `sherpa-onnx` Android/JVM bindings) along with a Compose Multiplatform sample application for **Android** (`:androidApp`) and **Windows** (`:desktopApp`).

## Modules

- [`:sherpa-onnx`](./sherpa-onnx) — Reusable KMP speech & audio AI module (`android` + `jvm`):
  - Pure inference, routing, VAD, diarization, speaker ID, and storage/profile contracts (`ModelStorageProvider`, `SpeakerProfileStore`) — checks model presence and resolves paths via contracts without owning model downloads, archive extraction, or media file decoding
  - Real-time microphone capture (`AudioRecord` on Android, `javax.sound.sampled` on Windows)
  - ASR Engines: NVIDIA Parakeet (English & 25 European languages), Whisper (99+ languages), SenseVoice (Cantonese `yue` / Mandarin / English / Japanese / Korean), and Online Streaming Zipformer
  - Spoken Language Identification (Whisper SLID) & Smart Hybrid Routing
  - Silero Neural VAD & GTCRN Speech Enhancement
  - Offline Speaker Diarization (Pyannote Segmentation 3.0 + 3D-Speaker ERes2Net)
  - Speaker Identification & Verification (enrollment + JSON codec)
  - Hardware execution telemetry & selector (`CPU` / `GPU` / `NPU`)
  - Comparative Benchmark Runner with Markdown / CSV / JSON report export
- [`:shared`](./shared) — Shared Compose Multiplatform UI, state controller, and platform implementations (model storage & archive extraction, Ktor OkHttp/CIO model downloader, and Android `MediaExtractor`/`MediaCodec` + Windows WAV/`ffmpeg` pipe audio decoders) for the 6-tab sample studio (`Media File`, `Realtime`, `Diarize`, `Speaker ID`, `Bench & HW`, `Models`).
- [`:androidApp`](./androidApp) — Android sample host application.
- [`:desktopApp`](./desktopApp) — Windows Desktop JVM sample host application.

## Build & Run

- **Windows Desktop Sample**:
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
