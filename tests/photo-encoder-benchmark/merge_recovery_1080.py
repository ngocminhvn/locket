#!/usr/bin/env python3
"""Merge the killed plan-1080 partial data with the recovery runs.

Incident (2026-11-30 ~16:44 UTC): the phase-1 plan-1080 bench process
(PID 1939) was SIGKILLed (rc=137) mid-way through picsum_1025.jpg, most
likely by the VM/runtime under memory pressure (no dmesg OOM line is
visible from inside the sandbox; bench VmHWM had reached ~1.7 GiB on
photo_like_1080 and the 2048 px lossless attempts allocate heavily).
7 images were complete (160 samples each); picsum_1025 had 87/160.

Recovery: the 3 remaining images (picsum_1025/1080/1029) were re-run one
at a time with the SAME phase-1 binary and the same plan-1080 warmup/reps
(5/20), but WITHOUT M6 (7 configs). M6 was already decisively excluded on
1080 px evidence (6-19x slower than BASE, no quality gain), so its 2048 px
numbers for these 3 images add nothing to the recommendation; dropping it
also removes the single most expensive encode from the memory cliff that
killed the first run. The shuffle seed differs per image (img_idx is 0 in
a single-image invocation vs 7/8/9 in the full plan) — documented; it only
changes interleave order, not the measured reps.

This script builds the merged files results/samples-encode-1080.jsonl and
results/quality-encode-1080.jsonl from:
  - results/partial-1080-killed-20261130T1644/ (the 7 complete images), and
  - results-recov/<img>/samples-encode-1080.jsonl (+ quality) for the 3 images.
It verifies per-(image, config) counts and refuses to overwrite on mismatch.
Expected final counts: samples 7*160 + 3*140 = 1540 rows;
quality 7*8 + 3*7 = 77 rows.
"""
import json
import os
import sys
from collections import Counter

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "results")
PARTIAL = os.path.join(RES, "partial-1080-killed-20261130T1644")
RECOV = os.path.join(HERE, "results-recov")

COMPLETE_IMAGES = [
    "flat_1080.png", "gradient_1080.png", "checker_1080.png", "noise_1080.png",
    "alpha_1080.png", "photo_like_1080.png", "picsum_1011.jpg",
]
RECOV_IMAGES = ["picsum_1025.jpg", "picsum_1080.jpg", "picsum_1029.jpg"]
RECOV_CONFIGS = ["BASE", "M0", "M2", "M2T1", "M4T1", "TS1", "TS3"]  # no M6


def load_jsonl(path):
    meta, rows = None, []
    with open(path) as f:
        for line in f:
            line = line.strip()
            if not line:
                continue
            r = json.loads(line)
            if "meta" in r:
                meta = r
                continue
            rows.append(r)
    return meta, rows


def main():
    _, partial_samples = load_jsonl(os.path.join(PARTIAL, "samples-encode-1080.jsonl"))
    _, partial_quality = load_jsonl(os.path.join(PARTIAL, "quality-encode-1080.jsonl"))
    samples = [r for r in partial_samples if r["image"] in COMPLETE_IMAGES]
    quality = [r for r in partial_quality if r["image"] in COMPLETE_IMAGES]
    assert len(samples) == 7 * 160, f"partial samples: {len(samples)} (expected 1120)"
    assert len(quality) == 7 * 8, f"partial quality: {len(quality)} (expected 56)"

    for img in RECOV_IMAGES:
        _, rs = load_jsonl(os.path.join(RECOV, img, "samples-encode-1080.jsonl"))
        _, rq = load_jsonl(os.path.join(RECOV, img, "quality-encode-1080.jsonl"))
        assert all(r["image"] == img for r in rs), f"recovery samples for {img} contain other images"
        assert len(rs) == 7 * 20, f"recovery samples {img}: {len(rs)} (expected 140)"
        assert len(rq) == 7, f"recovery quality {img}: {len(rq)} (expected 7)"
        assert sorted(set(r["config"] for r in rs)) == sorted(RECOV_CONFIGS)
        samples.extend(rs)
        quality.extend(rq)

    # Per-group counts + determinism check (no duplicate rep within a group).
    counts = Counter((r["image"], r["config"]) for r in samples)
    for img in COMPLETE_IMAGES:
        for cfg in ["BASE", "M0", "M2", "M2T1", "M4T1", "M6", "TS1", "TS3"]:
            assert counts[(img, cfg)] == 20, f"{img}/{cfg}: {counts[(img, cfg)]}"
    for img in RECOV_IMAGES:
        for cfg in RECOV_CONFIGS:
            assert counts[(img, cfg)] == 20, f"{img}/{cfg}: {counts[(img, cfg)]}"
    assert ("picsum_1025.jpg", "M6") not in counts
    assert ("picsum_1080.jpg", "M6") not in counts
    assert ("picsum_1029.jpg", "M6") not in counts
    for r in samples:
        assert r.get("error") is None, f"error row present: {r['image']}/{r['config']}"
    qcounts = Counter((r["image"], r["config"]) for r in quality)
    assert len(quality) == 77 and all(v == 1 for v in qcounts.values())

    meta = {
        "meta": {
            "mode": "encode", "plan": "1080", "warmup": 5, "reps": 20, "seed": 20261130,
            "note": "merged after SIGKILL rc=137 at 2026-11-30T16:44Z: 7 images from the "
                    "killed run; picsum_1025/1080/1029 re-run without M6 (already excluded); "
                    "see merge_recovery_1080.py",
        }
    }
    with open(os.path.join(RES, "samples-encode-1080.jsonl"), "w") as f:
        f.write(json.dumps(meta) + "\n")
        for r in samples:
            f.write(json.dumps(r) + "\n")
    with open(os.path.join(RES, "quality-encode-1080.jsonl"), "w") as f:
        for r in quality:
            f.write(json.dumps(r) + "\n")
    print(f"merged: {len(samples)} sample rows, {len(quality)} quality rows — OK")


if __name__ == "__main__":
    main()
