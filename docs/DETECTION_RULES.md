# Kiss Detection Rules

> Note: This document describes the target architecture alongside the current Phase 1 heuristic baseline.

## Current Baseline (Phase 1)
- `:core` currently uses a hand-tuned acoustic heuristic (`KissDetector`) operating on 20 ms frames (`16 kHz`, mono, PCM-16).
- Known limitations tracked for Phase 4:
  - 500 ms cooldown plus 100 ms gap merging can undercount rapid successive kisses.
  - Periodicity rejection can suppress kisses given in a steady rhythm.
  - Non-live audio sources are currently rejected, blocking WAV-based testing and evaluation.

## Target Pipeline (Phases 4–5)
- **Stage 1 (Candidate Proposal)**: Recall-tuned heuristic proposes candidate acoustic bursts.
- **Stage 2 (On-Device Classifier)**: A small offline classifier (log-mel input, LiteRT or plain Kotlin) confirms each candidate as kiss / not kiss.
- **Confidence Threshold**: Configurable threshold applied per candidate/model score.
- **Cooldown**: Shortened (starting near 150 ms) so rapid successive kisses (e.g., 300 ms apart) are counted individually.
- **Personalized Mode (Phase 5)**: Optional on-device lightweight classifier trained from guided user recordings, stored locally alongside the always-available generic model.

## Event Emission
- One confirmed detection emits exactly one `KissEvent` with timestamp, confidence, duration, and updated count.
- Counter increments by 1 on confirmation.
