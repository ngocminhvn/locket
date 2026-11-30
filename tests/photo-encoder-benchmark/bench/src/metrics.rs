//! Quality metrics: PSNR (RGB) and SSIM (luma), computed between the decoded
//! encoder output and the exact frame that was encoded (same dimensions).
//!
//! SSIM follows the standard definition: 11x11 Gaussian window (sigma 1.5),
//! C1 = (0.01*255)^2, C2 = (0.03*255)^2, mean over sampled windows.
//! Window stride is 1 for frames <= 1080px, 2 for 1440/2048px, 4 for
//! 2160/4096px (documented in the report; PSNR is always full-frame).

fn luma(rgba: &[u8]) -> Vec<f32> {
    rgba.chunks_exact(4)
        .map(|p| 0.299 * p[0] as f32 + 0.587 * p[1] as f32 + 0.114 * p[2] as f32)
        .collect()
}

fn gaussian_kernel() -> [f32; 11] {
    let sigma = 1.5f32;
    let mut k = [0f32; 11];
    let mut sum = 0.0;
    for i in 0..11 {
        let d = i as f32 - 5.0;
        k[i] = (-d * d / (2.0 * sigma * sigma)).exp();
        sum += k[i];
    }
    for v in k.iter_mut() {
        *v /= sum;
    }
    k
}

pub fn psnr_rgb(a: &[u8], b: &[u8]) -> f64 {
    assert_eq!(a.len(), b.len());
    let n = (a.len() / 4 * 3) as f64;
    let mut se = 0f64;
    for (x, y) in a.chunks_exact(4).zip(b.chunks_exact(4)) {
        for c in 0..3 {
            let d = x[c] as f64 - y[c] as f64;
            se += d * d;
        }
    }
    let mse = se / n;
    if mse == 0.0 {
        return f64::INFINITY;
    }
    10.0 * (255.0 * 255.0 / mse).log10()
}

/// Alpha-channel PSNR (for images with transparency).
pub fn psnr_alpha(a: &[u8], b: &[u8]) -> f64 {
    assert_eq!(a.len(), b.len());
    let n = (a.len() / 4) as f64;
    let mut se = 0f64;
    for (x, y) in a.chunks_exact(4).zip(b.chunks_exact(4)) {
        let d = x[3] as f64 - y[3] as f64;
        se += d * d;
    }
    let mse = se / n;
    if mse == 0.0 {
        return f64::INFINITY;
    }
    10.0 * (255.0 * 255.0 / mse).log10()
}

pub fn ssim_luma(a: &[u8], b: &[u8], w: usize, h: usize) -> (f64, usize) {
    let la = luma(a);
    let lb = luma(b);
    let k = gaussian_kernel();
    let stride = if w.max(h) <= 1080 { 1 } else if w.max(h) <= 2048 { 2 } else { 4 };
    let c1 = 6.5025f64;
    let c2 = 58.5225f64;
    let mut sum = 0f64;
    let mut count = 0usize;
    // Window centers from 5..dim-5 with the given stride.
    let mut cy = 5usize;
    while cy + 5 < h {
        let mut cx = 5usize;
        while cx + 5 < w {
            let mut ma = 0f64;
            let mut mb = 0f64;
            let mut va = 0f64;
            let mut vb = 0f64;
            let mut cov = 0f64;
            for wy in 0..11 {
                for wx in 0..11 {
                    let weight = (k[wy] * k[wx]) as f64;
                    let pa = la[(cy + wy - 5) * w + (cx + wx - 5)] as f64;
                    let pb = lb[(cy + wy - 5) * w + (cx + wx - 5)] as f64;
                    ma += weight * pa;
                    mb += weight * pb;
                }
            }
            for wy in 0..11 {
                for wx in 0..11 {
                    let weight = (k[wy] * k[wx]) as f64;
                    let pa = la[(cy + wy - 5) * w + (cx + wx - 5)] as f64 - ma;
                    let pb = lb[(cy + wy - 5) * w + (cx + wx - 5)] as f64 - mb;
                    va += weight * pa * pa;
                    vb += weight * pb * pb;
                    cov += weight * pa * pb;
                }
            }
            let num = (2.0 * ma * mb + c1) * (2.0 * cov + c2);
            let den = (ma * ma + mb * mb + c1) * (va + vb + c2);
            sum += num / den;
            count += 1;
            cx += stride;
        }
        cy += stride;
    }
    (if count == 0 { 1.0 } else { sum / count as f64 }, stride)
}

/// Per-channel stats (adaptive phase G): for each of R, G, B, A returns
/// (PSNR, max abs diff, mean abs diff). PSNR is INFINITY when a channel is
/// bit-identical (callers map it to JSON null via `f64_or_null`).
pub fn channel_stats(a: &[u8], b: &[u8]) -> [(f64, u8, f64); 4] {
    assert_eq!(a.len(), b.len());
    let n = (a.len() / 4) as f64;
    let mut se = [0f64; 4];
    let mut maxd = [0u8; 4];
    let mut sum = [0f64; 4];
    for (x, y) in a.chunks_exact(4).zip(b.chunks_exact(4)) {
        for c in 0..4 {
            let d = (x[c] as i32 - y[c] as i32).unsigned_abs();
            se[c] += (d as f64) * (d as f64);
            if d > maxd[c] {
                maxd[c] = d;
            }
            sum[c] += d as f64;
        }
    }
    let mut out = [(0.0f64, 0u8, 0.0f64); 4];
    for c in 0..4 {
        let mse = se[c] / n;
        let psnr = if mse == 0.0 { f64::INFINITY } else { 10.0 * (255.0 * 255.0 / mse).log10() };
        out[c] = (psnr, maxd[c], sum[c] / n);
    }
    out
}
