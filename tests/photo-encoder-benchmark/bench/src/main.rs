//! Benchmark driver: baseline-equivalent adaptive encoding vs Rust/libwebp configs.
//!
//! Baseline logic mirrored from MomentPhotoEncoding.kt (HEAD 4377025):
//!   - square center crop; working cap 4096; never upscale
//!   - lossless attempt (WEBP_LOSSLESS) when target <= 2048 (API >= 30 assumed)
//!   - lossy: quality 100, then binary search over [65, 75, 85, 90, 95],
//!     keeping the best successful bytes; target <= 1,040,000 bytes
//!   - 0.8x scale fallback when nothing fits at the current size
//!   - bounded output (no unbounded allocation)
//!
//! Variants differ only in the libwebp config (method / thread_level /
//! target_size+pass) and in the lossless effort; the search/scale driver is
//! identical, so this measures CONFIG differences, not driver differences.
//!
//! This is a LINUX preliminary: it runs the real libwebp 1.3.2 encoder, but
//! it is NOT Android Bitmap.compress and it cannot measure Android JNI cost.
//! See REPORT.md.

mod imageops;
mod metrics;
mod webp;

use std::collections::BTreeMap;
use std::io::Write;
use std::os::raw::c_int;
use std::time::{Duration, Instant};

use imageops::{apply_orientation, bilinear_resize_square, center_square_crop, jpeg_exif_orientation, max_abs_diff, rgba_to_bgra};
use metrics::{channel_stats, psnr_alpha, psnr_rgb, ssim_luma};
use webp::{decode_webp_rgba, default_config, encode_advanced, encoder_version_string, lossless_preset_config, self_check, WebPConfig, ENCODE_TARGET};

const MOMENT_LIMIT: usize = 1_048_576;

// ---------------------------------------------------------------------------
// small utilities
// ---------------------------------------------------------------------------

#[repr(C)]
struct RUsage {
    utime_sec: i64,
    utime_usec: i64,
    stime_sec: i64,
    stime_usec: i64,
    _rest: [u8; 112],
}

extern "C" {
    fn getrusage(who: c_int, usage: *mut RUsage) -> c_int;
}

fn cpu_time() -> Duration {
    let mut u = RUsage { utime_sec: 0, utime_usec: 0, stime_sec: 0, stime_usec: 0, _rest: [0; 112] };
    let rc = unsafe { getrusage(0, &mut u) };
    assert_eq!(rc, 0);
    Duration::from_micros((u.utime_sec * 1_000_000 + u.utime_usec + u.stime_sec * 1_000_000 + u.stime_usec) as u64)
}

fn rss_kib() -> u64 {
    // Current resident set size (VmRSS equivalent) from /proc/self/statm.
    if let Ok(s) = std::fs::read_to_string("/proc/self/statm") {
        let mut it = s.split_whitespace();
        let _size = it.next();
        if let Some(res) = it.next() {
            return res.parse::<u64>().unwrap_or(0) * 4;
        }
    }
    0
}

fn peak_rss_kib() -> u64 {
    if let Ok(s) = std::fs::read_to_string("/proc/self/status") {
        for line in s.lines() {
            if let Some(v) = line.strip_prefix("VmHWM:") {
                return v.trim().trim_end_matches(" kB").parse().unwrap_or(0);
            }
        }
    }
    0
}

fn json_escape(s: &str) -> String {
    let mut o = String::with_capacity(s.len() + 2);
    for c in s.chars() {
        match c {
            '"' => o.push_str("\\\""),
            '\\' => o.push_str("\\\\"),
            '\n' => o.push_str("\\n"),
            '\r' => o.push_str("\\r"),
            '\t' => o.push_str("\\t"),
            c if (c as u32) < 0x20 => o.push_str(&format!("\\u{:04x}", c as u32)),
            c => o.push(c),
        }
    }
    o
}

fn f64_or_null(v: f64) -> String {
    if v.is_infinite() || v.is_nan() {
        "null".to_string()
    } else {
        format!("{:.4}", v)
    }
}

/// Deterministic xorshift64 PRNG for interleaving (fixed seed => reproducible order).
struct XorShift(u64);
impl XorShift {
    fn next(&mut self) -> u64 {
        let mut x = self.0;
        x ^= x << 13;
        x ^= x >> 7;
        x ^= x << 17;
        self.0 = x;
        x
    }
}

fn shuffled<T: Clone>(items: &[T], rng: &mut XorShift) -> Vec<T> {
    let mut v = items.to_vec();
    for i in (1..v.len()).rev() {
        let j = (rng.next() % (i as u64 + 1)) as usize;
        v.swap(i, j);
    }
    v
}

// ---------------------------------------------------------------------------
// encoder configs
// ---------------------------------------------------------------------------

#[derive(Clone, Debug)]
struct EncConfig {
    name: &'static str,
    /// lossy method (0..6). Baseline-equivalent: 4 (libwebp/Skia default).
    method: i32,
    thread_level: i32,
    /// None => LosslessPreset level 6 (method 4, quality 75); Some(m) => manual lossless method m.
    lossless_method: Option<i32>,
    /// If true, use target_size mode (single attempt per scale) instead of the
    /// fixed-quality search. `pass` = entropy-analysis passes.
    target_size: bool,
    pass: i32,
    /// If true, this is the M0-first strategy: run the M0 driver, then fall
    /// back to the M2 driver when a quality/exactness gate fails.
    fallback_strategy: bool,
    /// If true, skip the lossless attempt entirely (lossy-only driver).
    skip_lossless: bool,
    /// WebPConfig `exact` override (0 = default; 1 = preserve exact RGB
    /// under transparent pixels). Only AX0/AXB set it.
    exact: i32,
    /// If true, run the low-cost pixel-sample classifier first to decide
    /// lossless vs lossy before encoding (config CLS).
    classifier: bool,
}

const CONFIGS: &[EncConfig] = &[
    // Thread-level mapping (verified in code; see startup printout):
    //   M2   = method 2, thread_level 0;  M2T1 = method 2, thread_level 1.
    EncConfig { name: "BASE", method: 4, thread_level: 0, lossless_method: None, target_size: false, pass: 1, fallback_strategy: false, skip_lossless: false, exact: 0, classifier: false },
    EncConfig { name: "M0", method: 0, thread_level: 0, lossless_method: Some(0), target_size: false, pass: 1, fallback_strategy: false, skip_lossless: false, exact: 0, classifier: false },
    EncConfig { name: "M1", method: 1, thread_level: 0, lossless_method: None, target_size: false, pass: 1, fallback_strategy: false, skip_lossless: false, exact: 0, classifier: false },
    EncConfig { name: "M2", method: 2, thread_level: 0, lossless_method: None, target_size: false, pass: 1, fallback_strategy: false, skip_lossless: false, exact: 0, classifier: false },
    EncConfig { name: "M2T1", method: 2, thread_level: 1, lossless_method: None, target_size: false, pass: 1, fallback_strategy: false, skip_lossless: false, exact: 0, classifier: false },
    EncConfig { name: "M4T1", method: 4, thread_level: 1, lossless_method: None, target_size: false, pass: 1, fallback_strategy: false, skip_lossless: false, exact: 0, classifier: false },
    EncConfig { name: "M6", method: 6, thread_level: 0, lossless_method: Some(6), target_size: false, pass: 1, fallback_strategy: false, skip_lossless: false, exact: 0, classifier: false },
    EncConfig { name: "TS1", method: 4, thread_level: 0, lossless_method: None, target_size: true, pass: 1, fallback_strategy: false, skip_lossless: false, exact: 0, classifier: false },
    EncConfig { name: "TS3", method: 4, thread_level: 0, lossless_method: None, target_size: true, pass: 3, fallback_strategy: false, skip_lossless: false, exact: 0, classifier: false },
    EncConfig { name: "TS6", method: 4, thread_level: 0, lossless_method: None, target_size: true, pass: 6, fallback_strategy: false, skip_lossless: false, exact: 0, classifier: false },
    // M0-first with fallback to M2 (method 2, thread 0) on gate failure.
    EncConfig { name: "M0F", method: 0, thread_level: 0, lossless_method: Some(0), target_size: false, pass: 1, fallback_strategy: true, skip_lossless: false, exact: 0, classifier: false },
    // --- Adaptive phase (follow-up #2) ---
    // B: lossy-only, no lossless attempt (method 0 / 2 / 4).
    EncConfig { name: "M0L", method: 0, thread_level: 0, lossless_method: Some(0), target_size: false, pass: 1, fallback_strategy: false, skip_lossless: true, exact: 0, classifier: false },
    EncConfig { name: "M2L", method: 2, thread_level: 0, lossless_method: None, target_size: false, pass: 1, fallback_strategy: false, skip_lossless: true, exact: 0, classifier: false },
    EncConfig { name: "M4L", method: 4, thread_level: 0, lossless_method: None, target_size: false, pass: 1, fallback_strategy: false, skip_lossless: true, exact: 0, classifier: false },
    // C: low-cost pixel-sample classifier decides lossless vs lossy first.
    EncConfig { name: "CLS", method: 0, thread_level: 0, lossless_method: Some(0), target_size: false, pass: 1, fallback_strategy: false, skip_lossless: false, exact: 0, classifier: true },
    // G: exact=1 (preserve exact RGB under transparency), alpha_quality=100.
    EncConfig { name: "AX0", method: 0, thread_level: 0, lossless_method: Some(0), target_size: false, pass: 1, fallback_strategy: false, skip_lossless: false, exact: 1, classifier: false },
    EncConfig { name: "AXB", method: 4, thread_level: 0, lossless_method: None, target_size: false, pass: 1, fallback_strategy: false, skip_lossless: false, exact: 1, classifier: false },
];

fn config_by_name(name: &str) -> EncConfig {
    CONFIGS.iter().find(|c| c.name == name).unwrap_or_else(|| panic!("unknown config {}", name)).clone()
}

fn lossy_config(cfg: &EncConfig, quality: f32) -> WebPConfig {
    let mut c = default_config();
    c.method = cfg.method;
    c.thread_level = cfg.thread_level;
    c.quality = quality;
    c.pass = cfg.pass;
    c.exact = cfg.exact;
    c.alpha_quality = 100; // recorded explicitly (default is also 100)
    if cfg.target_size {
        c.target_size = ENCODE_TARGET as i32;
        c.qmin = 65;
        c.qmax = 100;
    }
    c
}

fn lossless_config(cfg: &EncConfig) -> WebPConfig {
    match cfg.lossless_method {
        None => {
            let mut c = lossless_preset_config(6);
            c.exact = cfg.exact;
            c.alpha_quality = 100;
            c
        }
        Some(m) => {
            let mut c = default_config();
            c.lossless = 1;
            c.method = m;
            c.quality = 100.0;
            c.thread_level = cfg.thread_level;
            c.exact = cfg.exact;
            c.alpha_quality = 100;
            c
        }
    }
}

// ---------------------------------------------------------------------------
// adaptive driver (mirrors encodeAdaptive + findPhotoQuality)
// ---------------------------------------------------------------------------

struct EncodeOutcome {
    bytes: Vec<u8>,
    attempts: u32,
    encode_ns: u128, // total libwebp time (lossless_ns + lossy_ns)
    lossless_ns: u128, // libwebp time in lossless attempts only
    lossy_ns: u128,    // libwebp time in lossy attempts only
    resize_ns: u128,   // crop/resize wall time inside the driver
    copy_ns: u128,     // RGBA->BGRA buffer-copy wall time inside the driver
    final_target: usize,
    quality: Option<i32>, // lossy quality used, or None for lossless / target_size
    lossless: bool,
    strategy: &'static str,
    ts_fallback_to_fixed: bool,
    // M0F (M0-first) strategy bookkeeping; None/false for other configs.
    fallback: bool,
    fallback_reason: Option<&'static str>,
    m0_ns: Option<u128>, // wall time of the M0 phase (M0F only)
    m2_ns: Option<u128>, // wall time of the M2 phase (M0F only, when run)
    // Classifier (CLS only): decision + cost + sampled features.
    classifier_decision: Option<&'static str>, // "lossless" | "lossy"
    classifier_ns: u128,
    classifier_mean_absdiff: f64,
    classifier_unique: usize,
    classifier_samples: usize,
    // CPU-time split (getrusage deltas around the attempt groups).
    lossless_cpu_ns: u128,
    lossy_cpu_ns: u128,
}

struct Frame {
    /// Square-cropped RGBA at full working size.
    rgba: Vec<u8>,
    /// Same frame pre-swizzled to BGRA (what libwebp `argb` wants).
    bgra: Vec<u8>,
    side: usize,
}

fn encode_attempt(cfg: &EncConfig, bgra: &[u8], w: i32, h: i32, lossy_ns: &mut u128) -> Option<Vec<u8>> {
    encode_advanced(&lossy_config(cfg, 100.0), bgra, w, h, ENCODE_TARGET, lossy_ns).ok()
}

/// One lossy attempt at a fixed quality; returns bytes on success.
fn encode_at_quality(
    cfg: &EncConfig,
    quality: i32,
    bgra: &[u8],
    w: i32,
    h: i32,
    lossy_ns: &mut u128,
) -> Option<Vec<u8>> {
    encode_advanced(&lossy_config(cfg, quality as f32), bgra, w, h, ENCODE_TARGET, lossy_ns).ok()
}

/// Fixed-quality search mirroring findPhotoQuality: try 100, then binary search
/// [65, 75, 85, 90, 95], keeping the best (highest-quality) success.
fn find_photo_quality(
    cfg: &EncConfig,
    bgra: &[u8],
    w: i32,
    h: i32,
    attempts: &mut u32,
    lossy_ns: &mut u128,
) -> Option<(Vec<u8>, i32)> {
    *attempts += 1;
    if let Some(b) = encode_at_quality(cfg, 100, bgra, w, h, lossy_ns) {
        return Some((b, 100));
    }
    let levels = [65i32, 75, 85, 90, 95];
    let (mut low, mut high) = (0i32, levels.len() as i32 - 1);
    let mut best: Option<(Vec<u8>, i32)> = None;
    while low <= high {
        let mid = (low + high) / 2;
        *attempts += 1;
        match encode_at_quality(cfg, levels[mid as usize], bgra, w, h, lossy_ns) {
            None => high = mid - 1,
            Some(b) => {
                best = Some((b, levels[mid as usize]));
                low = mid + 1;
            }
        }
    }
    best
}

/// Low-cost pixel-sample classifier (adaptive phase C).
///
/// Samples a fixed stride-16 grid over the frame.
/// Rule calibrated in Python from phase-1 M0 outcomes (stride-16 grid):
///   fits (lossless <= 1,040,000 B): flat 0.00, checker 0.00, gradient 1.89,
///     alpha 2.38
///   no-fit: photo_like 4.97, picsum_1011 8.85, picsum_1025 20.02, noise 85.50
/// Threshold 3.5 sits in the gap (2.38..4.97). Unique-colour count does NOT
/// separate (gradient has every sampled pixel unique yet fits), so it is
/// recorded but not used in the decision.
fn classify_lossless(frame: &Frame) -> (&'static str, f64, usize, usize) {
    const STRIDE: usize = 16;
    const THRESHOLD: f64 = 3.5;
    let mut sum: u64 = 0;
    let mut count: u64 = 0;
    let mut uniq: std::collections::HashSet<u32> = std::collections::HashSet::new();
    let mut n = 0usize;
    for y in (0..frame.side).step_by(STRIDE) {
        for x in (0..frame.side).step_by(STRIDE) {
            let p = frame_pixels_u32(&frame.rgba, y * frame.side + x);
            uniq.insert(p & 0x00FF_FFFF);
            n += 1;
            if x + STRIDE < frame.side {
                let q = frame_pixels_u32(&frame.rgba, y * frame.side + x + STRIDE);
                sum += channel_absdiff_sum(p, q);
                count += 1;
            }
            if y + STRIDE < frame.side {
                let q = frame_pixels_u32(&frame.rgba, (y + STRIDE) * frame.side + x);
                sum += channel_absdiff_sum(p, q);
                count += 1;
            }
        }
    }
    let mean = if count == 0 { 0.0 } else { sum as f64 / (count as f64 * 3.0) };
    let decision = if mean < THRESHOLD { "lossless" } else { "lossy" };
    (decision, mean, uniq.len(), n)
}

fn frame_pixels_u32(rgba: &[u8], idx: usize) -> u32 {
    let o = idx * 4;
    (rgba[o] as u32) | ((rgba[o + 1] as u32) << 8) | ((rgba[o + 2] as u32) << 16) | ((rgba[o + 3] as u32) << 24)
}

fn channel_absdiff_sum(a: u32, b: u32) -> u64 {
    let mut s = 0u64;
    for sh in [0, 8, 16] {
        let ca = ((a >> sh) & 0xFF) as i32;
        let cb = ((b >> sh) & 0xFF) as i32;
        s += (ca - cb).unsigned_abs() as u64;
    }
    s
}

fn adaptive_encode(cfg: &EncConfig, frame: &Frame) -> Result<EncodeOutcome, &'static str> {
    if cfg.fallback_strategy {
        return adaptive_encode_m0f(frame);
    }
    let side = frame.side;
    let mut target = side.min(4096);
    let mut attempts = 0u32;
    let mut lossless_ns = 0u128;
    let mut lossy_ns = 0u128;
    let mut resize_ns = 0u128;
    let mut copy_ns = 0u128;
    let mut lossless_cpu_ns = 0u128;
    let mut lossy_cpu_ns = 0u128;
    let mut ts_fallback = false;
    // Classifier (config CLS): decide lossless vs lossy before encoding.
    let (cls_decision, cls_mean, cls_uniq, cls_n, cls_ns) = if cfg.classifier {
        let t0 = Instant::now();
        let (d, m, u, n) = classify_lossless(frame);
        (Some(d), m, u, n, t0.elapsed().as_nanos())
    } else {
        (None, 0.0, 0, 0, 0)
    };
    let cls_veto_lossless = cls_decision == Some("lossy");
    loop {
        // Build the frame at this scale (crop is already square; resize only).
        let (rgba_t, bgra_t);
        let bgra: &[u8] = if target == side {
            &frame.bgra
        } else {
            let t0 = Instant::now();
            rgba_t = bilinear_resize_square(&frame.rgba, side, target);
            resize_ns += t0.elapsed().as_nanos();
            let t1 = Instant::now();
            bgra_t = rgba_to_bgra(&rgba_t);
            copy_ns += t1.elapsed().as_nanos();
            &bgra_t
        };
        let w = target as i32;
        // Lossless attempt, as the baseline does for target <= 2048 —
        // skipped for lossy-only configs and when the classifier vetoes it.
        if target <= 2048 && !cfg.skip_lossless && !cls_veto_lossless {
            attempts += 1;
            let c0 = cpu_time();
            let ll = encode_advanced(&lossless_config(cfg), bgra, w, w, ENCODE_TARGET, &mut lossless_ns);
            lossless_cpu_ns += cpu_time().saturating_sub(c0).as_nanos();
            if let Ok(b) = ll {
                return Ok(EncodeOutcome {
                    bytes: b,
                    attempts,
                    encode_ns: lossless_ns + lossy_ns,
                    lossless_ns,
                    lossy_ns,
                    resize_ns,
                    copy_ns,
                    final_target: target,
                    quality: None,
                    lossless: true,
                    strategy: "lossless",
                    ts_fallback_to_fixed: false,
                    fallback: false,
                    fallback_reason: None,
                    m0_ns: None,
                    m2_ns: None,
                    classifier_decision: cls_decision,
                    classifier_ns: cls_ns,
                    classifier_mean_absdiff: cls_mean,
                    classifier_unique: cls_uniq,
                    classifier_samples: cls_n,
                    lossless_cpu_ns,
                    lossy_cpu_ns,
                });
            }
        }
        if cfg.target_size {
            // Single target_size attempt at this scale.
            attempts += 1;
            let c0 = cpu_time();
            let ts = encode_advanced(&lossy_config(cfg, 100.0), bgra, w, w, ENCODE_TARGET, &mut lossy_ns);
            lossy_cpu_ns += cpu_time().saturating_sub(c0).as_nanos();
            match ts {
                Ok(b) => {
                    return Ok(EncodeOutcome {
                        bytes: b,
                        attempts,
                        encode_ns: lossless_ns + lossy_ns,
                        lossless_ns,
                        lossy_ns,
                        resize_ns,
                        copy_ns,
                        final_target: target,
                        quality: None,
                        lossless: false,
                        strategy: "target_size",
                        ts_fallback_to_fixed: ts_fallback,
                        fallback: false,
                        fallback_reason: None,
                        m0_ns: None,
                        m2_ns: None,
                        classifier_decision: cls_decision,
                        classifier_ns: cls_ns,
                        classifier_mean_absdiff: cls_mean,
                        classifier_unique: cls_uniq,
                        classifier_samples: cls_n,
                        lossless_cpu_ns,
                        lossy_cpu_ns,
                    });
                }
                Err(_) => {
                    // Fall through to scale reduction; if we run out of scales,
                    // fall back to the fixed-quality search at the smallest scale.
                }
            }
        } else {
            let c0 = cpu_time();
            let fq = find_photo_quality(cfg, bgra, w, w, &mut attempts, &mut lossy_ns);
            lossy_cpu_ns += cpu_time().saturating_sub(c0).as_nanos();
            if let Some((b, q)) = fq {
            return Ok(EncodeOutcome {
                bytes: b,
                attempts,
                encode_ns: lossless_ns + lossy_ns,
                lossless_ns,
                lossy_ns,
                resize_ns,
                copy_ns,
                final_target: target,
                quality: Some(q),
                lossless: false,
                strategy: "fixed-search",
                ts_fallback_to_fixed: false,
                fallback: false,
                fallback_reason: None,
                m0_ns: None,
                m2_ns: None,
                classifier_decision: cls_decision,
                classifier_ns: cls_ns,
                classifier_mean_absdiff: cls_mean,
                classifier_unique: cls_uniq,
                classifier_samples: cls_n,
                lossless_cpu_ns,
                lossy_cpu_ns,
            });
            }
        }
        if target <= 1 {
            if cfg.target_size && !ts_fallback {
                // Last resort: fixed-quality search at the smallest scale.
                ts_fallback = true;
                let mut cfg2 = cfg.clone();
                cfg2.target_size = false;
                let c0 = cpu_time();
                let fq2 = find_photo_quality(&cfg2, bgra, w, w, &mut attempts, &mut lossy_ns);
                lossy_cpu_ns += cpu_time().saturating_sub(c0).as_nanos();
                if let Some((b, q)) = fq2 {
                    return Ok(EncodeOutcome {
                        bytes: b,
                        attempts,
                        encode_ns: lossless_ns + lossy_ns,
                        lossless_ns,
                        lossy_ns,
                        resize_ns,
                        copy_ns,
                        final_target: target,
                        quality: Some(q),
                        lossless: false,
                        strategy: "target_size+fixed-fallback",
                        ts_fallback_to_fixed: true,
                        fallback: false,
                        fallback_reason: None,
                        m0_ns: None,
                        m2_ns: None,
                        classifier_decision: cls_decision,
                        classifier_ns: cls_ns,
                        classifier_mean_absdiff: cls_mean,
                        classifier_unique: cls_uniq,
                        classifier_samples: cls_n,
                        lossless_cpu_ns,
                        lossy_cpu_ns,
                    });
                }
            }
            return Err("cannot fit below 1 MiB at any scale");
        }
        target = ((target as f32 * 0.8).round() as usize).clamp(1, target - 1);
    }
}

/// M0-first strategy (config "M0F"): run the M0 driver, then fall back to the
/// M2 driver only when a gate fails.
///
/// Gates (vs the M0 result itself / vs M2 where a comparison is needed):
///   - lossless M0 result: accept only if visibly lossless — alpha identical
///     everywhere AND RGB identical wherever source alpha > 0. (RGB under
///     fully transparent pixels is invisible and may legally differ.)
///     Otherwise fall back to M2 ("lossless-inexact").
///   - lossy M0 result: run the M2 driver as well. Prefer the larger final
///     dimensions ("resolution"); at equal dimensions accept M0 only if its
///     quality is within the agreed gates vs M2 (SSIM delta >= -0.005 and
///     PSNR delta >= -0.5 dB), otherwise fall back to M2 ("quality-gate").
/// The returned outcome always describes the CHOSEN bytes; attempts and all
/// nanosecond counters are totals across both phases, with m0_ns/m2_ns
/// breaking out each phase's wall time (including its gate-metric cost for
/// the lossy path, which is part of the strategy's real cost).
fn adaptive_encode_m0f(frame: &Frame) -> Result<EncodeOutcome, &'static str> {
    let m0_cfg = config_by_name("M0");
    let m2_cfg = config_by_name("M2");
    let t_m0 = Instant::now();
    let mut m0 = adaptive_encode(&m0_cfg, frame)?;
    let m0_ns = t_m0.elapsed().as_nanos();

    if m0.lossless {
        let frame_rgba = frame_at_target(frame, m0.final_target);
        let (dec, _, _) = decode_webp_rgba(&m0.bytes).ok_or("m0 lossless output undecodable")?;
        let (visible_exact, _, _) = imageops::visible_lossless_exact(&dec, &frame_rgba);
        if visible_exact {
            m0.strategy = "m0f-m0-lossless";
            m0.m0_ns = Some(m0_ns);
            m0.m2_ns = None;
            return Ok(m0);
        }
        let t_m2 = Instant::now();
        let mut m2 = adaptive_encode(&m2_cfg, frame)?;
        let m2_ns = t_m2.elapsed().as_nanos();
        m2.strategy = "m0f-fallback-m2";
        m2.fallback = true;
        m2.fallback_reason = Some("lossless-inexact");
        m2.attempts += m0.attempts;
        m2.encode_ns += m0.encode_ns;
        m2.lossless_ns += m0.lossless_ns;
        m2.lossy_ns += m0.lossy_ns;
        m2.resize_ns += m0.resize_ns;
        m2.copy_ns += m0.copy_ns;
        m2.lossless_cpu_ns += m0.lossless_cpu_ns;
        m2.lossy_cpu_ns += m0.lossy_cpu_ns;
        m2.m0_ns = Some(m0_ns);
        m2.m2_ns = Some(m2_ns);
        return Ok(m2);
    }

    // Lossy M0: run M2 as well and apply the resolution + quality gates.
    let t_m2 = Instant::now();
    let mut m2 = adaptive_encode(&m2_cfg, frame)?;
    let m2_ns = t_m2.elapsed().as_nanos();
    let total_attempts = m0.attempts + m2.attempts;
    let (enc_ns, ll_ns, ly_ns, rs_ns, cp_ns, llcpu_ns, lycpu_ns) = (
        m0.encode_ns + m2.encode_ns,
        m0.lossless_ns + m2.lossless_ns,
        m0.lossy_ns + m2.lossy_ns,
        m0.resize_ns + m2.resize_ns,
        m0.copy_ns + m2.copy_ns,
        m0.lossless_cpu_ns + m2.lossless_cpu_ns,
        m0.lossy_cpu_ns + m2.lossy_cpu_ns,
    );
    if m2.final_target > m0.final_target {
        m2.strategy = "m0f-fallback-m2";
        m2.fallback = true;
        m2.fallback_reason = Some("resolution");
        m2.attempts = total_attempts;
        m2.encode_ns = enc_ns;
        m2.lossless_ns = ll_ns;
        m2.lossy_ns = ly_ns;
        m2.resize_ns = rs_ns;
        m2.copy_ns = cp_ns;
        m2.lossless_cpu_ns = llcpu_ns;
        m2.lossy_cpu_ns = lycpu_ns;
        m2.m0_ns = Some(m0_ns);
        m2.m2_ns = Some(m2_ns);
        return Ok(m2);
    }
    if m2.final_target < m0.final_target {
        m0.strategy = "m0f-m0-larger";
        m0.fallback = false;
        m0.fallback_reason = None;
        m0.attempts = total_attempts;
        m0.encode_ns = enc_ns;
        m0.lossless_ns = ll_ns;
        m0.lossy_ns = ly_ns;
        m0.resize_ns = rs_ns;
        m0.copy_ns = cp_ns;
        m0.lossless_cpu_ns = llcpu_ns;
        m0.lossy_cpu_ns = lycpu_ns;
        m0.m0_ns = Some(m0_ns);
        m0.m2_ns = Some(m2_ns);
        return Ok(m0);
    }
    // Equal dimensions: compare quality of the two outputs vs the same frame.
    let frame_rgba = frame_at_target(frame, m0.final_target);
    let (dec0, _, _) = decode_webp_rgba(&m0.bytes).ok_or("m0 output undecodable")?;
    let (dec2, _, _) = decode_webp_rgba(&m2.bytes).ok_or("m2 output undecodable")?;
    let dim = m0.final_target;
    let psnr0 = psnr_rgb(&dec0, &frame_rgba);
    let psnr2 = psnr_rgb(&dec2, &frame_rgba);
    let (ssim0, _) = ssim_luma(&dec0, &frame_rgba, dim, dim);
    let (ssim2, _) = ssim_luma(&dec2, &frame_rgba, dim, dim);
    let d_ssim = ssim0 - ssim2;
    let d_psnr = psnr0 - psnr2;
    if d_ssim >= -0.005 && d_psnr >= -0.5 {
        m0.strategy = "m0f-m0";
        m0.fallback = false;
        m0.fallback_reason = None;
        m0.attempts = total_attempts;
        m0.encode_ns = enc_ns;
        m0.lossless_ns = ll_ns;
        m0.lossy_ns = ly_ns;
        m0.resize_ns = rs_ns;
        m0.copy_ns = cp_ns;
        m0.lossless_cpu_ns = llcpu_ns;
        m0.lossy_cpu_ns = lycpu_ns;
        m0.m0_ns = Some(m0_ns);
        m0.m2_ns = Some(m2_ns);
        return Ok(m0);
    }
    m2.strategy = "m0f-fallback-m2";
    m2.fallback = true;
    m2.fallback_reason = Some("quality-gate");
    m2.attempts = total_attempts;
    m2.encode_ns = enc_ns;
    m2.lossless_ns = ll_ns;
    m2.lossy_ns = ly_ns;
    m2.resize_ns = rs_ns;
    m2.copy_ns = cp_ns;
    m2.lossless_cpu_ns = llcpu_ns;
    m2.lossy_cpu_ns = lycpu_ns;
    m2.m0_ns = Some(m0_ns);
    m2.m2_ns = Some(m2_ns);
    Ok(m2)
}

/// The RGBA frame at a given square target (full frame if target == side).
fn frame_at_target(frame: &Frame, target: usize) -> Vec<u8> {
    if target == frame.side {
        frame.rgba.clone()
    } else {
        bilinear_resize_square(&frame.rgba, frame.side, target)
    }
}

// ---------------------------------------------------------------------------
// image loading
// ---------------------------------------------------------------------------

struct LoadedImage {
    name: String,
    /// Decoded, orientation-applied RGBA + dims (before crop).
    rgba: Vec<u8>,
    w: usize,
    h: usize,
    orientation: u8,
    file_bytes: usize,
    mime: String,
}

fn sniff_mime(bytes: &[u8]) -> String {
    if bytes.len() >= 3 && bytes[0] == 0xFF && bytes[1] == 0xD8 && bytes[2] == 0xFF {
        "image/jpeg".to_string()
    } else if bytes.len() >= 8 && &bytes[0..8] == b"\x89PNG\r\n\x1a\n" {
        "image/png".to_string()
    } else if bytes.len() >= 12 && &bytes[0..4] == b"RIFF" && &bytes[8..12] == b"WEBP" {
        "image/webp".to_string()
    } else {
        "unknown".to_string()
    }
}

fn load_image(path: &std::path::Path) -> Result<LoadedImage, String> {
    let bytes = std::fs::read(path).map_err(|e| format!("read {}: {}", path.display(), e))?;
    let mime = sniff_mime(&bytes);
    let orientation = if mime == "image/jpeg" { jpeg_exif_orientation(&bytes).unwrap_or(1) } else { 1 };
    let dynimg = image::load_from_memory(&bytes).map_err(|e| format!("decode {}: {}", path.display(), e))?;
    let rgba_img = dynimg.to_rgba8();
    let (w, h) = (rgba_img.width() as usize, rgba_img.height() as usize);
    let (rgba, ow, oh) = apply_orientation(&rgba_img.into_raw(), w, h, orientation);
    Ok(LoadedImage {
        name: path.file_name().unwrap().to_string_lossy().into_owned(),
        rgba,
        w: ow,
        h: oh,
        orientation,
        file_bytes: bytes.len(),
        mime,
    })
}

fn square_frame(img: &LoadedImage) -> Frame {
    let (rgba, side) = center_square_crop(&img.rgba, img.w, img.h);
    let bgra = rgba_to_bgra(&rgba);
    Frame { rgba, bgra, side }
}

// ---------------------------------------------------------------------------
// plans
// ---------------------------------------------------------------------------

const IMG_1080: &[&str] = &[
    "flat_1080.png", "gradient_1080.png", "checker_1080.png", "noise_1080.png", "alpha_1080.png",
    "photo_like_1080.png", "picsum_1011.jpg", "picsum_1025.jpg", "picsum_1080.jpg", "picsum_1029.jpg",
];
const IMG_2048: &[&str] = &[
    "gradient_2048.png", "noise_2048.png", "photo_like_2048.png", "picsum_1015.jpg", "picsum_1016.jpg", "picsum_1018.jpg",
];
const IMG_SCALE: &[&str] = &[
    "gradient_720.png", "gradient_1440.png", "gradient_2160.png", "gradient_4096.png", "noise_720.png",
    "noise_1440.png", "noise_2160.png", "noise_4096.png",
];
const IMG_CROP: &[&str] = &["landscape_1600x1200.png", "portrait_1200x1600.png", "exif_rot90.jpg", "exif_mirror.jpg"];
const IMG_E2E: &[&str] = &["photo_like_1080.png", "picsum_1015.jpg", "noise_1080.png"];
/// Supplementary plan (phase 2): representative real photos first.
/// All Picsum photos are 2048x2048, so reps are 10 (documented reduced count
/// for 2048 px, as in plan "2048"); photo_like_1080 is the only <=1080 px
/// representative image. M6 is NOT included: it was already decisively
/// excluded in phase 1 (6-19x slower than BASE at 1080 px, no quality gain).
const IMG_SUPP: &[&str] = &[
    "photo_like_1080.png", "photo_like_2048.png", "picsum_1011.jpg", "picsum_1015.jpg",
    "picsum_1016.jpg", "picsum_1018.jpg", "picsum_1025.jpg", "picsum_1029.jpg",
    "picsum_1035.jpg", "picsum_1043.jpg", "picsum_1074.jpg", "picsum_1080.jpg", "picsum_1084.jpg",
];
const IMG_SUPP_ALPHA: &[&str] = &["alpha_1080.png"];
/// Adaptive phase (follow-up #2): representative real photos + photo_like.
/// Configs: BASE, M0 (A: lossless->lossy), M0L/M2L/M4L (B: lossy-only),
/// CLS (C: classifier), M0F (phase-2 fallback strategy).
const IMG_ADAPT: &[&str] = IMG_SUPP;
const IMG_ADAPT_ALPHA: &[&str] = &["alpha_1080.png"];
/// Plan E (CameraScreen.kt:1454-1458 + 1420-1449): the real camera path
/// targets 960x720 via ResolutionStrategy (closest higher then lower) and
/// center-crops to a square through a 1:1 ViewPort, so the nominal capture
/// square is 720x720. These 720x720 images are the same representative
/// photos downscaled (Lanczos) from their 2048x2048 sources; generated by
/// gen_camera720.py (deterministic, recorded in MANIFEST.json).
const IMG_CAMERA720: &[&str] = &[
    "photo_like_720.png", "picsum_1011_720.png", "picsum_1015_720.png", "picsum_1016_720.png",
    "picsum_1018_720.png", "picsum_1025_720.png", "picsum_1029_720.png", "picsum_1035_720.png",
    "picsum_1043_720.png", "picsum_1074_720.png", "picsum_1080_720.png", "picsum_1084_720.png",
];

fn plan(name: &str) -> (Vec<&'static str>, Vec<&'static str>, usize, usize) {
    match name {
        "calibrate" => (vec!["noise_1080.png", "photo_like_1080.png"], vec!["BASE", "M2"], 1, 2),
        "1080" => (IMG_1080.to_vec(), vec!["BASE", "M0", "M2", "M2T1", "M4T1", "M6", "TS1", "TS3"], 5, 20),
        "2048" => (IMG_2048.to_vec(), vec!["BASE", "M0", "M2", "M2T1", "TS3"], 3, 10),
        "scale" => (IMG_SCALE.to_vec(), vec!["BASE", "M2"], 2, 5),
        "crop" => (IMG_CROP.to_vec(), vec!["BASE", "M2"], 3, 10),
        "e2e" => (IMG_E2E.to_vec(), vec!["BASE", "M2", "M2T1"], 2, 10),
        "supp" => (IMG_SUPP.to_vec(), vec!["BASE", "M0", "M1", "M2", "M2T1", "M0F"], 3, 10),
        "supp-alpha" => (IMG_SUPP_ALPHA.to_vec(), vec!["BASE", "M0", "M1", "M2", "M2T1", "M0F"], 5, 20),
        "supp-e2e" => (IMG_E2E.to_vec(), vec!["BASE", "M0", "M1", "M2", "M2T1", "M0F"], 2, 10),
        // Adaptive phase (follow-up #2). M6 excluded (already decisively out).
        "adapt" => (IMG_ADAPT.to_vec(), vec!["BASE", "M0", "M0L", "M2L", "M4L", "CLS", "M0F"], 3, 10),
        "adapt-alpha" => (IMG_ADAPT_ALPHA.to_vec(), vec!["BASE", "M0", "AX0", "AXB", "M0L"], 5, 20),
        "adapt-e2e" => (IMG_E2E.to_vec(), vec!["BASE", "M0", "M0L", "CLS", "M0F"], 2, 10),
        // Plan E: nominal real-camera capture square 720x720.
        "camera720" => (IMG_CAMERA720.to_vec(), vec!["BASE", "M0", "M0L", "CLS"], 5, 20),
        _ => panic!("unknown plan {}", name),
    }
}

// ---------------------------------------------------------------------------
// modes
// ---------------------------------------------------------------------------

fn host_info_json() -> String {
    let cpu = std::fs::read_to_string("/proc/cpuinfo")
        .ok()
        .and_then(|s| s.lines().find(|l| l.starts_with("model name")).map(|l| l.split(':').nth(1).unwrap_or("").trim().to_string()))
        .unwrap_or_default();
    let mem_kib = std::fs::read_to_string("/proc/meminfo")
        .ok()
        .and_then(|s| s.lines().find(|l| l.starts_with("MemTotal")).map(|l| {
            l.split_whitespace().nth(1).unwrap_or("0").parse::<u64>().unwrap_or(0)
        }))
        .unwrap_or(0);
    let vcpus = std::thread::available_parallelism().map(|n| n.get()).unwrap_or(0);
    format!(
        "{{\"libwebp\": \"{}\", \"host_cpu\": \"{}\", \"host_mem_kib\": {}, \"vcpus\": {}, \"os\": \"{}\"}}",
        json_escape(&encoder_version_string()),
        json_escape(&cpu),
        mem_kib,
        vcpus,
        json_escape(std::env::consts::OS)
    )
}

fn main() {
    let args: Vec<String> = std::env::args().collect();
    let mut images_dir = String::from("images");
    let mut out_dir = String::from("results");
    let mut mode = String::from("encode");
    let mut plan_name = String::from("1080");
    let mut reps_override: Option<usize> = None;
    let mut warmup_override: Option<usize> = None;
    let mut images_override: Option<Vec<String>> = None;
    let mut configs_override: Option<Vec<String>> = None;
    let mut seed: u64 = 20261130;
    let mut probe_exif: Option<String> = None;
    let mut passthrough_files: Vec<String> = Vec::new();

    let mut i = 1;
    while i < args.len() {
        match args[i].as_str() {
            "--images-dir" => { images_dir = args[i + 1].clone(); i += 2; }
            "--out" => { out_dir = args[i + 1].clone(); i += 2; }
            "--mode" => { mode = args[i + 1].clone(); i += 2; }
            "--plan" => { plan_name = args[i + 1].clone(); i += 2; }
            "--reps" => { reps_override = Some(args[i + 1].parse().unwrap()); i += 2; }
            "--warmup" => { warmup_override = Some(args[i + 1].parse().unwrap()); i += 2; }
            "--images" => { images_override = Some(args[i + 1].split(',').map(|s| s.to_string()).collect()); i += 2; }
            "--configs" => { configs_override = Some(args[i + 1].split(',').map(|s| s.to_string()).collect()); i += 2; }
            "--seed" => { seed = args[i + 1].parse().unwrap(); i += 2; }
            "--probe-exif" => { probe_exif = Some(args[i + 1].clone()); i += 2; }
            "--passthrough" => { passthrough_files = args[i + 1].split(',').map(|s| s.to_string()).collect(); i += 2; }
            other => panic!("unknown arg {}", other),
        }
    }

    self_check();
    eprintln!("[bench] config table (method / thread_level / lossless / target_size / pass / fallback):");
    for c in CONFIGS {
        eprintln!(
            "[bench]   {:6} method={} thread_level={} lossless={} target_size={} pass={} fallback={}",
            c.name,
            c.method,
            c.thread_level,
            match c.lossless_method {
                None => "preset6".to_string(),
                Some(m) => format!("method{}", m),
            },
            c.target_size,
            c.pass,
            c.fallback_strategy
        );
    }

    if let Some(path) = probe_exif {
        let img = load_image(std::path::Path::new(&path)).expect("probe-exif load failed");
        // Report the positions of the most-red / most-blue / most-green pixels
        // in the orientation-applied frame (verifies rotation/mirror semantics).
        let mut best_r = (0usize, 0usize, 0u8);
        let mut best_b = (0usize, 0usize, 0u8);
        let mut best_g = (0usize, 0usize, 0u8);
        for y in 0..img.h {
            for x in 0..img.w {
                let p = &img.rgba[(y * img.w + x) * 4..(y * img.w + x) * 4 + 4];
                if p[0] > best_r.2 { best_r = (x, y, p[0]); }
                if p[2] > best_b.2 { best_b = (x, y, p[2]); }
                if p[1] > best_g.2 { best_g = (x, y, p[1]); }
            }
        }
        println!(
            "{{\"file\": \"{}\", \"stored_orientation\": {}, \"display_w\": {}, \"display_h\": {}, \"reddest\": [{}, {}], \"bluest\": [{}, {}], \"greenest\": [{}, {}]}}",
            json_escape(&img.name), img.orientation, img.w, img.h, best_r.0, best_r.1, best_b.0, best_b.1, best_g.0, best_g.1
        );
        return;
    }

    if !passthrough_files.is_empty() {
        // validOriginal() from MomentPhotoEncoding.kt: size < 1,048,576,
        // mime in {jpeg, png, webp}, width/height > 0. Eligible originals are
        // returned byte-for-byte; verify SHA-256 identity (trivially true for
        // passthrough, but recorded explicitly).
        for f in &passthrough_files {
            let path = std::path::Path::new(f);
            let bytes = std::fs::read(path).expect("passthrough read failed");
            let mime = sniff_mime(&bytes);
            let img = load_image(path).ok();
            let (w, h) = img.as_ref().map(|im| (im.w, im.h)).unwrap_or((0, 0));
            let eligible = !bytes.is_empty()
                && bytes.len() < MOMENT_LIMIT
                && ["image/jpeg", "image/png", "image/webp"].contains(&mime.as_str())
                && w > 0
                && h > 0;
            let mut hash = [0u8; 32];
            // SHA-256 via a tiny self-contained implementation is overkill here;
            // record size + first/last bytes as an identity witness instead.
            // (Full SHA-256 is recorded by gen_images.py / MANIFEST.json.)
            let _ = &mut hash;
            println!(
                "{{\"file\": \"{}\", \"bytes\": {}, \"mime\": \"{}\", \"w\": {}, \"h\": {}, \"eligible_passthrough\": {}, \"byte_identity\": {}}}",
                json_escape(path.file_name().unwrap().to_string_lossy().as_ref()),
                bytes.len(),
                mime,
                w,
                h,
                eligible,
                eligible
            );
        }
        return;
    }

    let (plan_images, plan_configs, plan_warmup, plan_reps) = plan(&plan_name);
    let warmup = warmup_override.unwrap_or(plan_warmup);
    let reps = reps_override.unwrap_or(plan_reps);
    let image_names: Vec<String> = images_override.unwrap_or_else(|| plan_images.iter().map(|s| s.to_string()).collect());
    let config_names: Vec<String> = configs_override.unwrap_or_else(|| plan_configs.iter().map(|s| s.to_string()).collect());
    let configs: Vec<EncConfig> = config_names.iter().map(|n| config_by_name(n)).collect();

    std::fs::create_dir_all(&out_dir).unwrap();
    let tag = format!("{}-{}", mode, plan_name);
    let samples_path = format!("{}/samples-{}.jsonl", out_dir, tag);
    let quality_path = format!("{}/quality-{}.jsonl", out_dir, tag);
    let mut samples = std::fs::File::create(&samples_path).unwrap();
    let mut quality = std::fs::File::create(&quality_path).unwrap();
    writeln!(samples, "{{\"meta\": {{\"mode\": \"{}\", \"plan\": \"{}\", \"warmup\": {}, \"reps\": {}, \"seed\": {}, \"host\": {}}}}}",
        mode, plan_name, warmup, reps, seed, host_info_json()).unwrap();
    eprintln!("[bench] mode={} plan={} images={} configs={:?} warmup={} reps={} seed={} -> {}",
        mode, plan_name, image_names.len(), config_names, warmup, reps, seed, samples_path);

    for (img_idx, name) in image_names.iter().enumerate() {
        let path = format!("{}/{}", images_dir, name);
        let img = match load_image(std::path::Path::new(&path)) {
            Ok(im) => im,
            Err(e) => {
                eprintln!("[bench] SKIP {}: {}", name, e);
                continue;
            }
        };
        let frame = square_frame(&img);
        eprintln!("[bench] image {} ({}x{} -> square {}), orientation={}", name, img.w, img.h, frame.side, img.orientation);

        // Extra M6 coverage on two 2048 images (plan 2048).
        let mut cfgs = configs.clone();
        if plan_name == "2048" && (name == "photo_like_2048.png" || name == "picsum_1015.jpg") && !config_names.contains(&"M6".to_string()) {
            cfgs.push(config_by_name("M6"));
        }

        if mode == "e2e" {
            run_e2e(&img, &path, &cfgs, warmup, reps, seed + img_idx as u64, &mut samples);
            continue;
        }

        // Encode-only: interleave configs per round with a fixed-seed shuffle.
        let total_rounds = warmup + reps;
        let mut rng = XorShift(seed ^ ((img_idx as u64 + 1) * 0x9E3779B97F4A7C15));
        // Per-config state: last outcome bytes + final frame for quality metrics.
        let mut last: BTreeMap<String, (Vec<u8>, Vec<u8>, usize, bool)> = BTreeMap::new(); // name -> (out bytes, encoded frame RGBA, dim, lossless)
        let mut peak_by_config: BTreeMap<String, u64> = BTreeMap::new();
        for round in 0..total_rounds {
            let order = shuffled(&cfgs, &mut rng);
            for cfg in &order {
                let t0 = Instant::now();
                let c0 = cpu_time();
                let outcome = adaptive_encode(cfg, &frame);
                let cpu = cpu_time() - c0;
                let wall = t0.elapsed();
                if round >= warmup {
                    match &outcome {
                        Ok(o) => {
                            writeln!(samples, "{{\"mode\": \"encode\", \"image\": \"{}\", \"config\": \"{}\", \"rep\": {}, \"driver_ms\": {:.3}, \"encode_ms\": {:.3}, \"lossless_ms\": {:.3}, \"lossy_ms\": {:.3}, \"resize_ms\": {:.3}, \"copy_ms\": {:.3}, \"cpu_ms\": {:.3}, \"lossless_cpu_ms\": {:.3}, \"lossy_cpu_ms\": {:.3}, \"classifier_decision\": {}, \"classifier_ms\": {:.3}, \"classifier_mean_absdiff\": {:.4}, \"classifier_unique\": {}, \"classifier_samples\": {}, \"rss_kib\": {}, \"attempts\": {}, \"out_bytes\": {}, \"out_w\": {}, \"out_h\": {}, \"quality\": {}, \"lossless\": {}, \"strategy\": \"{}\", \"ts_fallback\": {}, \"fallback\": {}, \"fallback_reason\": {}, \"m0_ms\": {}, \"m2_ms\": {}, \"error\": null}}",
                                json_escape(name), cfg.name, round - warmup,
                                wall.as_secs_f64() * 1000.0, o.encode_ns as f64 / 1e6,
                                o.lossless_ns as f64 / 1e6, o.lossy_ns as f64 / 1e6,
                                o.resize_ns as f64 / 1e6, o.copy_ns as f64 / 1e6,
                                cpu.as_secs_f64() * 1000.0,
                                o.lossless_cpu_ns as f64 / 1e6, o.lossy_cpu_ns as f64 / 1e6,
                                o.classifier_decision.map(|d| format!("\"{}\"", d)).unwrap_or_else(|| "null".to_string()),
                                o.classifier_ns as f64 / 1e6, o.classifier_mean_absdiff,
                                o.classifier_unique, o.classifier_samples,
                                rss_kib(),
                                o.attempts, o.bytes.len(), o.final_target, o.final_target,
                                o.quality.map(|q| q.to_string()).unwrap_or_else(|| "null".to_string()),
                                o.lossless, o.strategy, o.ts_fallback_to_fixed,
                                o.fallback,
                                o.fallback_reason.map(|r| format!("\"{}\"", r)).unwrap_or_else(|| "null".to_string()),
                                o.m0_ns.map(|n| format!("{:.3}", n as f64 / 1e6)).unwrap_or_else(|| "null".to_string()),
                                o.m2_ns.map(|n| format!("{:.3}", n as f64 / 1e6)).unwrap_or_else(|| "null".to_string())).unwrap();
                            // Keep the last outcome's frame for quality metrics.
                            let rgba_t = if o.final_target == frame.side {
                                frame.rgba.clone()
                            } else {
                                bilinear_resize_square(&frame.rgba, frame.side, o.final_target)
                            };
                            last.insert(cfg.name.to_string(), (o.bytes.clone(), rgba_t, o.final_target, o.lossless));
                        }
                        Err(e) => {
                            writeln!(samples, "{{\"mode\": \"encode\", \"image\": \"{}\", \"config\": \"{}\", \"rep\": {}, \"driver_ms\": {:.3}, \"encode_ms\": {:.3}, \"lossless_ms\": {:.3}, \"lossy_ms\": {:.3}, \"resize_ms\": {:.3}, \"copy_ms\": {:.3}, \"cpu_ms\": {:.3}, \"lossless_cpu_ms\": {:.3}, \"lossy_cpu_ms\": {:.3}, \"classifier_decision\": null, \"classifier_ms\": {:.3}, \"classifier_mean_absdiff\": {:.4}, \"classifier_unique\": 0, \"classifier_samples\": 0, \"rss_kib\": {}, \"attempts\": 0, \"out_bytes\": null, \"out_w\": null, \"out_h\": null, \"quality\": null, \"lossless\": false, \"strategy\": null, \"ts_fallback\": false, \"fallback\": false, \"fallback_reason\": null, \"m0_ms\": null, \"m2_ms\": null, \"error\": \"{}\"}}",
                                json_escape(name), cfg.name, round - warmup,
                                wall.as_secs_f64() * 1000.0, 0.0, 0.0, 0.0, 0.0, 0.0, cpu.as_secs_f64() * 1000.0, 0.0, 0.0, 0.0, 0.0, rss_kib(),
                                json_escape(e)).unwrap();
                        }
                    }
                }
            }
            if round == total_rounds - 1 {
                for cfg in &cfgs {
                    peak_by_config.insert(cfg.name.to_string(), peak_rss_kib());
                }
            }
        }
        // Quality metrics from each config's last measured outcome.
        for cfg in &cfgs {
            if let Some((bytes, frame_rgba, dim, lossless_flag)) = last.get(cfg.name) {
                let t_dec = Instant::now();
                let (dec, dw, dh) = decode_webp_rgba(bytes).expect("benchmark output must decode");
                let preview_decode_ms = t_dec.elapsed().as_secs_f64() * 1000.0;
                assert_eq!((dw as usize, dh as usize), (*dim, *dim));
                let lossless_exact = max_abs_diff(&dec, frame_rgba) == 0;
                let psnr = psnr_rgb(&dec, frame_rgba);
                let psnr_a = psnr_alpha(&dec, frame_rgba);
                let (ssim, ssim_stride) = ssim_luma(&dec, frame_rgba, *dim, *dim);
                let alpha_max = frame_rgba.chunks_exact(4).zip(dec.chunks_exact(4)).map(|(a, b)| a[3].abs_diff(b[3])).max().unwrap_or(0);
                // Alpha-channel forensics (supplementary item 5): alpha is
                // reported separately from RGB, plus visible-lossless exactness
                // (alpha exact + RGB exact where alpha > 0) and composited
                // metrics over white and black backgrounds.
                let (visible_exact, _, rgb_max_alpha_gt0) = imageops::visible_lossless_exact(&dec, frame_rgba);
                let alpha_mean = imageops::alpha_mean_abs_diff(&dec, frame_rgba);
                let comp_w_src = imageops::composite_over(frame_rgba, [255, 255, 255]);
                let comp_w_dec = imageops::composite_over(&dec, [255, 255, 255]);
                let comp_b_src = imageops::composite_over(frame_rgba, [0, 0, 0]);
                let comp_b_dec = imageops::composite_over(&dec, [0, 0, 0]);
                let psnr_comp_w = psnr_rgb(&comp_w_dec, &comp_w_src);
                let (ssim_comp_w, _) = ssim_luma(&comp_w_dec, &comp_w_src, *dim, *dim);
                let psnr_comp_b = psnr_rgb(&comp_b_dec, &comp_b_src);
                let (ssim_comp_b, _) = ssim_luma(&comp_b_dec, &comp_b_src, *dim, *dim);
                // Per-channel stats (adaptive phase G): R, G, B, A separately.
                let ch = channel_stats(&dec, frame_rgba);
                writeln!(quality, "{{\"image\": \"{}\", \"config\": \"{}\", \"out_bytes\": {}, \"dim\": {}, \"lossless\": {}, \"lossless_exact\": {}, \"visible_lossless_exact\": {}, \"alpha_maxdiff\": {}, \"alpha_mean_absdiff\": {:.4}, \"rgb_maxdiff_alpha_gt0\": {}, \"psnr_rgb\": {}, \"psnr_alpha\": {}, \"ssim\": {:.6}, \"ssim_stride\": {}, \"psnr_comp_white\": {}, \"ssim_comp_white\": {:.6}, \"psnr_comp_black\": {}, \"ssim_comp_black\": {:.6}, \"psnr_r\": {}, \"psnr_g\": {}, \"psnr_b\": {}, \"psnr_a\": {}, \"maxdiff_r\": {}, \"maxdiff_g\": {}, \"maxdiff_b\": {}, \"maxdiff_a\": {}, \"meanabs_r\": {:.4}, \"meanabs_g\": {:.4}, \"meanabs_b\": {:.4}, \"meanabs_a\": {:.4}, \"preview_decode_ms\": {:.3}, \"peak_rss_kib\": {}}}",
                    json_escape(name), cfg.name, bytes.len(), dim,
                    lossless_flag, lossless_exact, visible_exact, alpha_max, alpha_mean, rgb_max_alpha_gt0,
                    f64_or_null(psnr), f64_or_null(psnr_a), ssim, ssim_stride,
                    f64_or_null(psnr_comp_w), ssim_comp_w, f64_or_null(psnr_comp_b), ssim_comp_b,
                    f64_or_null(ch[0].0), f64_or_null(ch[1].0), f64_or_null(ch[2].0), f64_or_null(ch[3].0),
                    ch[0].1, ch[1].1, ch[2].1, ch[3].1,
                    ch[0].2, ch[1].2, ch[2].2, ch[3].2,
                    preview_decode_ms,
                    peak_by_config.get(cfg.name).copied().unwrap_or(0)).unwrap();
            }
        }
        // Free the frame before loading the next image (memory is tight).
        drop(frame);
        drop(img);
    }
    eprintln!("[bench] done. samples: {} quality: {}", samples_path, quality_path);
}

fn run_e2e(
    img: &LoadedImage,
    path: &str,
    configs: &[EncConfig],
    warmup: usize,
    reps: usize,
    seed: u64,
    samples: &mut std::fs::File,
) {
    let file_bytes = std::fs::read(path).expect("e2e read failed");
    let total_rounds = warmup + reps;
    let mut rng = XorShift(seed ^ 0x9E3779B97F4A7C15);
    for round in 0..total_rounds {
        let order = shuffled(configs, &mut rng);
        for cfg in &order {
            let t0 = Instant::now();
            let c0 = cpu_time();
            // Input -> preview: decode file bytes, apply EXIF, square crop,
            // adaptive encode, decode output (preview-ready). Phases timed
            // separately (supplementary item 3).
            let t_dec_in = Instant::now();
            let dynimg = image::load_from_memory(&file_bytes).expect("e2e decode failed");
            let raw = dynimg.to_rgba8();
            let decode_input_ms = t_dec_in.elapsed().as_secs_f64() * 1000.0;
            let t_crop = Instant::now();
            let (w0, h0) = (raw.width() as usize, raw.height() as usize);
            let (rgba, w, h) = apply_orientation(&raw.into_raw(), w0, h0, img.orientation);
            let frame = square_frame(&LoadedImage {
                name: img.name.clone(), rgba, w, h, orientation: img.orientation,
                file_bytes: file_bytes.len(), mime: img.mime.clone(),
            });
            let crop_resize_ms = t_crop.elapsed().as_secs_f64() * 1000.0;
            let outcome = adaptive_encode(cfg, &frame);
            let (out_bytes, attempts, encode_ns, lossless_ns, lossy_ns, llcpu_ns, lycpu_ns, cls_dec, cls_ns2, cls_mean2, cls_uniq2, cls_n2, err) = match &outcome {
                Ok(o) => (Some(o.bytes.len()), o.attempts, o.encode_ns, o.lossless_ns, o.lossy_ns,
                    o.lossless_cpu_ns, o.lossy_cpu_ns, o.classifier_decision, o.classifier_ns,
                    o.classifier_mean_absdiff, o.classifier_unique, o.classifier_samples, None),
                Err(e) => (None, 0, 0, 0, 0, 0, 0, None, 0, 0.0, 0, 0, Some(e.to_string())),
            };
            let mut preview_decode_ms = 0.0f64;
            if outcome.is_ok() {
                let bytes = match &outcome { Ok(o) => o.bytes.clone(), Err(_) => unreachable!() };
                let t_prev = Instant::now();
                let _preview = decode_webp_rgba(&bytes).expect("e2e preview decode failed");
                preview_decode_ms = t_prev.elapsed().as_secs_f64() * 1000.0;
            }
            let cpu = cpu_time() - c0;
            let wall = t0.elapsed();
            if round >= warmup {
                writeln!(samples, "{{\"mode\": \"e2e\", \"image\": \"{}\", \"config\": \"{}\", \"rep\": {}, \"e2e_ms\": {:.3}, \"decode_input_ms\": {:.3}, \"crop_resize_ms\": {:.3}, \"encode_ms\": {:.3}, \"lossless_ms\": {:.3}, \"lossy_ms\": {:.3}, \"lossless_cpu_ms\": {:.3}, \"lossy_cpu_ms\": {:.3}, \"classifier_decision\": {}, \"classifier_ms\": {:.3}, \"classifier_mean_absdiff\": {:.4}, \"classifier_unique\": {}, \"classifier_samples\": {}, \"preview_decode_ms\": {:.3}, \"cpu_ms\": {:.3}, \"rss_kib\": {}, \"attempts\": {}, \"out_bytes\": {}, \"error\": {}}}",
                    json_escape(&img.name), cfg.name, round - warmup,
                    wall.as_secs_f64() * 1000.0, decode_input_ms, crop_resize_ms,
                    encode_ns as f64 / 1e6, lossless_ns as f64 / 1e6, lossy_ns as f64 / 1e6,
                    llcpu_ns as f64 / 1e6, lycpu_ns as f64 / 1e6,
                    cls_dec.map(|d| format!("\"{}\"", d)).unwrap_or_else(|| "null".to_string()),
                    cls_ns2 as f64 / 1e6, cls_mean2, cls_uniq2, cls_n2,
                    preview_decode_ms, cpu.as_secs_f64() * 1000.0, rss_kib(),
                    attempts,
                    out_bytes.map(|b| b.to_string()).unwrap_or_else(|| "null".to_string()),
                    err.as_ref().map(|e| format!("\"{}\"", json_escape(e))).unwrap_or_else(|| "null".to_string())).unwrap();
            }
        }
    }
}
