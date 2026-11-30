# Rust photo-encoder benchmark (Locket) — Linux preliminary

Benchmarks Rust/libwebp encoder configs against the **baseline-equivalent**
adaptive photo-encoding logic from
`app/src/main/java/com/locket/app/ui/MomentPhotoEncoding.kt`
(HEAD `4377025`, reference commit `647d451`).

> **PRELIMINARY — Linux only.** The Android emulator could not run on this VM
> (no `/dev/kvm`, ~700 MiB free RAM; see `REPORT.md` §1). These numbers compare
> libwebp **configs against each other** on Linux x86_64. They do **NOT**
> measure Android `Bitmap.compress`, and no Rust-vs-Android speedup is claimed
> or implied. Recommendation: retain the Android encoder until an actual
> Android measurement exists.

## What is compared

Baseline-equivalent driver (identical for every config — only the libwebp
config changes):

- square center crop, 4096 px working cap, never upscale
- lossless attempt when target ≤ 2048 (API ≥ 30 assumed)
- lossy: quality 100, then binary search over `[65, 75, 85, 90, 95]`, keeping
  the best successful bytes; byte target ≤ 1,040,000
- 0.8× scale fallback when nothing fits
- bounded output (encode aborts past the cap — no unbounded allocation)

Configs (`bench/src/main.rs`):

| Config | Lossy method | thread_level | Lossless effort | Strategy |
|--------|-------------|--------------|-----------------|----------|
| BASE (baseline-equivalent) | 4 | 0 | LosslessPreset level 6 (method 4) | fixed-quality search |
| M0 | 0 | 0 | method 0 | fixed-quality search |
| M2 | 2 | 0 | preset 6 | fixed-quality search |
| M2T1 | 2 | 1 | preset 6 | fixed-quality search |
| M4T1 | 4 | 1 | preset 6 | fixed-quality search |
| M6 | 6 | 0 | method 6 | fixed-quality search |
| TS1 | 4 | 0 | preset 6 | target_size=1,040,000, pass 1 |
| TS3 | 4 | 0 | preset 6 | target_size=1,040,000, pass 3 |
| TS6 | 4 | 0 | preset 6 | target_size=1,040,000, pass 6 |

`BASE` uses libwebp defaults (method 4, thread_level 0) — the same defaults
Skia/`Bitmap.compress` builds on — with the baseline's exact search/scale
driver. This is a *baseline-equivalent*, not Android `Bitmap.compress`
itself: Android's Skia path, JNI transfer, and ARM64 hardware are absent.

## Reproduce (single command)

```bash
./run_all.sh
```

This builds the benchmark in release mode (offline, from the local cargo
cache), generates nothing new (images are checked in under `images/`), and
runs plans `1080 2048 scale crop e2e` sequentially. Expected runtime on a
4-vCPU cloud VM: ~40–60 minutes. Then:

```bash
python3 analyze.py        # -> results/aggregate.csv, aggregate-e2e.csv, summary.json
```

Requirements: Rust 1.100.0 (`$HOME/.cargo/bin` on PATH), system libwebp
1.3.2 (`libwebp.so.7`), Python 3.12 + Pillow + numpy (analysis + image
generation only). No network needed for the benchmark itself.

Individual plans:

```bash
export PATH="$HOME/.cargo/bin:$PATH"
cargo build --release --offline --manifest-path bench/Cargo.toml
./bench/target/release/photo-encoder-bench --images-dir images --out results --mode encode --plan 1080
./bench/target/release/photo-encoder-bench --images-dir images --out results --mode encode --plan 2048
./bench/target/release/photo-encoder-bench --images-dir images --out results --mode encode --plan scale
./bench/target/release/photo-encoder-bench --images-dir images --out results --mode encode --plan crop
./bench/target/release/photo-encoder-bench --images-dir images --out results --mode e2e --plan e2e
```

Regenerate the test images (deterministic; seeds recorded in
`images/MANIFEST.json`):

```bash
python3 gen_images.py images   # synthetic only; Picsum photos are already in images/
```

## Layout

- `bench/` — standalone Rust benchmark crate (zero production code touched;
  direct FFI to system libwebp, validated layouts — see `bench/src/webp.rs`).
- `gen_images.py` — deterministic synthetic image generator (seeds in
  `images/MANIFEST.json`).
- `images/` — test inputs: synthetic (flat/gradient/checker/noise/alpha/
  photo-like, 720–4096 px, non-square, EXIF-rotated/mirrored, passthrough
  fixtures) + 7 Picsum photos (Unsplash License; source URL + SHA-256 in
  `images/MANIFEST.json`).
- `results/` — raw per-sample JSONL (`samples-*.jsonl`, `quality-*.jsonl`),
  aggregates (`aggregate.csv`, `aggregate-e2e.csv`, `summary.json`), run log.
- `samples/` — output WebP samples + comparison crops for visual inspection.
- `analyze.py` — aggregates raw JSONL into CSV/JSON (no numbers invented:
  every reported aggregate is computed from the raw samples).
- `REPORT.md` — full report: environment, results, quality, limitations,
  recommended config, acceptance criteria, and everything NOT verified.
- `run_all.sh` — single-command reproduce script.

## Method notes

- Warmup ≥ 5, measured reps ≥ 20 per image/config at 1080 px (10 at 2048 px,
  5 at 4096 px scale sweep — documented in `REPORT.md`); configs interleaved
  per round with a fixed-seed shuffle (seed `20261130`) to avoid order bias.
- Monotonic clock (`Instant`); CPU time via `getrusage`; peak RSS via
  `/proc/self/status` VmHWM; release builds only (`opt-level=3`, LTO fat).
- Encode-only timer starts with decoded pixels ready; `driver_ms` is the
  full adaptive driver (crop/resize + all attempts), `encode_ms` is the sum
  of raw libwebp calls. End-to-end (`e2e` plan) is file-bytes → decoded
  preview, measured separately.
- Quality: PSNR (RGB, full-frame) + SSIM (luma, 11×11 Gaussian σ=1.5;
  window stride 1 ≤1080 px, 2 at 1440/2048 px, 4 at 2160/4096 px) vs the
  exact encoded frame; lossless pixel equality checked including alpha.
- Determinism: same input bytes produce byte-identical outputs across reps
  (verified in raw data: repeated reps of the same image/config have
  identical `out_bytes`).

## Key result (see REPORT.md for the full tables)

Linux-only, config-vs-config: method 2 is the fastest lossy method at a
small quality/size cost; target_size (TS3) is competitive but does not beat
the fixed-quality search on speed. **No Android speedup is measured.**
Fastest Rust config on Linux is reported with its measured numbers in
`REPORT.md` §5; the decision there is **RETAIN the Android encoder** until
an actual Android measurement exists.
