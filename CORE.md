# Kiss Counter — Core Definition

## Purpose
Kiss Counter is a fully offline, open-source Android voice recorder whose headline feature is real-time, on-device kiss counting.

It records high-quality audio locally while optionally detecting and marking kiss-like ("kisi") acoustic events in real time.

## Scope
The core layer (`:core`, pure Kotlin/JVM with zero Android imports) is responsible for:

- Accepting streaming audio frames (live microphone capture in production, or file-backed sources for automated tests and offline training/evaluation)
- Continuously monitoring the unprocessed 16 kHz mono detection signal
- Proposing candidate bursts and confirming kiss-like acoustic events (heuristic stage today; heuristic + lightweight on-device classifier planned in Phase 4)
- Registering each confirmed event with timestamp and confidence
- Maintaining a running count

The Android application layer (`:app`, `com.android.kissi`) owns:
- Foreground microphone capture (48 kHz PCM-16 fan-out to recorder, waveform, and 16 kHz detector copy)
- Local recording storage, playback, rename, delete, share, and M4A/AAC export
- Optional on-device personalized training mode (Phase 5)
- Material 3 Expressive Jetpack Compose UI, settings, milestones, and offline personalization

## Non-Goals (Core Layer)
The following remain excluded from `:core`:

- UI design, layout, visual styling, or animations
- Platform-specific Android APIs, storage, or foreground service code
- Network access or cloud processing (the app is strictly offline and must never request `INTERNET`)

## Design Principle
The detection and counting logic must remain independent of:
- UI implementation
- Visual design
- Platform-specific frameworks

This ensures `:core` stays testable on pure JVM and reusable across live capture and offline WAV evaluation.
