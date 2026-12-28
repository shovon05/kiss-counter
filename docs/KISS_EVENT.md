# Kiss Event Definition

## What Is a Kiss Event
A kiss event is a short, impulsive acoustic burst concentrated in the `1.4–4.3 kHz` lip-smack resonance band.

## Phase 4 Temporal Rules
- Minimum duration: `40 ms`
- Maximum duration: `300 ms`
- **Cooldown**: `150 ms` (shortened from `500 ms` so rapid successive kisses, e.g. 10 kisses 300 ms apart, are counted individually)
- **Gap merging**: `60 ms` (shortened from `100 ms` to avoid merging consecutive rapid kisses while bridging brief intra-kiss dips)
- **Periodicity rejection**: Disabled by default (`rejectPeriodic = false`) so steady-rhythm kisses are not dropped.

## Confidence & Two-Stage Confirmation
- **Stage 1**: Recall-tuned acoustic heuristic proposes candidate bursts using spectral band energy ratios, flatness, SNR, and voiced-context suppression.
- **Stage 2**: `KissClassifier` labels each candidate using a `12 × 24` log-mel spectrogram patch (`LogMelExtractor`) and peak acoustic features. Currently ships with `AcousticFallbackClassifier` until real Freesound-trained weights are generated via `tools/`.

## Rejection Rules
- Low-frequency voiced speech, sustained audio, broadband fricatives (`f`, `s`, `sh`), laughter bursts, DC offsets, and ultra-short clicks (`< 40 ms`).
- Consonant/plosive bursts attached within `100 ms` of strong voiced vowels are suppressed to avoid word-internal false counts.
