#!/usr/bin/env python3
"""Train the Phase 4 log-mel logistic classifier and report uploader-split metrics.

Matches core/src/main/kotlin/com/android/kissi/core/LogMelExtractor.kt exactly:
  sampleRate = 16000 Hz, frame = 320 samples (20 ms), fft = 512,
  12 frames x 24 mel bands (80..7800 Hz) = 288 features.

Refuses to claim meaningful accuracy if the dataset is too small.
"""

from __future__ import annotations

import csv
import json
import pathlib
import sys
import wave

import numpy as np

ROOT = pathlib.Path(__file__).resolve().parent
MANIFEST_PATH = ROOT / "data" / "manifest.csv"
OUTPUT_MODEL_PATH = ROOT.parent / "app" / "src" / "main" / "assets" / "generic_kiss_model.json"

SR = 16_000
FRAME = 320
FFT_SIZE = 512
NUM_FRAMES = 12
NUM_MELS = 24
MIN_HZ = 80.0
MAX_HZ = 7800.0
MIN_POS_CLIPS = 20
MIN_UPLOADERS_PER_SPLIT = 2


def hz_to_mel(hz: float) -> float:
    return 2595.0 * np.log10(1.0 + hz / 700.0)


def mel_to_hz(mel: float) -> float:
    return 700.0 * (10.0 ** (mel / 2595.0) - 1.0)


def build_mel_filterbank() -> np.ndarray:
    num_bins = FFT_SIZE // 2 + 1
    mel_pts = np.linspace(hz_to_mel(MIN_HZ), hz_to_mel(MAX_HZ), NUM_MELS + 2)
    bins = np.clip(((FFT_SIZE + 1) * mel_to_hz(mel_pts) / SR).astype(int), 0, num_bins - 1)
    fb = np.zeros((NUM_MELS, num_bins), dtype=np.float32)
    for m in range(NUM_MELS):
        left, center, right = bins[m], bins[m + 1], bins[m + 2]
        if center > left:
            fb[m, left:center] = np.arange(left, center) - left
            fb[m, left:center] /= (center - left)
        if right > center:
            fb[m, center : right + 1] = right - np.arange(center, right + 1)
            fb[m, center : right + 1] /= (right - center)
    return fb


def read_wav_mono16k(path: pathlib.Path) -> np.ndarray:
    with wave.open(str(path), "rb") as w:
        if w.getnchannels() != 1 or w.getsampwidth() != 2 or w.getframerate() != SR:
            raise ValueError(f"{path} must be 16 kHz mono 16-bit PCM WAV")
        raw = w.readframes(w.getnframes())
    return np.frombuffer(raw, dtype="<i2").astype(np.float32) / 32768.0


def extract_peak_patch(samples: np.ndarray, fb: np.ndarray) -> np.ndarray:
    # Find loudest 20 ms frame to center the 12-frame (240 ms) patch
    n_frames = len(samples) // FRAME
    if n_frames == 0:
        return np.full(NUM_FRAMES * NUM_MELS, np.log(1e-6), dtype=np.float32)
    trimmed = samples[: n_frames * FRAME].reshape(n_frames, FRAME)
    energies = np.mean(trimmed * trimmed, axis=1)
    peak = int(np.argmax(energies))
    start = max(0, min(peak - NUM_FRAMES // 2, n_frames - NUM_FRAMES))
    frames = trimmed[start : start + NUM_FRAMES]

    window = np.hanning(FRAME).astype(np.float32)
    out = np.full((NUM_FRAMES, NUM_MELS), np.log(1e-6), dtype=np.float32)
    pad = NUM_FRAMES - len(frames)
    for t, frame in enumerate(frames):
        buf = np.zeros(FFT_SIZE, dtype=np.float32)
        buf[:FRAME] = frame * window
        spec = np.fft.rfft(buf)
        power = (spec.real ** 2 + spec.imag ** 2).astype(np.float32)
        out[pad + t] = np.log(fb @ power + 1e-6)
    return out.reshape(-1)


def train_logistic(x: np.ndarray, y: np.ndarray, lr: float = 0.08, reg: float = 0.05, steps: int = 800):
    mean = x.mean(axis=0)
    std = np.where(x.std(axis=0) > 1e-5, x.std(axis=0), 1.0)
    xn = (x - mean) / std
    w = np.zeros(xn.shape[1], dtype=np.float64)
    b = 0.0
    for _ in range(steps):
        z = np.clip(xn @ w + b, -35.0, 35.0)
        p = 1.0 / (1.0 + np.exp(-z))
        diff = p - y
        w -= lr * ((xn.T @ diff) / len(y) + reg * w)
        b -= lr * np.mean(diff)
    return w.astype(np.float32), float(b), mean.astype(np.float32), std.astype(np.float32)


def metrics(y_true: np.ndarray, y_pred: np.ndarray) -> tuple[float, float, int]:
    tp = int(np.sum((y_true == 1) & (y_pred == 1)))
    fp = int(np.sum((y_true == 0) & (y_pred == 1)))
    fn = int(np.sum((y_true == 1) & (y_pred == 0)))
    prec = tp / (tp + fp) if (tp + fp) else 0.0
    rec = tp / (tp + fn) if (tp + fn) else 0.0
    err = int(np.sum(y_pred) - np.sum(y_true))
    return prec, rec, err


def main() -> int:
    if not MANIFEST_PATH.exists():
        print(f"Missing manifest: {MANIFEST_PATH}", file=sys.stderr)
        return 1

    with MANIFEST_PATH.open("r", encoding="utf-8") as f:
        rows = list(csv.DictReader(f))

    pos_rows = [r for r in rows if r["label"] == "kiss"]
    train_authors = {r["author"] for r in rows if r["split"] == "train"}
    test_authors = {r["author"] for r in rows if r["split"] == "test"}

    if len(pos_rows) < MIN_POS_CLIPS or len(train_authors) < MIN_UPLOADERS_PER_SPLIT or len(test_authors) < MIN_UPLOADERS_PER_SPLIT:
        print(
            f"Dataset too small for a reliable evaluation "
            f"(kiss_clips={len(pos_rows)}, train_uploaders={len(train_authors)}, test_uploaders={len(test_authors)}). "
            f"Need >= {MIN_POS_CLIPS} kiss clips and >= {MIN_UPLOADERS_PER_SPLIT} uploaders per split. Stopping honestly.",
            file=sys.stderr,
        )
        return 2

    fb = build_mel_filterbank()
    x_train, y_train, x_test, y_test = [], [], [], []
    for r in rows:
        wav_path = ROOT.parent / r["local_path"]
        if not wav_path.suffix.lower() == ".wav" or not wav_path.exists():
            continue
        feat = extract_peak_patch(read_wav_mono16k(wav_path), fb)
        label = 1 if r["label"] == "kiss" else 0
        if r["split"] == "test":
            x_test.append(feat)
            y_test.append(label)
        else:
            x_train.append(feat)
            y_train.append(label)

    if not x_train or not x_test:
        print("No valid 16 kHz mono WAV files found in train/test splits.", file=sys.stderr)
        return 2

    x_tr, y_tr = np.vstack(x_train), np.array(y_train, dtype=np.float64)
    x_te, y_te = np.vstack(x_test), np.array(y_test, dtype=np.int32)

    w, b, mean, std = train_logistic(x_tr, y_tr)
    probs = 1.0 / (1.0 + np.exp(-np.clip(((x_te - mean) / std) @ w + b, -35.0, 35.0)))
    preds = (probs >= 0.55).astype(np.int32)
    prec, rec, err = metrics(y_te, preds)
    print(f"Held-out uploader test set (n={len(y_te)}): precision={prec:.3f}, recall={rec:.3f}, count_error={err}")

    OUTPUT_MODEL_PATH.parent.mkdir(parents=True, exist_ok=True)
    OUTPUT_MODEL_PATH.write_text(
        json.dumps(
            {
                "modelName": "generic-freesound-logistic-v1",
                "numFrames": NUM_FRAMES,
                "numMels": NUM_MELS,
                "bias": b,
                "weights": w.tolist(),
                "mean": mean.tolist(),
                "std": std.tolist(),
                "testPrecision": prec,
                "testRecall": rec,
                "testCountError": err,
            },
            indent=2,
        ),
        encoding="utf-8",
    )
    print(f"Exported weights to {OUTPUT_MODEL_PATH}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
