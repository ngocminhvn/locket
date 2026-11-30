#!/usr/bin/env python3
"""Generate deterministic synthetic test images for the Rust photo-encoder benchmark.

All synthetic images are generated from fixed seeds (no randomness across runs).
Realistic images are downloaded separately (Picsum/Unsplash-licensed photos, see
images/MANIFEST.json for source URL + SHA-256). No personal images are used.

Usage: python3 gen_images.py [out_dir]
Writes PNG/JPEG inputs + images/MANIFEST.json entries for generated files.
"""
import hashlib
import json
import os
import sys

import numpy as np
from PIL import Image, ImageDraw, ImageFilter
from PIL.ExifTags import TAGS

OUT = sys.argv[1] if len(sys.argv) > 1 else os.path.join(os.path.dirname(__file__), "images")
os.makedirs(OUT, exist_ok=True)

MANIFEST_PATH = os.path.join(OUT, "MANIFEST.json")
manifest = {}
if os.path.exists(MANIFEST_PATH):
    with open(MANIFEST_PATH) as f:
        manifest = json.load(f)


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def record(path, kind, seed, note):
    rel = os.path.basename(path)
    manifest[rel] = {
        "kind": kind,
        "seed": seed,
        "note": note,
        "bytes": os.path.getsize(path),
        "sha256": sha256(path),
        "dimensions": Image.open(path).size,
    }
    print(f"wrote {rel} {os.path.getsize(path)} bytes sha256={manifest[rel]['sha256'][:16]}...")


def save_png(arr, name, kind, seed, note):
    img = Image.fromarray(arr)
    p = os.path.join(OUT, name)
    img.save(p, format="PNG")
    record(p, kind, seed, note)
    return p


def flat(size, color=(200, 30, 40)):
    arr = np.zeros((size, size, 3), dtype=np.uint8)
    arr[:, :] = color
    return arr


def gradient(size):
    x = np.linspace(0, 255, size, dtype=np.float32)
    y = np.linspace(0, 255, size, dtype=np.float32)
    xx, yy = np.meshgrid(x, y)
    r = xx.astype(np.uint8)
    g = yy.astype(np.uint8)
    b = ((xx + yy) / 2).astype(np.uint8)
    return np.stack([r, g, b], axis=2)


def checker(size, cell=8):
    idx = (np.arange(size) // cell)
    xx, yy = np.meshgrid(idx, idx)
    m = ((xx + yy) % 2 == 0)
    arr = np.zeros((size, size, 3), dtype=np.uint8)
    arr[m] = (255, 255, 255)
    arr[~m] = (0, 0, 0)
    return arr


def noise(size, seed):
    rng = np.random.default_rng(seed)
    return rng.integers(0, 256, size=(size, size, 3), dtype=np.uint8)


def alpha(size, seed):
    rng = np.random.default_rng(seed)
    rgb = gradient(size).astype(np.uint8)
    # alpha: left half opaque, right half linear fade to transparent, plus a
    # fully transparent circle and an opaque red square on top.
    a = np.zeros((size, size), dtype=np.uint8)
    a[:, : size // 2] = 255
    fade = np.linspace(255, 0, size - size // 2).astype(np.uint8)
    a[:, size // 2:] = np.tile(fade, (size, 1))
    yy, xx = np.mgrid[0:size, 0:size]
    circle = (xx - size // 4) ** 2 + (yy - size // 4) ** 2 < (size // 8) ** 2
    a[circle] = 0
    arr = np.dstack([rgb, a])
    arr[size // 2:size // 2 + size // 8, size // 2:size // 2 + size // 8] = (255, 0, 0, 255)
    return arr


def photo_like(size, seed):
    """Procedural photo-like image: smooth sky/ground gradients, blurred
    blobs (sun, hills, trees), fine sensor noise. Not a real photo; used as a
    realistic-ish synthetic case alongside the downloaded photos."""
    rng = np.random.default_rng(seed)
    y = np.linspace(0, 1, size)
    x = np.linspace(0, 1, size)
    xx, yy = np.meshgrid(x, y)
    sky = np.stack([(120 + 100 * (1 - yy)), (170 + 60 * (1 - yy)), (220 - 40 * yy)], axis=2)
    ground = np.stack([(60 + 40 * yy), (110 + 40 * yy), (50 + 30 * yy)], axis=2)
    img = np.where((yy < 0.55)[..., None], sky, ground)
    im = Image.fromarray(np.clip(img, 0, 255).astype(np.uint8))
    d = ImageDraw.Draw(im, "RGBA")
    d.ellipse([size * 0.68, size * 0.08, size * 0.82, size * 0.22], fill=(255, 240, 180, 255))
    for cx, cy, r, col in [
        (0.25, 0.62, 0.30, (34, 90, 40, 255)),
        (0.60, 0.70, 0.34, (28, 78, 34, 255)),
        (0.85, 0.66, 0.22, (44, 100, 48, 255)),
    ]:
        d.ellipse([size * (cx - r), size * (cy - r * 0.5), size * (cx + r), size * (cy + r * 0.5)], fill=col)
    im = im.filter(ImageFilter.GaussianBlur(radius=max(2, size // 512)))
    arr = np.asarray(im).astype(np.int16)
    arr += rng.integers(-6, 7, size=arr.shape)
    return np.clip(arr, 0, 255).astype(np.uint8)


def main():
    # --- square synthetic sweep (sizes required by the spec) ---
    for size in (720, 1080, 1440, 2048, 2160, 4096):
        save_png(gradient(size), f"gradient_{size}.png", "synthetic/gradient", 0,
                 f"linear RGB gradient {size}x{size}")
    for size in (720, 1080, 1440, 2048, 2160, 4096):
        save_png(noise(size, 42), f"noise_{size}.png", "synthetic/noise", 42,
                 f"uniform random RGB noise seed=42 {size}x{size}")

    save_png(flat(1080), "flat_1080.png", "synthetic/flat", 0, "solid color 1080x1080")
    save_png(checker(1080), "checker_1080.png", "synthetic/checkerboard", 0,
             "8px black/white checkerboard 1080x1080")
    save_png(alpha(1080, 7), "alpha_1080.png", "synthetic/alpha", 7,
             "RGBA gradient alpha + transparent circle + opaque square 1080x1080")
    save_png(photo_like(1080, 1234), "photo_like_1080.png", "synthetic/photo-like", 1234,
             "procedural photo-like scene 1080x1080")
    save_png(photo_like(2048, 1234), "photo_like_2048.png", "synthetic/photo-like", 1234,
             "procedural photo-like scene 2048x2048")

    # --- non-square inputs (crop path) ---
    rng = np.random.default_rng(99)
    land = np.clip(photo_like(1200, 99).astype(np.int16) + rng.integers(-4, 5, size=(1200, 1200, 3)), 0, 255).astype(np.uint8)
    # 1600x1200 landscape: tile the 1200 square + mirrored strip
    strip = land[:, :400][:, ::-1]
    land_img = np.concatenate([land, strip], axis=1)
    save_png(land_img, "landscape_1600x1200.png", "synthetic/photo-like", 99,
             "1600x1200 landscape (center square crop expected)")
    port = np.concatenate([land, land[:400][::-1]], axis=0)  # 1200x1600 portrait
    save_png(port, "portrait_1200x1600.png", "synthetic/photo-like", 99,
             "1200x1600 portrait (center square crop expected)")

    # --- EXIF orientation / mirror inputs ---
    # Asymmetric marker image: red square top-left, blue square bottom-right,
    # so a wrong orientation is detectable from decoded pixels.
    base = np.full((1200, 1600, 3), 128, dtype=np.uint8)
    base[0:200, 0:200] = (255, 0, 0)
    base[1000:1200, 1400:1600] = (0, 0, 255)
    base[550:650, 750:850] = (0, 255, 0)
    im = Image.fromarray(base)
    exif = Image.Exif()
    exif[274] = 6  # Orientation: rotate 90 CW (stored 1600x1200, display 1200x1600)
    p = os.path.join(OUT, "exif_rot90.jpg")
    im.save(p, format="JPEG", quality=92, exif=exif)
    record(p, "exif/orientation-6", 0, "stored 1600x1200, EXIF orientation 6 (rotate 90 CW)")
    exif2 = Image.Exif()
    exif2[274] = 2  # mirrored horizontally
    p = os.path.join(OUT, "exif_mirror.jpg")
    im.save(p, format="JPEG", quality=92, exif=exif2)
    record(p, "exif/orientation-2", 0, "stored 1600x1200, EXIF orientation 2 (flip horizontal)")

    # --- passthrough eligibility fixtures ---
    # Small JPEG well under 1 MiB (eligible) and a noisy JPEG over 1 MiB (not eligible).
    small = Image.fromarray(photo_like(1080, 5))
    p = os.path.join(OUT, "passthrough_small.jpg")
    small.save(p, format="JPEG", quality=85)
    record(p, "passthrough/small", 5, "JPEG < 1,048,576 B, must be eligible for byte passthrough")
    big = Image.fromarray(noise(2048, 42))
    p = os.path.join(OUT, "passthrough_big.jpg")
    big.save(p, format="JPEG", quality=95)
    record(p, "passthrough/big", 42, "noisy JPEG, expected >= 1,048,576 B, must NOT passthrough")

    with open(MANIFEST_PATH, "w") as f:
        json.dump(manifest, f, indent=2, sort_keys=True)
    print(f"manifest: {MANIFEST_PATH} ({len(manifest)} entries)")


if __name__ == "__main__":
    main()
