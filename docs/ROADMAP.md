# Roadmap

Kiss Counter is evolving into a fully offline, open-source Android voice recorder with live on-device kiss counting (`com.android.kissi`).

## Phases
1. **Phase 1 — Foundation (done)**
   - Rename package/namespace/`applicationId` to `com.android.kissi`
   - Migrate `:app` to Kotlin + Jetpack Compose with Material 3 Expressive (`material3:1.5.0`, `MaterialExpressiveTheme`, dynamic colors on API 31+ with rose fallback below)
   - Set `allowBackup="false"`, keep strictly offline (no `INTERNET`), add Apache-2.0 `LICENSE`
   - GitHub Actions CI for all branches (core tests, app tests, lint, offline manifest check, debug APK artifact) and signed release APK publishing on pushes to `main` (once signing secrets are set)
2. **Phase 2 — Recorder (current)**
   - Foreground microphone service (`Pause` / `Stop` notification), 48 kHz PCM-16 fan-out to WAV writer, waveform, and 16 kHz detector copy
   - Crash recovery for partial WAVs, interruptions handling, recordings library with playback, metadata/timestamps, and M4A/AAC export
3. **Phase 3 — Microphones & Noise Reduction**
   - Probe device microphones (`getMicrophones`, API 28+), offer only genuinely supported options, optional off-by-default noise reduction producing a separate copy
4. **Phase 4 — Generic Kiss Detection**
   - Fix rapid-kiss undercounting and periodicity rejection; allow file sources in `:core`
   - Two-stage detector (recall-tuned heuristic + small on-device classifier) with documented evaluation dataset and reproducible metrics
5. **Phase 5 — Personalized Mode**
   - Guided on-device recording flow, lightweight local classifier, holdout check, delete/retrain
6. **Phase 6 — Polish & Release**
   - Haptics/reduced-motion polish, accessibility, error/permission states, rotation/process death, full README rewrite with screenshots and attributions
