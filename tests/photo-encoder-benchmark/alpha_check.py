#!/usr/bin/env python3
"""Alpha cross-check (supplementary item 5).

Question: alpha_1080 M0 (lossless method 0) shows SSIM 0.946 / PSNR 23.1 dB
vs BASE (lossless preset 6) SSIM 0.9968 / PSNR 32.6 dB, while both claim
lossless and alpha_maxdiff == 0 in the bench. Is it real alpha loss,
premultiplication, or a metrics artefact?

Method: encode the same alpha_1080.png losslessly with the SAME system
libwebp (via Pillow) at method 0 and method 4, decode, and compare:
  - alpha channel exactness (max/mean abs diff)
  - RGB diff restricted to pixels with alpha == 0 vs alpha > 0
  - RGB diff restricted to pixels with alpha == 255 vs partial alpha
  - composited (over white / over black) PSNR/SSIM vs the source
If RGB differs ONLY where alpha == 0 (fully transparent), the stored RGB
there is invisible after compositing and the low raw-RGB SSIM is a metrics
artefact, not visible loss. (libwebp lossless with exact=0 is explicitly
allowed to rewrite RGB under fully transparent pixels.)
"""
import sys

import numpy as np
from PIL import Image

SRC = sys.argv[1] if len(sys.argv) > 1 else "images/alpha_1080.png"


def stats(a, b, mask):
    if mask.sum() == 0:
        return None
    d = np.abs(a[mask].astype(np.int16) - b[mask].astype(np.int16))
    return {"n": int(mask.sum()), "max": int(d.max()), "mean": float(d.mean())}


def psnr(a, b):
    mse = float(np.mean((a.astype(np.float64) - b.astype(np.float64)) ** 2))
    if mse == 0:
        return float("inf")
    return 10 * np.log10(255.0 * 255.0 / mse)


def composite(rgba, bg):
    a = rgba[:, :, 3:4].astype(np.float64) / 255.0
    return (rgba[:, :, :3].astype(np.float64) * a + np.array(bg) * (1 - a)).astype(np.uint8)


def main():
    src = np.asarray(Image.open(SRC).convert("RGBA"))
    print(f"source {SRC}: {src.shape[1]}x{src.shape[0]} "
          f"alpha==0: {(src[:, :, 3] == 0).sum()} px, "
          f"0<alpha<255: {((src[:, :, 3] > 0) & (src[:, :, 3] < 255)).sum()} px, "
          f"alpha==255: {(src[:, :, 3] == 255).sum()} px")
    for method in (0, 4, 6):
        im = Image.fromarray(src)
        im.save("/tmp/alpha_check.webp", format="WEBP", lossless=True, method=method)
        dec = np.asarray(Image.open("/tmp/alpha_check.webp").convert("RGBA"))
        print(f"--- Pillow lossless method={method} ---")
        print(f"  alpha: maxdiff={np.abs(dec[:, :, 3].astype(int) - src[:, :, 3].astype(int)).max()} "
              f"meanabs={np.abs(dec[:, :, 3].astype(int) - src[:, :, 3].astype(int)).mean():.4f}")
        for name, mask in [
            ("alpha==0", src[:, :, 3] == 0),
            ("0<alpha<255", (src[:, :, 3] > 0) & (src[:, :, 3] < 255)),
            ("alpha==255", src[:, :, 3] == 255),
        ]:
            m3 = np.repeat(mask[:, :, None], 3, axis=2)
            print(f"  RGB where {name:12s}: {stats(src[:, :, :3], dec[:, :, :3], m3)}")
        for bg_name, bg in [("white", (255, 255, 255)), ("black", (0, 0, 0))]:
            print(f"  composited over {bg_name}: PSNR={psnr(composite(src, bg), composite(dec, bg)):.2f} dB")


if __name__ == "__main__":
    main()
