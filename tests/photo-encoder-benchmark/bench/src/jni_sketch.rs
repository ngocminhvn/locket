// JNI direct-access sketch — DESIGNED, NOT MEASURED, NOT COMPILED.
//
// This file is intentionally NOT referenced by main.rs (`mod` is not
// declared for it) and is NOT part of production rust-core/. It documents
// the intended AndroidBitmap_lockPixels design for the Rust photo encoder
// so the approach can be reviewed and, later, measured on Android.
// It requires `jni = "0.21"` and the Android NDK; it does not compile in
// this Linux benchmark crate.
//
// See JNI_DIRECT_ACCESS_DESIGN.md for the full rationale (stride,
// RGBA_8888/BGRA byte order, premultiplication, hardware bitmaps,
// read-only pixels, lifetimes, no-panic rules).

/*
use jni::objects::{GlobalRef, JObject};
use jni::sys::{jbyteArray, jint, JNIEnv};
use std::ptr::NonNull;

// --- NDK bitmap.h (subset) ----------------------------------------------
#[repr(C)]
struct AndroidBitmapInfo {
    width: u32,
    height: u32,
    stride: u32, // bytes per row; may exceed width * 4
    format: i32,
    flags: u32,
}

const ANDROID_BITMAP_FORMAT_RGBA_8888: i32 = 1;
const ANDROID_BITMAP_FLAGS_ALPHA_MASK: u32 = 0x3;
const ANDROID_BITMAP_FLAGS_ALPHA_PREMUL: u32 = 0;
const ANDROID_BITMAP_FLAGS_ALPHA_OPAQUE: u32 = 1;
const ANDROID_BITMAP_FLAGS_IS_HARDWARE: u32 = 1 << 31;

extern "C" {
    fn AndroidBitmap_getInfo(env: *mut JNIEnv, bitmap: jobject, info: *mut AndroidBitmapInfo) -> i32;
    fn AndroidBitmap_lockPixels(env: *mut JNIEnv, bitmap: jobject, addr: *mut *mut u8) -> i32;
    fn AndroidBitmap_unlockPixels(env: *mut JNIEnv, bitmap: jobject) -> i32;
}

#[derive(Debug)]
enum BitmapError {
    NullBitmap,
    GetInfoFailed(i32),
    UnsupportedFormat(i32),
    HardwareBitmap,          // needs AHardwareBuffer path / software fallback
    BadDimensions,
    BadStride,
    LockFailed(i32),
    EncodeFailed(&'static str),
}

/// RAII guard: a successful lock is always balanced by exactly one unlock,
/// on every path, including errors. The pixel pointer never escapes the
/// guard: it is only exposed as a borrow tied to `&self`.
struct LockedPixels<'a> {
    env: *mut JNIEnv,
    bitmap: jobject, // borrowed local ref; caller guarantees it outlives the call
    ptr: NonNull<u8>,
    info: AndroidBitmapInfo,
    _marker: std::marker::PhantomData<&'a ()>,
}

impl<'a> LockedPixels<'a> {
    fn lock(env: *mut JNIEnv, bitmap: jobject) -> Result<Self, BitmapError> {
        if bitmap.is_null() {
            return Err(BitmapError::NullBitmap);
        }
        let mut info = std::mem::zeroed::<AndroidBitmapInfo>();
        let rc = unsafe { AndroidBitmap_getInfo(env, bitmap, &mut info) };
        if rc != 0 {
            return Err(BitmapError::GetInfoFailed(rc));
        }
        if info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 {
            return Err(BitmapError::UnsupportedFormat(info.format));
        }
        if info.flags & ANDROID_BITMAP_FLAGS_IS_HARDWARE != 0 {
            return Err(BitmapError::HardwareBitmap);
        }
        if info.width == 0 || info.height == 0 {
            return Err(BitmapError::BadDimensions);
        }
        if info.stride < info.width * 4 || info.stride % 4 != 0 {
            return Err(BitmapError::BadStride);
        }
        let mut addr: *mut u8 = std::ptr::null_mut();
        let rc = unsafe { AndroidBitmap_lockPixels(env, bitmap, &mut addr) };
        if rc != 0 || addr.is_null() {
            return Err(BitmapError::LockFailed(rc));
        }
        Ok(LockedPixels {
            env,
            bitmap,
            ptr: NonNull::new(addr).ok_or(BitmapError::LockFailed(-1))?,
            info,
            _marker: std::marker::PhantomData,
        })
    }

    /// Read-only view of the locked rows. RGBA_8888 memory bytes are BGRA
    /// on little-endian ARM64 — exactly what libwebp `argb` wants.
    /// `stride_px` is the row stride in PIXELS for WebPPicture.argb_stride.
    fn bgra_rows(&self) -> (&[u8], usize) {
        let len = self.info.stride as usize * self.info.height as usize;
        let slice = unsafe { std::slice::from_raw_parts(self.ptr.as_ptr(), len) };
        (slice, (self.info.stride / 4) as usize)
    }

    fn is_premultiplied(&self) -> bool {
        self.info.flags & ANDROID_BITMAP_FLAGS_ALPHA_MASK == ANDROID_BITMAP_FLAGS_ALPHA_PREMUL
    }
}

impl<'a> Drop for LockedPixels<'a> {
    fn drop(&mut self) {
        // Never panic in Drop: an unlock failure is logged, not propagated.
        let rc = unsafe { AndroidBitmap_unlockPixels(self.env, self.bitmap) };
        if rc != 0 {
            // log via __android_log_print in real code; eprintln here only.
            eprintln!("AndroidBitmap_unlockPixels failed: {}", rc);
        }
    }
}

/// Explicit-copy alternative (UNMEASURED vs direct access): copy the locked
/// rows into an encoder-owned, tightly-packed BGRA buffer, unlock
/// immediately, then encode from the copy. Short lock hold time; one extra
/// frame copy + allocation. Which wins must be measured on Android.
fn copy_locked_to_tight(locked: &LockedPixels) -> Vec<u8> {
    let (rows, stride_px) = locked.bgra_rows();
    let w = locked.info.width as usize;
    let h = locked.info.height as usize;
    let stride_bytes = stride_px * 4;
    let mut out = vec![0u8; w * h * 4];
    if stride_bytes == w * 4 {
        out.copy_from_slice(&rows[..w * h * 4]);
    } else {
        for y in 0..h {
            out[y * w * 4..(y + 1) * w * 4]
                .copy_from_slice(&rows[y * stride_bytes..y * stride_bytes + w * 4]);
        }
    }
    out
}

/// Public JNI entry point shape (error-returning, no panic across JNI).
/// The real entry point would: catch_unwind the whole body, encode with
/// the bounded writer (cap 1_040_000), copy output bytes into a Java
/// byte[] BEFORE the LockedPixels guard drops, and return an error code
/// (or throw) on any failure. Never let a Rust panic unwind through JNI.
*/
