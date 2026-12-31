# Kiss Counter

An open-source, fully offline Android voice recorder whose headline feature is live on-device kiss counting (`com.android.kissi`).

Part of my machine learning projects — exploring lightweight, fully on-device audio classification and personalized model training in pure Kotlin.

- **Fully offline**: Zero `INTERNET` permission (enforced automatically by CI). Recordings, kiss timestamps, and your personal model stay in private app storage with `android:allowBackup="false"`.
- **Material 3 Expressive UI**: Jetpack Compose with wallpaper dynamic colors on Android 12+ (warm rose light/dark fallback on API 24–30), soft haptics, and system reduced-motion support.
- **License**: [Apache-2.0](LICENSE).

---

## Features

- **Home**: Toggle between **Voice only** and **Voice + Kiss**, then tap **Record**.
- **Foreground Recording**: Captures `48 kHz` mono PCM-16 audio (preferring `UNPROCESSED`, then `VOICE_RECOGNITION`, then `MIC`) via a microphone foreground service with **Pause / Resume** and **Stop** notification controls. Fans one capture stream out to:
  1. Crash-safe WAV writer (periodic header patching + startup recovery for partial `.wav.tmp` files)
  2. Live dB-scaled scrolling waveform meter
  3. Anti-aliased `16 kHz` resampled copy for live kiss detection (in **Voice + Kiss** mode)
- **Recordings Library**: Play, rename, delete, share original **WAV** or offline-exported **M4A (AAC)**, view kiss counts, scrub a waveform timeline with **kiss markers**, and jump straight to any kiss using timestamp chips.
- **Noise Reduction (Separate Copy)**: Off by default. Produces a separate cleaned WAV copy via offline 512-point FFT overlap-add Wiener filtering while keeping the original file untouched. Kiss detection always reads the unprocessed signal.
- **Microphone Info**: Lists physical microphones reported by Android (`getMicrophones`, API 28+), checks genuine stereo channel differences, and falls back clearly to mono when unsupported.
- **Generic & Personalized Detection**:
  - **Generic mode**: Two-stage `:core` pipeline (`150 ms` cooldown, `60 ms` gap merge, spectral-band + voiced-context rejection, `12×24` log-mel features, pluggable classifier).
  - **Personalized mode**: Guided offline calibration (`5 × 10` kisses at varied distances + `15 s` "Not kisses" round) trained directly on the phone with distance-invariant CMVN normalization, delayed manual-tap peak lookback, held-out round validation, **Retrain**, and **Delete**. Works in airplane mode.
- **Gift Personalization & Milestones**: Recipient name, love note, milestones, sensitivity slider, cozy haptics toggle, and kiss jar reset in Settings.

---

## Project Structure

```text
kiss-counter/
├── core/     # Pure Kotlin/JVM engine & ML pipeline (zero Android imports)
├── app/      # Android Compose app (`com.android.kissi`, minSdk 24, targetSdk 37)
├── tools/    # Freesound CC0/CC-BY fetcher & uploader-split classifier trainer
└── docs/     # Audio constraints, detection rules, lifecycle & roadmap
```

---

## Testing & Building (GitHub Actions)

No local Android SDK is required:
- Every push to **any branch** runs `:core:test`, `:core:runEval` (synthetic sanity check), `:app:testDebugUnitTest`, `:app:lintDebug`, `:app:assembleDebug`, verifies the merged manifest contains **no `INTERNET` permission**, and uploads **`kiss-counter-debug-apk`**.
- Every push to **`main`** also signs and publishes the release APK + SHA-256 checksum to **GitHub Releases** once the 4 signing secrets are configured (`KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`).
- Pull requests from forks never receive signing secrets.

To run pure-JVM tests locally:
```bash
./gradlew :core:test
./gradlew :core:runEval
```

---

## Data Attributions

Real-audio training uses **CC0** (preferred) and **CC-BY** clips fetched locally via [`tools/fetch_freesound.py`](tools/fetch_freesound.py) with ID, URL, author, and license recorded in [`tools/data/manifest.csv`](tools/data/manifest.csv). Non-commercial (`NC`) and no-derivatives (`ND`) licenses are excluded.

*No external Freesound audio clips are bundled in this repository yet.*
