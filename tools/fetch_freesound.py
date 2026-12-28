#!/usr/bin/env python3
"""Fetch CC0 / CC-BY kiss and negative audio clips from Freesound.

Requires FREESOUND_API_KEY in your environment (never commit your API key).
Excludes non-commercial (NC), no-derivatives (ND), and Sampling+ licenses.
Splits train/test deterministically by uploader (author), never by clip.
"""

from __future__ import annotations

import csv
import hashlib
import json
import os
import pathlib
import sys
import urllib.parse
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parent
DATA_DIR = ROOT / "data"
RAW_DIR = DATA_DIR / "raw"
MANIFEST_PATH = DATA_DIR / "manifest.csv"

ALLOWED_LICENSES = [
    'license:"Creative Commons 0"',
    'license:"Attribution"',
]

POSITIVE_QUERIES = [
    "kiss",
    "lip smack",
    "smooch",
]

NEGATIVE_QUERIES = [
    "speech",
    "laughter",
    "finger snap click",
    "table tap",
    "drinking swallow",
    "cloth rustle",
    "cough",
]


def is_permissive_license(license_url: str) -> bool:
    u = license_url.lower()
    if "nc" in u or "nd" in u or "sampling" in u:
        return False
    return "zero" in u or "publicdomain" in u or "licenses/by/" in u


def split_for_author(author: str) -> str:
    digest = hashlib.sha256(author.strip().lower().encode("utf-8")).digest()[0]
    return "test" if (digest % 5 == 0) else "train"


def api_get(url: str, token: str) -> dict:
    req = urllib.request.Request(url, headers={"Authorization": f"Token {token}"})
    with urllib.request.urlopen(req, timeout=30) as resp:
        return json.loads(resp.read().decode("utf-8"))


def download_file(url: str, dest: pathlib.Path) -> None:
    dest.parent.mkdir(parents=True, exist_ok=True)
    if dest.exists() and dest.stat().st_size > 0:
        return
    urllib.request.urlretrieve(url, dest)


def fetch_group(token: str, queries: list[str], label: str, max_per_query: int) -> list[dict]:
    rows: list[dict] = []
    seen_ids: set[str] = set()
    for query in queries:
        for lic_filter in ALLOWED_LICENSES:
            params = urllib.parse.urlencode(
                {
                    "query": query,
                    "filter": f"{lic_filter} duration:[0.1 TO 10.0]",
                    "fields": "id,name,url,username,license,duration,previews",
                    "page_size": max_per_query,
                    "sort": "score",
                }
            )
            url = f"https://freesound.org/apiv2/search/text/?{params}"
            data = api_get(url, token)
            for item in data.get("results", []):
                clip_id = str(item["id"])
                if clip_id in seen_ids:
                    continue
                lic = str(item.get("license", ""))
                if not is_permissive_license(lic):
                    continue
                preview = (item.get("previews") or {}).get("preview-hq-mp3")
                if not preview:
                    continue
                seen_ids.add(clip_id)
                author = str(item.get("username", "unknown"))
                local_path = RAW_DIR / label / f"{clip_id}.mp3"
                download_file(preview, local_path)
                rows.append(
                    {
                        "id": clip_id,
                        "url": str(item.get("url", "")),
                        "author": author,
                        "license": lic,
                        "label": label,
                        "split": split_for_author(author),
                        "local_path": str(local_path.relative_to(ROOT.parent)),
                        "duration_s": f"{float(item.get('duration', 0.0)):.3f}",
                    }
                )
    return rows


def main() -> int:
    token = os.environ.get("FREESOUND_API_KEY", "").strip()
    if not token:
        print(
            "FREESOUND_API_KEY is not set. Export it in your shell (never commit it) "
            "and re-run: FREESOUND_API_KEY=... python3 tools/fetch_freesound.py",
            file=sys.stderr,
        )
        return 1

    max_per_query = int(os.environ.get("MAX_PER_QUERY", "15"))
    DATA_DIR.mkdir(parents=True, exist_ok=True)

    rows = []
    rows.extend(fetch_group(token, POSITIVE_QUERIES, "kiss", max_per_query))
    rows.extend(fetch_group(token, NEGATIVE_QUERIES, "not_kiss", max_per_query))

    with MANIFEST_PATH.open("w", newline="", encoding="utf-8") as f:
        writer = csv.DictWriter(
            f,
            fieldnames=["id", "url", "author", "license", "label", "split", "local_path", "duration_s"],
        )
        writer.writeheader()
        writer.writerows(rows)

    pos = sum(1 for r in rows if r["label"] == "kiss")
    neg = sum(1 for r in rows if r["label"] == "not_kiss")
    print(f"Wrote {len(rows)} clips to {MANIFEST_PATH} (kiss={pos}, not_kiss={neg}).")
    print("Next: convert MP3 previews to 16 kHz mono WAV if needed and run tools/train_classifier.py.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
