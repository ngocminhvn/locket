# AndroidBitmap_lockPixels direct-access design (DESIGNED — NOT MEASURED)

Status: **design only**. No Android runtime was available on this VM
(no `/dev/kvm`, no emulator; see `REPORT.md` §1), so neither the
direct-access path nor the explicit-copy path has been measured. The code
sketch lives in `bench/src/jni_sketch.rs` (NOT compiled, NOT in production
`rust-core/`). Do not integrate into production without a real Android
measurement and owner approval.

Source of truth for the API: NDK r30 (`30.0.16248370`)
`sysroot/usr/include/android/bitmap.h` (read 2026-11-30; Apache-2.0,
AOSP). Relevant declarations quoted/paraphrased below.

## 1. What the NDK guarantees

- `AndroidBitmap_getInfo(env, jbitmap, &info)` fills `AndroidBitmapInfo`
  `{ width, height, stride /* bytes/row */, format, flags }`.
  `stride` may exceed `width * bytes_per_pixel` (row padding): **never
  assume tightly packed rows**; always step by `info.stride`.
- `AndroidBitmap_lockPixels(env, jbitmap, &addr)` pins the pixels: the
  memory will not move until unlock, and purged pixels are restored.
  On success the returned address is valid **only until**
  `AndroidBitmap_unlockPixels(env, jbitmap)`. Every successful lock MUST
  be balanced by exactly one unlock, on every path including errors.
- Return codes: `ANDROID_BITMAP_RESULT_SUCCESS (0)`,
  `BAD_PARAMETER (-1)`, `JNI_EXCEPTION (-2)`, `ALLOCATION_FAILED (-3)`.
  A non-zero return means `*addrPtr` is untouched — never dereference it.
- `AndroidBitmap_getDataSpace(env, jbitmap)` (API 30+) reports the color
  space; it may return `ADATASPACE_UNKNOWN` for named color spaces with no
  ADataSpace equivalent. libwebp has no color-space input, so a non-sRGB
  source needs explicit conversion before encoding (out of scope here;
  Locket's camera/gallery bitmaps are sRGB in practice — unverified on
  device, listed as such in `REPORT.md`).

## 2. Formats, stride, RGBA_8888

- `ANDROID_BITMAP_FORMAT_RGBA_8888 = 1`: 8 bits per channel, stored as
  `uint32 0xAARRGGBB` — on little-endian ARM64 the memory bytes are
  **BGRA**. That is exactly the byte order libwebp's `argb` plane wants,
  so a locked RGBA_8888 bitmap can feed `WebPPicture.argb` **without a
  swizzle**; only the row stride differs (`argb_stride` is in PIXELS:
  `info.stride / 4`).
- Other formats must be rejected or converted, not silently reinterpreted:
  `RGB_565 (4)`, `RGBA_4444 (7, deprecated)`, `A_8 (8)`,
  `RGBA_F16 (9)`, `RGBA_1010102 (10)`. The Locket path only ever hands
  over ARGB_8888 bitmaps (CameraX/Gallery decode), but the JNI boundary
  must still check `info.format == ANDROID_BITMAP_FORMAT_RGBA_8888` and
  return an error otherwise — never trust the caller.
- `info.stride` is bytes per row and may be larger than `width * 4`.
  The encoder must use `argb_stride = info.stride / 4` (pixels) and must
  not read past `height` rows.

## 3. Alpha / premultiplication

- `info.flags` (API 30+): alpha is bits 0-1 —
  `PREMUL = 0` (components premultiplied by alpha; the framework default
  for ARGB_8888 bitmaps), `OPAQUE = 1`, `UNPREMUL = 2`.
- libwebp's lossless/lossy RGBA path treats the input as **straight
  (non-premultiplied)** alpha. Feeding premultiplied pixels directly is
  not "wrong" for display (Android re-premultiplies on decode, so the
  round-trip looks the same), but the stored RGB under translucent pixels
  differs from the straight-alpha source, and pixel-exactness checks
  against a straight source will fail.
- Rule for the direct path: if `flags & ALPHA_MASK == PREMUL`, either
  (a) un-premultiply on the fly while copying (divides by alpha; exact
  only where alpha > 0; alpha == 0 pixels have undefined RGB and must be
  normalized, e.g. to 0), or (b) document that the encoder consumes
  premultiplied input and compare against the premultiplied source.
  The baseline `Bitmap.compress` path has the same property (Skia encodes
  from the same premultiplied pixels), so for a fair comparison the Rust
  path must use the SAME convention as the baseline, whatever it is.
  This is unverified on device and must be confirmed by a round-trip test
  on Android before any production switch.

## 4. Hardware bitmaps and read-only pixels

- `info.flags & ANDROID_BITMAP_FLAGS_IS_HARDWARE (1 << 31)`: the bitmap
  is `HARDWARE`-backed — there are **no CPU-accessible pixels**.
  `lockPixels` on it fails (or returns no usable address). Handling:
  `AndroidBitmap_getHardwareBuffer(env, bitmap, &buf)` (API 30+) then
  `AHardwareBuffer_lock` for CPU read, or fall back to drawing the bitmap
  into a software ARGB_8888 bitmap (`Bitmap.createBitmap` + `Canvas`) on
  the Kotlin side. The Locket preview bitmaps are software bitmaps
  (CameraX `ImageProxy` → `Bitmap`, gallery decode), so this path is a
  defensive fallback, not the hot path.
- Read-only pixels: there is no "read-only" flag in `bitmap.h`. A bitmap
  created immutable (`Bitmap.createBitmap` with `isMutable=false`, or a
  decoded immutable bitmap) still locks fine for READING. The rule is:
  treat the locked pointer as `*const u8` and **never write through it**,
  regardless of mutability. All writes go to encoder-owned buffers.
  The sketch enforces this by exposing only a `&[u8]`-equivalent view
  (raw pointer + length, wrapped in a borrow tied to the RAII guard).

## 5. RAII lock/unlock design (see `bench/src/jni_sketch.rs`)

```rust
struct LockedPixels<'a> {
    env: *mut JNIEnv,      // borrowed, never owned
    bitmap: jobject,       // global ref held by the caller for the call
    ptr: *const u8,        // valid only while self is alive
    info: AndroidBitmapInfo,
}
impl<'a> LockedPixels<'a> {
    fn lock(env, bitmap) -> Result<Self, BitmapError> { /* getInfo, format check, lockPixels */ }
    fn as_bgra_rows(&self) -> (&[u8], usize /* stride bytes */) { /* ptr + height*stride */ }
}
impl<'a> Drop for LockedPixels<'a> {
    fn drop(&mut self) { unsafe { AndroidBitmap_unlockPixels(self.env, self.bitmap); } }
    // Drop must never panic: unlock return value is logged, not unwrapped.
}
```

- The guard owns NOTHING except the obligation to unlock; the `jobject`
  must be a local/global ref that outlives the guard (the JNI call frame
  guarantees locals live for the call).
- All fallible steps return `Result<T, BitmapError>`; **no `panic!` may
  cross the JNI boundary** (a panic would unwind through C and abort).
  The public JNI entry point catches all errors (including `catch_unwind`
  as a last resort) and returns an error code / throws a Java exception.
- Lifetimes: the pixel pointer must never escape the guard — no storing
  it in a struct that outlives the call, no returning it to Java, no
  `static`. The encoder runs synchronously inside the lock; the output
  bytes are copied to a Java `byte[]` (or direct `ByteBuffer`) BEFORE
  the guard drops.
- Threading: `lockPixels`/`unlockPixels` must be called on the same
  thread that owns the `JNIEnv*`; do not move the guard across threads.
  Encoding itself may use worker threads only on encoder-owned copies.

## 6. Direct access vs explicit copy (UNMEASURED)

- Direct access: `WebPPicture.argb = locked_ptr`, `argb_stride =
  info.stride / 4`. Zero pixel copies; the encoder reads straight from
  the Java heap / ashmem buffer. Cost: the Bitmap stays locked (and its
  memory pinned) for the whole encode; a 4096² frame holds ~64 MiB
  pinned. Locking also blocks the UI thread from recycling the bitmap.
- Explicit copy: `memcpy` the locked rows into an encoder-owned BGRA
  buffer (honoring stride), unlock immediately, then encode from the
  copy. Cost: one extra full-frame copy (~5–15 ms at 1080² on device —
  estimate, NOT measured) + one extra frame allocation; benefit: minimal
  lock hold time, stride normalized to tight packing, and the buffer can
  be reused across attempts.
- Which wins depends on encode time vs copy time and on lock-hold
  sensitivity — it can only be decided by measuring both on Android.
  The Linux benchmark's `copy_ms` column (RGBA→BGRA swizzle time) is the
  closest analogue and is labelled as such; it is NOT a JNI measurement.
- A third option exists in the NDK and is worth measuring later:
  `AndroidBitmap_compress(info, dataspace, pixels, format, quality,
  userContext, writeFunc)` (API 30+) — the platform's own native
  compressor. It takes raw pixels + a write callback and is the closest
  native analogue of `Bitmap.compress`. It does not expose method /
  thread_level / target_size tuning, so it is a reference point, not a
  replacement for the tuned libwebp path.

## 7. Safe JNI lifetimes + no-panic / error-return checklist

1. Validate `env`/`bitmap` non-null; `getInfo` success; format ==
   RGBA_8888; `width > 0 && height > 0`; `stride >= width * 4`;
   `stride % 4 == 0`; hardware flag clear (else hardware fallback).
2. `lockPixels` success; on failure return the error code (do not touch
   the pointer).
3. Build `WebPPicture` over the locked rows; `argb_stride =
   stride / 4`; encode with the bounded writer (cap 1,040,000).
4. On encode success, copy output bytes to Java BEFORE unlocking.
5. `Drop` unlocks exactly once; unlock errors are logged, never panicked.
6. No `panic!` crosses JNI: entry point wraps the body in
   `std::panic::catch_unwind` and converts failures to error returns.
7. No global mutable state; no caching of `JNIEnv*` or pixel pointers
   across calls; no `static mut`.
