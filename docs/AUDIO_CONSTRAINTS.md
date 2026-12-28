# Audio Input Constraints

> Note: Phase 2 implements 48 kHz mono foreground capture fanning out to the WAV writer, live waveform, and an anti-aliased 16 kHz detector copy. Phases 3–4 add multi-mic selection, noise-reduction copies, and file-backed `:core` sources.

## Capture vs. Detection Formats
- **Recorder capture (Phase 2+)**: 48,000 Hz PCM 16-bit signed little-endian. Prefer `UNPROCESSED` when supported, else `VOICE_RECOGNITION`, else `MIC`. Optional multi-channel/mic selection is exposed only when the device supports distinct hardware channels (Phase 3).
- **Detector stream (`:core`)**: 16,000 Hz, mono, PCM 16-bit signed normalized to `[-1.0f, 1.0f]`. In recording mode, a single capture stream fans out to the WAV writer, waveform, and a resampled 16 kHz copy for the detector.
- **Unprocessed detection input**: Noise reduction (Phase 3) produces a separate exported copy and is off by default; the detector always reads the unprocessed signal.

## Buffering
- Detection frame duration: 20–30 ms (default 20 ms / 320 samples at 16 kHz)
- Frames must be contiguous with no gaps or overlaps on the recorder writer path

## Source Rules
- **Current (Phase 1)**: `:core` validates 16 kHz, mono, PCM-16, and live microphone source.
- **Planned (Phase 4)**: File-backed audio sources will be permitted in `:core` for automated testing, benchmarking, and training/evaluation pipelines, while keeping sample-rate/channel/encoding validation enforced.

## Error Handling
- Invalid audio triggers immediate engine stop
- Error must be reported before shutdown
