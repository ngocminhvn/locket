#!/usr/bin/env python3
"""Generate 720x720 versions of the representative photos for plan E (camera720).

Plan E (adaptive phase, follow-up #2): the real camera path targets 960x720
via ResolutionStrategy (CameraScreen.kt:1454-1458, FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
and center-crops to a square through a 1:1 ViewPort (CameraScreen.kt:295),
then imageProxyToBitmap (CameraScreen.kt:1420-1449) center-crops the square;
the nominal capture square is therefore 720x720. (Note: cameraSquare720 /
PHOTO_SIDE=720 at CameraScreen.kt:1452,1469-1480 is DEFINED but has NO callers
at HEAD 4377025, so the 720 cap is NOT applied by a second downscale; the
720 side comes from the capture resolution + ViewPort crop alone. Gallery
imports are full-resolution and go through the 4096 cap instead.)

These files are the same representative photos downscaled (Lanczos) from
their 2048x2048 sources to a 720x720 square, so the camera720 plan measures
BASE/M0/M0L/CLS at exactly the resolution the camera path produces.
Deterministic; SHA-256 recorded in images/MANIFEST.json after generation.
"""
import json
import hashlib
from pathlib import Path
from PIL import Image

HERE = Path(__file__).resolve().parent
IMG = HERE / "images"

# source (2048x2048) -> 720x720 target
SOURCES = {
    "photo_like_2048.png": "photo_like_720.png",
    "picsum_1011.jpg": "picsum_1011_720.png",
    "picsum_1015.jpg": "picsum_1015_720.png",
    "picsum_1016.jpg": "picsum_1016_720.png",
    "picsum_1018.jpg": "picsum_1018_720.png",
    "picsum_1025.jpg": "picsum_1025_720.png",
    "picsum_1029.jpg": "picsum_1029_720.png",
    "picsum_1035.jpg": "picsum_1035_720.png",
    "picsum_1043.jpg": "picsum_1043_720.png",
    "picsum_1074.jpg": "picsum_1074_720.png",
    "picsum_1080.jpg": "picsum_1080_720.png",
    "picsum_1084.jpg": "picsum_1084_720.png",
}


def sha256(p: Path) -> str:
    return hashlib.sha256(p.read_bytes()).hexdigest()


def main():
    manifest_path = IMG / "MANIFEST.json"
    manifest = json.loads(manifest_path.read_text()) if manifest_path.exists() else {}
    for src, dst in SOURCES.items():
        sp, dp = IMG / src, IMG / dst
        im = Image.open(sp).convert("RGB")
        # Sources are already square 2048x2048; center-crop is a no-op guard.
        side = min(im.width, im.height)
        left, top = (im.width - side) // 2, (im.height - side) // 2
        im = im.crop((left, top, left + side, top + side)).resize((720, 720), Image.LANCZOS)
        im.save(dp, format="PNG")
        manifest[dst] = {
            "source": src,
            "generator": "gen_camera720.py (Pillow LANCZOS downscale 2048->720, square)",
            "size": [720, 720],
            "bytes": dp.stat().st_size,
            "sha256": sha256(dp),
            "license": manifest.get(src, {}).get("license", "see source entry"),
        }
        print(f"{dst}: {dp.stat().st_size} B sha256={manifest[dst]['sha256'][:16]}...")
    manifest_path.write_text(json.dumps(manifest, indent=2, sort_keys=True) + "\n")
    print(f"manifest updated: {len(SOURCES)} entries added")


if __name__ == "__main__":
    main()
