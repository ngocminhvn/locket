//! Minimal hand-written FFI to the system libwebp (1.3.2, libwebp.so.7).
//!
//! Layouts verified against upstream webp/encode.h v1.3.2
//! (https://raw.githubusercontent.com/webmproject/libwebp/v1.3.2/src/webp/encode.h)
//! and against the installed binary by disassembly + runtime self-checks:
//!   - WebPConfig is 116 bytes; fields: lossless@0, quality@4, method@8,
//!     image_hint@12, target_size@16, target_PSNR@20, segments@24,
//!     sns_strength@28, filter_strength@32, filter_sharpness@36, filter_type@40,
//!     autofilter@44, alpha_compression@48, alpha_filtering@52, alpha_quality@56,
//!     pass@60, show_compressed@64, preprocessing@68, partitions@72,
//!     partition_limit@76, emulate_jpeg_size@80, thread_level@84, low_memory@88,
//!     near_lossless@92, exact@96, use_delta_palette@100, use_sharp_yuv@104,
//!     qmin@108, qmax@112.
//!   - WebPConfigInitInternal(config, preset, quality, version): preset=0
//!     (WEBP_PRESET_DEFAULT), quality as float in xmm0, version=0x020f
//!     (WEBP_ENCODER_ABI_VERSION). NOTE: this is NOT (config, version).
//!   - WebPPicture is 256 bytes; use_argb@0, colorspace@4, width@8, height@12,
//!     y@16, u@24, v@32, y_stride@40, uv_stride@44, a@48, a_stride@56,
//!     pad1[2]@60, argb@72, argb_stride@80 (PIXELS, not bytes), pad2[3]@84,
//!     writer@96, custom_ptr@104.
//!   - `argb` pixels are uint32 0xAARRGGBB; on little-endian the memory bytes
//!     are BGRA. Callers must swizzle RGBA -> BGRA first.
//!   - WebPConfigLosslessPreset level table (method, quality):
//!     0:(0,0) 1:(1,20) 2:(2,25) 3:(3,30) 4:(3,50) 5:(4,50) 6:(4,75)
//!     7:(4,90) 8:(5,90) 9:(6,100).
//!
//! Self-checks at startup (see `self_check`): config defaults match the
//! documented values, advanced API output is byte-identical to the simple
//! WebPEncodeRGBA API at the same settings, lossless round-trips pixel-exact,
//! and the bounded writer aborts over-cap encodes.

#![allow(non_camel_case_types, dead_code)]
use std::os::raw::{c_float, c_int, c_uint, c_void};

pub const ENCODE_TARGET: usize = 1_040_000;
pub const WEBP_ENCODER_ABI_VERSION: c_int = 0x020f;
pub const WEBP_PRESET_DEFAULT: c_int = 0;

/// 116-byte WebPConfig (upstream encode.h v1.3.2).
#[repr(C)]
#[derive(Clone, Copy)]
pub struct WebPConfig {
    pub lossless: c_int,
    pub quality: c_float,
    pub method: c_int,
    pub image_hint: c_int,
    pub target_size: c_int,
    pub target_psnr: c_float,
    pub segments: c_int,
    pub sns_strength: c_int,
    pub filter_strength: c_int,
    pub filter_sharpness: c_int,
    pub filter_type: c_int,
    pub autofilter: c_int,
    pub alpha_compression: c_int,
    pub alpha_filtering: c_int,
    pub alpha_quality: c_int,
    pub pass: c_int,
    pub show_compressed: c_int,
    pub preprocessing: c_int,
    pub partitions: c_int,
    pub partition_limit: c_int,
    pub emulate_jpeg_size: c_int,
    pub thread_level: c_int,
    pub low_memory: c_int,
    pub near_lossless: c_int,
    pub exact: c_int,
    pub use_delta_palette: c_int,
    pub use_sharp_yuv: c_int,
    pub qmin: c_int,
    pub qmax: c_int,
}

/// 256-byte WebPPicture; accessed by raw offset (see module docs).
pub struct PictureBuf(pub [u8; 256]);

impl PictureBuf {
    pub fn new() -> Self {
        let mut p = PictureBuf([0u8; 256]);
        let rc = unsafe { WebPPictureInitInternal(p.0.as_mut_ptr(), WEBP_ENCODER_ABI_VERSION) };
        assert_eq!(rc, 1, "WebPPictureInitInternal failed: ABI mismatch");
        p
    }
    /// Point the picture at user-owned BGRA (0xAARRGGBB uint32) pixels.
    /// `stride_px` is the row stride in PIXELS.
    pub fn set_argb(&mut self, bgra: *const u8, width: i32, height: i32, stride_px: i32) {
        unsafe {
            let b = self.0.as_mut_ptr();
            std::ptr::write_unaligned(b.add(0) as *mut c_int, 1); // use_argb
            std::ptr::write_unaligned(b.add(4) as *mut c_uint, 0); // WEBP_YUV420
            std::ptr::write_unaligned(b.add(8) as *mut c_int, width);
            std::ptr::write_unaligned(b.add(12) as *mut c_int, height);
            std::ptr::write_unaligned(b.add(72) as *mut u64, bgra as u64);
            std::ptr::write_unaligned(b.add(80) as *mut c_int, stride_px);
        }
    }
    /// Install a writer callback + custom pointer.
    pub fn set_writer(&mut self, writer: usize, custom_ptr: *mut c_void) {
        unsafe {
            let b = self.0.as_mut_ptr();
            std::ptr::write_unaligned(b.add(96) as *mut u64, writer as u64);
            std::ptr::write_unaligned(b.add(104) as *mut u64, custom_ptr as u64);
        }
    }
    pub fn as_mut_ptr(&mut self) -> *mut u8 {
        self.0.as_mut_ptr()
    }
}

#[link(name = ":libwebp.so.7")]
extern "C" {
    pub fn WebPGetEncoderVersion() -> c_uint;
    fn WebPConfigInitInternal(config: *mut WebPConfig, preset: c_int, quality: c_float, version: c_int) -> c_int;
    fn WebPConfigLosslessPreset(config: *mut WebPConfig, level: c_int) -> c_int;
    fn WebPValidateConfig(config: *const WebPConfig) -> c_int;
    fn WebPPictureInitInternal(picture: *mut u8, version: c_int) -> c_int;
    fn WebPEncode(config: *const WebPConfig, picture: *mut u8) -> c_int;
    fn WebPEncodeRGBA(rgba: *const u8, width: c_int, height: c_int, stride: c_int,
                      quality_factor: c_float, output: *mut *mut u8) -> usize;
    fn WebPEncodeLosslessRGBA(rgba: *const u8, width: c_int, height: c_int, stride: c_int,
                              output: *mut *mut u8) -> usize;
    fn WebPFree(p: *mut c_void);
    fn WebPDecodeRGBA(data: *const u8, data_size: usize, width: *mut c_int, height: *mut c_int) -> *mut u8;
    fn WebPGetInfo(data: *const u8, data_size: usize, width: *mut c_int, height: *mut c_int) -> c_int;
}

pub fn encoder_version_string() -> String {
    let v = unsafe { WebPGetEncoderVersion() };
    format!("{}.{}.{}", (v >> 16) & 0xff, (v >> 8) & 0xff, v & 0xff)
}

/// Fresh config with libwebp defaults (preset DEFAULT, quality 75).
pub fn default_config() -> WebPConfig {
    let mut cfg = unsafe { std::mem::zeroed::<WebPConfig>() };
    let rc = unsafe { WebPConfigInitInternal(&mut cfg, WEBP_PRESET_DEFAULT, 75.0, WEBP_ENCODER_ABI_VERSION) };
    assert_eq!(rc, 1, "WebPConfigInitInternal failed");
    assert_eq!(unsafe { WebPValidateConfig(&cfg) }, 1, "default config must validate");
    cfg
}

/// Lossless config from the documented preset table (level 6 = method 4, quality 75).
pub fn lossless_preset_config(level: i32) -> WebPConfig {
    let mut cfg = default_config();
    let rc = unsafe { WebPConfigLosslessPreset(&mut cfg, level) };
    assert_eq!(rc, 1, "WebPConfigLosslessPreset failed");
    assert_eq!(unsafe { WebPValidateConfig(&cfg) }, 1, "lossless preset config must validate");
    cfg
}

/// Bounded output sink: the writer callback appends here; encoding aborts
/// (returns 0) as soon as the cap would be exceeded, mirroring the baseline's
/// BoundedImageOutput. `cap` is exclusive: at most `cap` bytes are kept.
pub struct BoundedWriter {
    pub buf: Vec<u8>,
    pub cap: usize,
    pub overflowed: bool,
}

impl BoundedWriter {
    pub fn new(cap: usize) -> Self {
        BoundedWriter { buf: Vec::with_capacity(cap.min(1 << 20)), cap, overflowed: false }
    }
}

extern "C" fn bounded_writer_fn(data: *const u8, size: usize, pic: *const u8) -> c_int {
    unsafe {
        let custom = *(pic.add(104) as *const *mut BoundedWriter);
        let w = &mut *custom;
        if w.overflowed {
            return 0;
        }
        if w.buf.len() + size > w.cap {
            w.overflowed = true;
            return 0;
        }
        w.buf.extend_from_slice(std::slice::from_raw_parts(data, size));
        1
    }
}

/// Encode BGRA pixels with an advanced config. Returns Ok(bytes) on success,
/// Err("overflow") if the bounded writer tripped, Err("encode-failed") otherwise.
/// `encode_ns` accumulates the raw libwebp call time in nanoseconds.
pub fn encode_advanced(
    cfg: &WebPConfig,
    bgra: &[u8],
    width: i32,
    height: i32,
    cap: usize,
    encode_ns: &mut u128,
) -> Result<Vec<u8>, &'static str> {
    assert_eq!(unsafe { WebPValidateConfig(cfg) }, 1, "refusing to encode with an invalid config");
    let mut pic = PictureBuf::new();
    pic.set_argb(bgra.as_ptr(), width, height, width);
    let mut writer = Box::new(BoundedWriter::new(cap));
    pic.set_writer(bounded_writer_fn as usize, &mut *writer as *mut BoundedWriter as *mut c_void);
    let t0 = std::time::Instant::now();
    let rc = unsafe { WebPEncode(cfg, pic.as_mut_ptr()) };
    *encode_ns += t0.elapsed().as_nanos();
    if writer.overflowed {
        return Err("overflow");
    }
    if rc != 1 {
        return Err("encode-failed");
    }
    Ok(std::mem::take(&mut writer.buf))
}

/// Decode WebP bytes to RGBA. Returns (pixels, width, height).
pub fn decode_webp_rgba(data: &[u8]) -> Option<(Vec<u8>, i32, i32)> {
    let mut w = 0i32;
    let mut h = 0i32;
    if unsafe { WebPGetInfo(data.as_ptr(), data.len(), &mut w, &mut h) } != 1 {
        return None;
    }
    let ptr = unsafe { WebPDecodeRGBA(data.as_ptr(), data.len(), &mut w, &mut h) };
    if ptr.is_null() {
        return None;
    }
    let px = unsafe { std::slice::from_raw_parts(ptr, (w * h * 4) as usize).to_vec() };
    unsafe { WebPFree(ptr as *mut c_void) };
    Some((px, w, h))
}

/// Runtime self-checks; panics (aborts) on any failure so no benchmark runs
/// on a mis-validated FFI layout.
pub fn self_check() {
    assert_eq!(std::mem::size_of::<WebPConfig>(), 116, "WebPConfig must be 116 bytes");
    assert_eq!(std::mem::size_of::<PictureBuf>(), 256, "WebPPicture must be 256 bytes");
    let cfg = default_config();
    assert!(
        cfg.quality == 75.0
            && cfg.method == 4
            && cfg.segments == 4
            && cfg.sns_strength == 50
            && cfg.filter_strength == 60
            && cfg.filter_type == 1
            && cfg.alpha_quality == 100
            && cfg.pass == 1
            && cfg.near_lossless == 100
            && cfg.qmin == 0
            && cfg.qmax == 100
            && cfg.use_delta_palette == 0
            && cfg.use_sharp_yuv == 0
            && cfg.target_size == 0
            && cfg.thread_level == 0
            && cfg.lossless == 0,
        "libwebp default config values do not match upstream encode.h v1.3.2"
    );

    // 64x64 gradient: advanced API must be byte-identical to the simple API.
    let (w, h) = (64i32, 64i32);
    let mut rgba = vec![0u8; (w * h * 4) as usize];
    for y in 0..h {
        for x in 0..w {
            let i = ((y * w + x) * 4) as usize;
            rgba[i] = (x * 4) as u8;
            rgba[i + 1] = (y * 4) as u8;
            rgba[i + 2] = 128;
            rgba[i + 3] = 255;
        }
    }
    let mut out: *mut u8 = std::ptr::null_mut();
    let n = unsafe { WebPEncodeRGBA(rgba.as_ptr(), w, h, w * 4, 90.0, &mut out) };
    assert!(n > 0 && !out.is_null());
    let simple = unsafe { std::slice::from_raw_parts(out, n).to_vec() };
    unsafe { WebPFree(out as *mut c_void) };

    let mut bgra = rgba.clone();
    for px in bgra.chunks_exact_mut(4) {
        px.swap(0, 2);
    }
    let mut cfg90 = default_config();
    cfg90.quality = 90.0;
    let mut enc_ns = 0u128;
    let adv = encode_advanced(&cfg90, &bgra, w, h, ENCODE_TARGET, &mut enc_ns)
        .expect("advanced encode must succeed in self-check");
    assert_eq!(adv, simple, "advanced API output must equal simple API output at same settings");

    // Lossless preset round-trip must be pixel-exact.
    let cfg_ll = lossless_preset_config(6);
    let ll = encode_advanced(&cfg_ll, &bgra, w, h, ENCODE_TARGET, &mut enc_ns)
        .expect("lossless encode must succeed in self-check");
    let (dec, dw, dh) = decode_webp_rgba(&ll).expect("lossless output must decode");
    assert_eq!((dw, dh), (w, h));
    assert_eq!(dec, rgba, "lossless round-trip must be pixel-exact");

    // Bounded writer must abort over-cap encodes.
    let mut pic = PictureBuf::new();
    pic.set_argb(bgra.as_ptr(), w, h, w);
    let mut tiny = Box::new(BoundedWriter::new(10));
    pic.set_writer(bounded_writer_fn as usize, &mut *tiny as *mut BoundedWriter as *mut c_void);
    let rc = unsafe { WebPEncode(&cfg90, pic.as_mut_ptr()) };
    assert_eq!(rc, 0, "over-cap encode must fail");
    assert!(tiny.overflowed, "bounded writer must flag overflow");
    let _ = unsafe { WebPEncodeLosslessRGBA(rgba.as_ptr(), w, h, w * 4, &mut out) };
    if !out.is_null() {
        unsafe { WebPFree(out as *mut c_void) };
    }
    eprintln!("[self-check] libwebp {} FFI OK (config 116B, picture 256B, advanced==simple, lossless exact, bounded writer)", encoder_version_string());
}
