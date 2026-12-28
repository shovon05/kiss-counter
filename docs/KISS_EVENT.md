# Kiss Event Definition

## What Is a Kiss Event
A kiss event is a short, impulsive acoustic burst consistent with lip contact and release.

## Current Baseline (Phase 1) vs. Phase 4 Plan
- Minimum duration: 40 ms
- Maximum duration: 300 ms
- **Cooldown**: Currently 500 ms in `KissDetector` (planned to be shortened near 150 ms in Phase 4 to avoid undercounting rapid successive kisses, e.g., 10 kisses 300 ms apart).
- **Gap merging**: Currently 100 ms in `KissDetector` (to be revisited in Phase 4 alongside the shorter cooldown).

## Confidence
- Current heuristic aggregates frame confidence across candidate bursts.
- In Phase 4, a recall-tuned heuristic proposes candidates and a small on-device classifier confirms kiss vs. non-kiss.

## Rejection Rules
- Low-frequency voiced speech, continuous audio, DC offsets, and ultra-short mechanical clicks (`< 40 ms`) are rejected.
- **Periodic sounds**: Currently rejected by `KissDetector`; planned to be removed or relaxed in Phase 4 because steady-rhythm kisses can be dropped falsely.
