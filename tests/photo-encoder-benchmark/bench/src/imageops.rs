//! Image preparation: minimal EXIF orientation parsing, orientation
//! application, center square crop, bilinear resize, RGBA -> BGRA swizzle.
//!
//! The baseline (MomentPhotoEncoding.kt) works on an already-decoded Bitmap;
//! orientation handling lives in the camera/gallery decode path, not in
//! encodeAdaptive. This module implements the orientation step explicitly so
//! the EXIF test images exercise it, and so the crop region is unambiguous.

/// Minimal JPEG EXIF orientation reader: scans JPEG markers for APP1/Exif,
/// parses the TIFF header (either endianness) and returns tag 0x0112 (1-8).
/// Returns None when no orientation tag is present.
pub fn jpeg_exif_orientation(bytes: &[u8]) -> Option<u8> {
    if bytes.len() < 4 || bytes[0] != 0xFF || bytes[1] != 0xD8 {
        return None;
    }
    let mut i = 2usize;
    while i + 4 <= bytes.len() {
        if bytes[i] != 0xFF {
            return None;
        }
        let marker = bytes[i + 1];
        if marker == 0xDA {
            break; // start of scan: no more headers
        }
        if marker == 0xD8 || marker == 0x01 || (0xD0..=0xD9).contains(&marker) {
            i += 2;
            continue;
        }
        let len = u16::from_be_bytes([bytes[i + 2], bytes[i + 3]]) as usize;
        if len < 2 || i + 2 + len > bytes.len() {
            return None;
        }
        if marker == 0xE1 && len > 8 && &bytes[i + 4..i + 10] == b"Exif\0\0" {
            return parse_tiff_orientation(&bytes[i + 10..i + 2 + len]);
        }
        i += 2 + len;
    }
    None
}

fn parse_tiff_orientation(tiff: &[u8]) -> Option<u8> {
    if tiff.len() < 8 {
        return None;
    }
    let le = match &tiff[0..2] {
        b"II" => true,
        b"MM" => false,
        _ => return None,
    };
    let rd16 = |o: usize| -> Option<u16> {
        let b = tiff.get(o..o + 2)?;
        Some(if le { u16::from_le_bytes([b[0], b[1]]) } else { u16::from_be_bytes([b[0], b[1]]) })
    };
    let rd32 = |o: usize| -> Option<u32> {
        let b = tiff.get(o..o + 4)?;
        Some(if le { u32::from_le_bytes([b[0], b[1], b[2], b[3]]) } else { u32::from_be_bytes([b[0], b[1], b[2], b[3]]) })
    };
    if rd16(2)? != 42 {
        return None;
    }
    let ifd0 = rd32(4)? as usize;
    let entries = rd16(ifd0)? as usize;
    for e in 0..entries {
        let o = ifd0 + 2 + e * 12;
        if rd16(o)? == 0x0112 {
            // SHORT (type 3), count 1: value stored in the first 2 bytes of
            // the 4-byte value field.
            if rd16(o + 2)? == 3 && rd32(o + 4)? == 1 {
                return rd16(o + 8).map(|v| v as u8);
            }
            return None;
        }
    }
    None
}

/// Apply an EXIF orientation (1-8) to RGBA pixels, returning new pixels + dims.
/// 1 = identity, 2 = flip horizontal, 3 = rotate 180, 4 = flip vertical,
/// 5 = transpose, 6 = rotate 90 CW, 7 = transverse, 8 = rotate 90 CCW.
pub fn apply_orientation(rgba: &[u8], w: usize, h: usize, orientation: u8) -> (Vec<u8>, usize, usize) {
    if orientation <= 1 {
        return (rgba.to_vec(), w, h);
    }
    let (nw, nh) = match orientation {
        5 | 6 | 7 | 8 => (h, w),
        _ => (w, h),
    };
    let mut out = vec![0u8; nw * nh * 4];
    for y in 0..h {
        for x in 0..w {
            let (dx, dy) = match orientation {
                2 => (w - 1 - x, y),
                3 => (w - 1 - x, h - 1 - y),
                4 => (x, h - 1 - y),
                5 => (y, x),
                6 => (h - 1 - y, x),
                7 => (h - 1 - y, w - 1 - x),
                8 => (y, w - 1 - x),
                _ => (x, y),
            };
            let s = (y * w + x) * 4;
            let d = (dy * nw + dx) * 4;
            out[d..d + 4].copy_from_slice(&rgba[s..s + 4]);
        }
    }
    (out, nw, nh)
}

/// Center square crop (the baseline's square frame: offset (w-side)/2, (h-side)/2).
pub fn center_square_crop(rgba: &[u8], w: usize, h: usize) -> (Vec<u8>, usize) {
    let side = w.min(h);
    let ox = (w - side) / 2;
    let oy = (h - side) / 2;
    let mut out = vec![0u8; side * side * 4];
    for y in 0..side {
        let s = ((oy + y) * w + ox) * 4;
        let d = y * side * 4;
        out[d..d + side * 4].copy_from_slice(&rgba[s..s + side * 4]);
    }
    (out, side)
}

/// Bilinear resize of square RGBA to `dst` x `dst`. (Android's
/// Bitmap.createBitmap(..., Matrix, filter=true) also uses bilinear sampling;
/// this is the Linux equivalent, labelled as such in the report.)
pub fn bilinear_resize_square(rgba: &[u8], src: usize, dst: usize) -> Vec<u8> {
    if src == dst {
        return rgba.to_vec();
    }
    let mut out = vec![0u8; dst * dst * 4];
    let scale = src as f32 / dst as f32;
    for y in 0..dst {
        let sy = (y as f32 + 0.5) * scale - 0.5;
        let y0 = sy.floor().max(0.0) as usize;
        let y1 = (y0 + 1).min(src - 1);
        let fy = (sy - y0 as f32).clamp(0.0, 1.0);
        for x in 0..dst {
            let sx = (x as f32 + 0.5) * scale - 0.5;
            let x0 = sx.floor().max(0.0) as usize;
            let x1 = (x0 + 1).min(src - 1);
            let fx = (sx - x0 as f32).clamp(0.0, 1.0);
            let d = (y * dst + x) * 4;
            for c in 0..4 {
                let p00 = rgba[(y0 * src + x0) * 4 + c] as f32;
                let p10 = rgba[(y0 * src + x1) * 4 + c] as f32;
                let p01 = rgba[(y1 * src + x0) * 4 + c] as f32;
                let p11 = rgba[(y1 * src + x1) * 4 + c] as f32;
                let v = (p00 * (1.0 - fx) + p10 * fx) * (1.0 - fy)
                    + (p01 * (1.0 - fx) + p11 * fx) * fy;
                out[d + c] = v.round().clamp(0.0, 255.0) as u8;
            }
        }
    }
    out
}

/// RGBA bytes -> BGRA bytes (libwebp `argb` uint32 0xAARRGGBB on little-endian).
/// Mirrors what Android JNI would receive from an ARGB_8888 Bitmap's pixels.
pub fn rgba_to_bgra(rgba: &[u8]) -> Vec<u8> {
    let mut out = rgba.to_vec();
    for px in out.chunks_exact_mut(4) {
        px.swap(0, 2);
    }
    out
}

/// Max absolute per-channel difference between two RGBA frames (same dims).
/// Used to verify lossless pixel equality including the alpha channel.
pub fn max_abs_diff(a: &[u8], b: &[u8]) -> u8 {
    a.iter().zip(b.iter()).map(|(x, y)| x.abs_diff(*y)).max().unwrap_or(0)
}

/// Visible-lossless check for a decoded lossless output vs the source frame.
/// Returns (visible_exact, alpha_maxdiff, rgb_maxdiff_where_alpha_gt0).
/// Visible-exact means: alpha identical everywhere AND RGB identical wherever
/// the source alpha > 0. RGB under fully transparent pixels is invisible
/// after compositing; libwebp lossless with exact=0 is explicitly allowed to
/// rewrite it, so it must not count as visible loss.
pub fn visible_lossless_exact(dec: &[u8], src: &[u8]) -> (bool, u8, u8) {
    assert_eq!(dec.len(), src.len());
    let mut alpha_max = 0u8;
    let mut rgb_max = 0u8;
    for (d, s) in dec.chunks_exact(4).zip(src.chunks_exact(4)) {
        alpha_max = alpha_max.max(d[3].abs_diff(s[3]));
        if s[3] > 0 {
            for c in 0..3 {
                rgb_max = rgb_max.max(d[c].abs_diff(s[c]));
            }
        }
    }
    (alpha_max == 0 && rgb_max == 0, alpha_max, rgb_max)
}

/// Mean absolute alpha difference (0.0 when the alpha channel is exact).
pub fn alpha_mean_abs_diff(dec: &[u8], src: &[u8]) -> f64 {
    assert_eq!(dec.len(), src.len());
    let n = (dec.len() / 4) as f64;
    let mut sum = 0u64;
    for (d, s) in dec.chunks_exact(4).zip(src.chunks_exact(4)) {
        sum += d[3].abs_diff(s[3]) as u64;
    }
    sum as f64 / n
}

/// Composite non-premultiplied RGBA over a solid background ("over").
/// Returns RGBA with alpha 255 (ready for PSNR/SSIM on RGB).
pub fn composite_over(rgba: &[u8], bg: [u8; 3]) -> Vec<u8> {
    let mut out = vec![0u8; rgba.len()];
    for (d, s) in out.chunks_exact_mut(4).zip(rgba.chunks_exact(4)) {
        let a = s[3] as f32 / 255.0;
        for c in 0..3 {
            d[c] = (s[c] as f32 * a + bg[c] as f32 * (1.0 - a)).round().clamp(0.0, 255.0) as u8;
        }
        d[3] = 255;
    }
    out
}
