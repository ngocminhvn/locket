# Rust photo-encoder benchmark — REPORT (Linux preliminary + supplementary phase)

**Baseline:** repo `ngocminhvn/locket`, HEAD `4377025`
("Add Muse cloud benchmark specification for Rust photo encoding"),
reference commit `647d451a79d1fc4f9caa326a4ff71c4ad35d0915`
("Preview exact upload image and reduce redundant photo encoding").
**Date:** 2026-11-30. **Status:** PRELIMINARY — Linux only (see §1).

> **Headline:** on Linux x86_64, libwebp **method 2** (and method 0/1, see §5)
> is faster than the baseline-equivalent (method 4) on representative photos,
> at a small quality/size cost; **method 6 is catastrophically slow and is
> excluded**. **No Android speedup was measured** — ARM64
> `Bitmap.compress` could not run on this VM (§1) — so the recommendation
> is to **RETAIN the Android encoder** until a real Android measurement
> exists. No production switch is recommended.

## 1. Environment and the Android blocker

### 1.1 Host

- VM: Linux `htch-runtime 7.0.0-44-generic`, x86_64, AMD EPYC 9D25 126-Core
  Processor, 4 vCPUs visible (`nproc`), 7,912 MiB RAM (~700 MiB free at
  start; ~2 GiB free after a runtime restart mid-run), 141 GiB disk free.
- Rust: `rustc`/`cargo` 1.100.0 (`3acc79c0c` / `0ef1bc386`), rustup stable,
  targets `aarch64-linux-android` + `x86_64-unknown-linux-gnu`, `cargo-ndk`
  present. Used via `export PATH="$HOME/.cargo/bin:$PATH"`.
- libwebp: system `libwebp7 1.3.2-0.4build3`, `libwebp.so.7.1.8`
  (`WebPGetEncoderVersion` → 1.3.2). No `cwebp`/`dwebp` binaries.
- Java 17; Android SDK at `~/Android/Sdk` (platforms android-36/37,
  build-tools 36/37, NDK `30.0.16248370`, cmdline-tools with working
  `sdkmanager`); **no `emulator/` directory, no `~/.android/avd`**.
- Python 3.12, Pillow 10.2.0, numpy 1.26.4, ffmpeg present.

### 1.2 Android could NOT run here (ARM64 Bitmap.compress: NOT MEASURED)

What was tried (supplementary phase, after the Linux plans):

- `/dev/kvm`: **absent** (no such file). No nested virtualization is
  exposed to this VM, so the emulator cannot use hardware acceleration.
- `sdkmanager --list_installed`: works (remote repo reachable); installed
  packages are build-tools 36/37, platform-tools 37.0.3, platforms
  android-36 only — no emulator package, no system image, no AVD.
- (TODO after Linux plans: record the exact `sdkmanager` install attempt
  for `emulator` + `system-images;android-30;google_apis;x86_64` and
  `...;arm64-v8a`, and the boot attempt outcome with timings.)

Consequences, stated plainly:

- An x86_64 emulator image without KVM cannot boot usefully (the emulator
  requires KVM/HAXM for x86 images; without it it fails or falls back to
  unusably slow emulation), and the VM has ~2 GiB free RAM while an
  emulator needs ≥ 2 GiB for itself.
- An ARM64 (`arm64-v8a`) system image on this x86_64 host would run under
  full QEMU TCG emulation (no KVM possible for ARM-on-x86), roughly
  10–50× slower than native; booting alone takes tens of minutes and any
  instrumentation timing would be dominated by emulation, not by the
  encoder. That is not a measurement of ARM64 `Bitmap.compress`.
- **Therefore: ARM64 `Bitmap.compress` is NOT MEASURED, and no
  Rust-vs-Android speedup is claimed anywhere in this report.** The
  speedup formula from the spec, `1 − Rust_time / Android_time`, has no
  Android term on this VM; all speedups below are **config-vs-config**
  (`1 − cfg_p50 / BASE_p50`) on Linux, labelled as such.
- What WOULD settle it: a real ARM64 device, or a cloud Android device /
  KVM-capable host (API ≥ 30), running the same inputs through
  `Bitmap.compress` (WEBP_LOSSLESS + WEBP_LOSSY quality ladder, exactly as
  in `MomentPhotoEncoding.kt`) and through the Rust JNI path.

### 1.3 What actually ran

- Phase 1 (Linux): standalone Rust benchmark crate
  (`bench/`, zero production code touched) driving system libwebp 1.3.2
  via hand-written FFI, release build (`opt-level=3`, LTO fat).
  Plans `1080`, `2048`, `scale`, `crop`, `e2e` (see §3).
- Phase 2 (supplementary, Linux): plans `supp`, `supp-alpha`,
  `supp-e2e` with M1 and the M0-first-fallback-M2 strategy; per-phase
  split timings; alpha forensics; JNI design doc (unmeasured).
- No APK was built, deployed, or published; no Locket API request was
  sent; no production file was modified (`git status` at the end shows
  only the new `tests/photo-encoder-benchmark/` directory).
- **Incident — plan 1080 killed mid-run (2026-11-30 ~16:44 UTC):** the
  bench process (PID 1939) was SIGKILLed (rc=137) during
  `picsum_1025.jpg` (87/160 samples written), most likely by the
  VM/runtime under memory pressure (no kernel OOM line is visible from
  inside the sandbox; the process VmHWM had reached ~1.7 GiB and the
  2048 px lossless attempts allocate heavily). No measured data was
  lost: the 7 complete images were preserved and the 3 remaining images
  were re-run one at a time with the same phase-1 binary and the same
  warmup/reps (5/20), without M6 (already decisively excluded — see
  §5), then merged by `merge_recovery_1080.py` (verified counts:
  1540 sample rows, 77 quality rows). The shuffle seed differs per
  image in the recovery runs (single-image invocation), which only
  changes interleave order, not the measured reps.

## 2. Baseline contract (verified by reading the code)

From `app/src/main/java/com/locket/app/ui/MomentPhotoEncoding.kt`
(HEAD 4377025):

- `MOMENT_IMAGE_LIMIT = 1_048_576`; `ENCODE_TARGET = 1_040_000`.
- `readSmallMomentOriginal`: returns `null` (not eligible) once the
  accumulated size would reach the limit.
- `validOriginal`: size < 1,048,576, MIME in
  `{image/jpeg, image/png, image/webp}`, width/height > 0. Eligible
  originals are returned **byte-for-byte** (verified in §4.5).
- `encodeAdaptive`: square center crop, working cap 4096 px, never
  upscale; lossless (`WEBP_LOSSLESS`, quality param 80 — ignored by the
  lossless path) attempted when `target <= 2048` and API ≥ 30; otherwise
  lossy `WEBP_LOSSY` with `findPhotoQuality`: try 100, then binary search
  `[65, 75, 85, 90, 95]`, keeping the best success; 0.8× scale fallback.
  `BoundedImageOutput` caps output at `ENCODE_TARGET` (encode aborts past
  it — mirrored by the bench's bounded writer).
- Callers: `LocketViewModel.kt:1491` and `:1567`
  (`encodeMomentThumbnail(bitmap, original)` on `Dispatchers.Default`).
  The review screen previews the exact final bytes (commit `647d451`).

Assumptions the bench makes explicit (not verified on Android):

- **BASE lossless effort**: `WebPConfigLosslessPreset` level 6
  (method 4, quality 75) — libwebp's documented good default. Skia's
  exact lossless-effort mapping inside `Bitmap.compress(WEBP_LOSSLESS)`
  was not verified; the lossless-effort sensitivity (levels 0/6/9 → method
  0/4/6) is measured separately in this report.
- **BASE lossy config**: libwebp defaults (method 4, thread_level 0) —
  the same defaults Skia builds on. Skia may set additional fields
  (e.g. `use_sharp_yuv`, image hints); not verified.
- Resize: bilinear (matches `Bitmap.createBitmap(..., Matrix,
  filter=true)` semantics; labelled as the Linux equivalent).
- Color: sRGB assumed; no color-space conversion is modelled.

### 2.1 What the real camera actually produces (plan E)

Read from `app/src/main/java/com/locket/app/ui/screens/CameraScreen.kt`
(HEAD 4377025):

- **Capture resolution target: 960×720.** `cameraPhotoResolutionSelector()`
  (lines 1454–1458) requests `ResolutionStrategy(AndroidSize(960, 720),
  FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)`, applied on the normal
  advanced bind (line 312: `if (!extension && advanced)`). Extension and
  fallback binds use CameraX defaults (device-dependent — untested here).
- **The captured frame is squared through a 1:1 ViewPort** (line 295:
  `ViewPort.Builder(Rational(1, 1), rotation).setScaleType(FILL_CENTER)`),
  and `imageProxyToBitmap` (lines 1420–1449) center-crops that square
  (rotation + optional mirror in one matrix op). The nominal capture
  square is therefore **720×720**; on a device whose closest supported
  resolution is higher (e.g. 1440×1080) the square can be larger
  (e.g. 1080) — device-dependent, unmeasured here.
- **The live preview is NOT 720.** The `Preview` builder is explicitly
  unconstrained (lines 300–306: "Do not constrain the live stream to the
  upload resolution"), so the PreviewView stream resolution is
  device/display-dependent and is not the resolution the encoder sees.
- **`cameraSquare720` / `PHOTO_SIDE = 720` is dead code at this HEAD.**
  The function (lines 1469–1480) has no callers anywhere in the repo, so
  no second downscale to 720 is applied after capture; the 720 side comes
  from the capture resolution + ViewPort crop alone. Do not cite a
  "720 cap" as an app behavior — it is a nominal capture size.
- **Gallery imports are full-resolution** (`SendMomentScreen.kt` decodes
  the picked file at full size; the 4096 cap in `encodeAdaptive` is what
  bounds them), so the 1080/2048 plans remain the right model for
  imports, while the `camera720` plan (720×720 versions of the
  representative photos, generated by `gen_camera720.py`) models the
  camera path exactly.

## 3. Method

(TODO: fill from run logs — plans, reps, warmup, seed, interleaving,
timers, metrics definitions, image set.)

## 4. Verification of the harness itself

(TODO: FFI self-checks, EXIF probe vs Pillow, passthrough checks,
determinism check, VP8L memory investigation.)

## 5. Results — phase 1 (Linux, config-vs-config)

(TODO: aggregate tables from analyze.py — representative vs worst-case.)

## 6. Results — supplementary phase

(TODO: M1, thread 0 vs 1, split timings, M0F fallback rate, alpha
forensics, Android attempt log, JNI design summary.)

## 7. Decision

(TODO: acceptance criteria pass/fail per criterion, recommended config,
verdict on M0-first-fallback-M2.)

## 8. Limitations (read before quoting any number)

- Linux x86_64 only; no Android runtime, no ARM64, no JNI cost, no
  `Bitmap.compress`. All "speedups" are Rust-config-vs-Rust-BASE.
- System libwebp 1.3.2 (Debian/Ubuntu build) is not Android's bundled
  libwebp (version and Skia integration differ); absolute times do not
  transfer to phones.
- `thread_level = 1` showed no gain at 1080² on this 4-vCPU VM (see §6);
  that says nothing about ARM64 big/little cores.
- SSIM on pure noise is ~0.999 for all configs and is meaningless there;
  PSNR is the informative metric for noise.
- Peak RSS (`VmHWM`) is a process-wide high-water mark, not per-config;
  per-config RSS is reported as point samples (`rss_kib`) instead.
- The lossless attempt dominates many timings (it runs first and usually
  fails on photo content); "encode time" therefore includes a failed
  lossless attempt by design — that IS the baseline's behavior.
- One runtime restart killed the first full run mid-plan-1080; the run
  was relaunched from scratch (plan files are overwritten per plan, so no
  partial data was mixed in). The first `/usr/bin/time` invocation failed
  (binary absent) and was removed from `run_all.sh`; the failed run
  produced no samples.

## 9. What remains unverified (explicit list)

- [ ] ARM64 `Bitmap.compress` (WEBP_LOSSLESS + WEBP_LOSSY ladder) — no
      Android runtime on this VM.
- [ ] JNI transfer cost (direct `lockPixels` vs explicit copy) — designed
      only (`JNI_DIRECT_ACCESS_DESIGN.md`, `bench/src/jni_sketch.rs`).
- [ ] Real-phone timings, thermal behavior, battery/energy.
- [ ] Skia's exact lossless-effort mapping and any extra `WebPConfig`
      fields it sets.
- [ ] Premultiplication handling parity between the Rust path and
      `Bitmap.compress` (design notes only).
- [ ] Color-space behavior for non-sRGB sources.
- [ ] Cancellation / stale-result behavior and repeat-send byte identity
      on Android (no Android runtime; Linux determinism is verified:
      identical `out_bytes` across all 20 reps per group).
- [ ] APK size / native `.so` size overhead of bundling libwebp per ABI.
- [ ] `AndroidBitmap_compress` (NDK API 30+) as a reference point — not
      measured (no Android runtime).

## 10. Reproduce

See `README.md` (`./run_all.sh`, then `python3 analyze.py`).
Raw data: `results/samples-*.jsonl` (every measured rep) and
`results/quality-*.jsonl` (per image/config quality rows);
aggregates: `results/aggregate.csv`, `results/aggregate-e2e.csv`,
`results/summary.json` (all regenerated from raw data by `analyze.py`).
