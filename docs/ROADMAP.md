# Roadmap

Kiss Counter is evolving into a fully offline, open-source Android voice recorder with live on-device kiss counting (`com.android.kissi`).

## Phases
1. **Phase 1 — Foundation (done)**
   - Rename package/namespace/`applicationId` to `com.android.kissi`
   - Migrate `:app` to Kotlin + Jetpack Compose with Material 3 Expressive (`material3:1.5.0`, `MaterialExpressiveTheme`, dynamic colors on API 31+ with rose fallback below)
   - Set `allowBackup="false"`, keep strictly offline (no `INTERNET`), add Apache-2.0 `LICENSE`
   - GitHub Actions CI for all branches (core tests, app tests, lint, offline manifest check, debug APK artifact) and signed release APK publishing on pushes to `main` (once signing secrets are set)
2. **Phase 2 — Recorder (done)**
   - Foreground microphone service (`Pause` / `Stop` notification), 48 kHz PCM-16 fan-out to WAV writer, waveform, and 16 kHz detector copy
   - Crash recovery for partial WAVs, interruptions handling, recordings library with playback, metadata/timestamps, and M4A/AAC export
3. **Phase 3 — Microphones & Noise Reduction (done)**
   - Probe device microphones (`getMicrophones`, API 28+), offer only genuinely supported options, optional off-by-default noise reduction producing a separate copy
4. **Phase 4 — Generic Kiss Detection (current — awaiting real Freesound dataset)**
   - Rapid-kiss cooldown (`150 ms`), gap (`60 ms`), periodicity rejection disabled by default, WAV file sources (`WavAudioInputSource`)
   - Two-stage pipeline (`LogMelExtractor` 12×24 + `KissClassifier` / `LogisticKissClassifier` + `AcousticFallbackClassifier`)
   - `tools/fetch_freesound.py`, `tools/train_classifier.py`, `tools/data/manifest.csv`, and `:core:runEval` ready for owner's Freesound API key
5. **Phase 5 — Personalized Mode (done)**
   - Guided 5×10 kiss flow (varied distance + short rest) + 1 negative round (talking, laughing, tapping, rustling)
   - On-device CMVN-normalized logistic regression over Phase 4 log-mel features, peak-centered manual tap lookback, adaptive distant trigger, held-out round check, local storage, delete/retrain, Generic always available
6. **Phase 6 — Polish & Release (current)**
   - Reduced-motion support, accessibility labels & live regions, permanently-denied permission flow, rotation/process-death state persistence, full README rewrite, placeholder icon retained
