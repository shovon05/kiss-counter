# Kiss Counter 💋

A real-time, 100% on-device Android audio event counter that listens for kiss-like ("kisi") acoustic bursts and celebrates every moment — built as a personal gift with a clean, platform-agnostic Kotlin core engine.

---

## ✨ Features

### Core Acoustic Engine (`:core`)
- **UI-Agnostic & Thread-Safe**: Decoupled producer–consumer pipeline (`ArrayBlockingQueue` bounded FIFO, dropping oldest frames on overflow so audio capture never blocks).
- **Zero-Allocation DSP Feature Extraction**: Computes RMS amplitude, peak amplitude, crest factor, zero-crossing rate (ZCR), and high-frequency energy ratio per 20 ms frame (`16 kHz`, mono, `PCM-16`).
- **Stateful Kiss Detector**: Implements the full operational state machine (`INITIALIZED → LISTENING → ANALYZING → COOLDOWN → ERROR`):
  - **Adaptive Noise Floor**: Continuously tracks quiet ambient room levels to adjust SNR dynamically.
  - **Temporal Gating & Merging**: Enforces `40–300 ms` burst durations, merges brief intra-kiss dips up to `100 ms`, and applies a `500 ms` cooldown to prevent double-counting.
  - **False-Positive Rejection**: Filters out DC offsets, low-frequency voiced speech, ultra-short mechanical clicks (`< 40 ms`), continuous audio (`> 300 ms`), and periodic ticks/metronomes.
  - **Strict Format Validation**: Rejects invalid sample rates, channel counts, encodings, or non-live sources before starting.

### Android Gift App (`:app`)
- **Personalized Gift Header**: Displays your beloved's name (`For My Love 💋`) and a custom love note — both editable anytime inside the app.
- **Interactive Heart Centerpiece**: Pulses gently with live microphone levels, bounces with a celebratory heartbeat animation, and releases floating hearts when a kiss is counted.
- **Heartbeat Haptics & Milestones**: Optional lub-dub haptic feedback and sweet milestone messages (`1`, `5`, `10`, `25`, `50`, `100`, `250`, `500`, `1,000` kisses).
- **Persistent Jar**: Saves total kisses, today's tally (auto-resets at midnight), sensitivity level, and haptic preference locally via `SharedPreferences`.
- **100% Offline**: All audio is processed on-device — the app must never request `INTERNET` permission. (Local voice recording and library playback are planned in Phase 2.)

---

## 🏗 Architecture

Audio data flows strictly in one direction:

```text
AudioInputSource (16 kHz Mono PCM-16, 20 ms frames)
        │
        ▼
SimpleKissEngine (Bounded FIFO Queue + Processing Thread)
        │
        ▼
AcousticFeatureExtractor ──► KissDetector (State Machine + Cooldown)
        │
        ▼
KissEvent (timestamp, confidence, count, duration) ──► MainActivity UI
```

---

## 📁 Project Structure

```text
kiss-counter/
├── core/                              # Pure Kotlin/JVM module (zero Android dependencies)
│   ├── build.gradle.kts
│   └── src/
│       ├── main/kotlin/com/android/kissi/core/
│       │   ├── AcousticFeatures.kt    # Zero-allocation DSP feature extractor
│       │   ├── AudioFormatSpec.kt     # 16kHz mono PCM-16 validation contract
│       │   ├── AudioInputSource.kt    # Platform-agnostic audio source interface
│       │   ├── DetectorState.kt       # Internal detector state machine enum
│       │   ├── EngineDemo.kt          # Runnable CLI demo with synthetic audio
│       │   ├── EngineError.kt         # Structured error codes & payload
│       │   ├── EngineState.kt         # Public engine lifecycle state enum
│       │   ├── KissDetector.kt        # Stateful kiss burst detector & rejection rules
│       │   ├── KissEngine.kt          # Public engine API & KissEvent model
│       │   ├── MockAudioInputSource.kt# Synthetic kiss, speech, click & silence generator
│       │   └── SimpleKissEngine.kt    # Thread-safe producer-consumer engine
│       └── test/kotlin/com/android/kissi/core/
│           ├── AcousticFeatureExtractorTest.kt
│           ├── KissDetectorTest.kt
│           └── SimpleKissEngineTest.kt
├── app/                               # Android application module
│   ├── build.gradle.kts
│   └── src/
│       ├── main/
│       │   ├── AndroidManifest.xml
│       │   ├── kotlin/com/android/kissi/
│       │   │   ├── android/adapter/AndroidAudioInputSource.kt
│       │   │   ├── ui/
│       │   │   │   ├── components/
│       │   │   │   ├── theme/
│       │   │   │   ├── KissCounterScreen.kt
│       │   │   │   └── SettingsScreen.kt
│       │   │   ├── GiftMilestones.kt
│       │   │   ├── GiftPreferences.kt
│       │   │   └── MainActivity.kt
│       │   └── res/                   # Themes, strings, adaptive launcher icon
│       └── test/kotlin/com/android/kissi/
│           └── GiftMilestonesTest.kt
├── docs/                              # Architecture & specification documents
├── .github/workflows/ci.yml           # CI: core JVM tests + Android unit tests + Debug APK
├── build.gradle.kts
├── settings.gradle.kts
└── gradle.properties
```

---

## 🧪 Running Unit Tests & CLI Demo

The `:core` module is pure Kotlin/JVM and runs without needing an Android SDK:

```bash
# Run all core unit tests (JUnit 5)
./gradlew :core:test

# Run the interactive synthetic audio demo
./gradlew :core:runDemo
```

---

## 📱 Building & Installing the Android APK

### Option 1: Download from GitHub Actions (No Local Android Studio Required)
Every push to any branch runs the CI workflow in [`.github/workflows/ci.yml`](.github/workflows/ci.yml), executes `:core:test`, `:app:testDebugUnitTest`, `:app:lintDebug`, verifies the manifest has no `INTERNET` permission, and uploads **`kiss-counter-debug-apk`** (`app-debug.apk`). Pushes to `main` also publish a signed release APK to GitHub Releases once the signing secrets are configured.

### Option 2: Build Locally (with Android SDK)
1. Open the repository in **Android Studio** (or set `ANDROID_HOME` / `local.properties`).
2. Run Android unit tests and build the APK:
   ```bash
   ./gradlew :app:testDebugUnitTest :app:assembleDebug
   ```
3. Install onto a connected phone via ADB:
   ```bash
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

---

## 📄 Documentation
- [`ARCHITECTURE.md`](ARCHITECTURE.md) — Core pipeline & component boundaries
- [`CORE.md`](CORE.md) — Core scope & design principles
- [`docs/AUDIO_CONSTRAINTS.md`](docs/AUDIO_CONSTRAINTS.md) — Hardware audio format rules
- [`docs/ENGINE_API.md`](docs/ENGINE_API.md) — Public engine commands, state, and callbacks
- [`docs/ENGINE_STATE_MACHINE.md`](docs/ENGINE_STATE_MACHINE.md) — Detector operational state machine
- [`docs/DETECTION_RULES.md`](docs/DETECTION_RULES.md) — Confidence, stability, and cooldown rules
- [`docs/KISS_EVENT.md`](docs/KISS_EVENT.md) — Acoustic burst duration & rejection rules
