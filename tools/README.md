# Phase 4 Data & Training Tools

This directory collects **CC0** (preferred) and **CC-BY** (with attribution) audio clips from Freesound and trains the small on-device **log-mel logistic classifier** used by Stage 2 of `:core`'s `KissDetector`.

> **Important rules**
> - Never commit `FREESOUND_API_KEY` or downloaded raw audio files (`tools/data/raw/` is gitignored).
> - Never include non-commercial (`NC`), no-derivatives (`ND`), or `Sampling+` licenses.
> - Split train/test **by uploader (`author`)**, never by clip, to prevent speaker/mic leakage.
> - Targets (`precision 0.90`, `recall 0.85`) apply to real phone recordings. Synthetic checks (`./gradlew :core:runEval`) are sanity tests only.

## Quickstart

```bash
export FREESOUND_API_KEY="your-key-here"
python3 tools/fetch_freesound.py

# Convert downloaded MP3 previews in tools/data/raw/ to 16 kHz mono PCM-16 WAV
# (e.g., via ffmpeg), update local_path in tools/data/manifest.csv, then train:
python3 tools/train_classifier.py
```

If the dataset is too small (`< 20` kiss clips or `< 2` uploaders per split), `train_classifier.py` prints a warning and stops without exporting fake weights.

## Synthetic Sanity Benchmark (no API key needed)

```bash
./gradlew :core:runEval
```
