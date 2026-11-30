#!/usr/bin/env python3
"""Aggregate benchmark JSONL samples into per-image/config statistics and
BASE-relative comparisons. Reads results/samples-*.jsonl + quality-*.jsonl,
writes results/aggregate.csv and results/summary.json (both regenerated from
raw data; the report quotes these numbers).

Speedup formula (per spec): speedup = 1 - Rust_time / Android_time.
On Linux-only runs there is NO Android time, so this script reports
CONFIG-vs-CONFIG deltas only (1 - cfg_p50 / BASE_p50) and never calls them
Android speedups.
"""
import csv
import glob
import json
import math
import os
import statistics
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
RES = os.path.join(HERE, "results")


def pctl(sorted_vals, q):
    if not sorted_vals:
        return None
    if len(sorted_vals) == 1:
        return sorted_vals[0]
    # Nearest-rank.
    idx = math.ceil(q / 100.0 * len(sorted_vals)) - 1
    return sorted_vals[max(0, min(idx, len(sorted_vals) - 1))]


def stats(vals):
    vals = sorted(vals)
    return {
        "n": len(vals),
        "mean": round(statistics.fmean(vals), 3),
        "p50": round(statistics.median(vals), 3),
        "p95": round(pctl(vals, 95), 3),
        "p99": round(pctl(vals, 99), 3),
        "min": round(vals[0], 3),
        "max": round(vals[-1], 3),
    }


def load_samples():
    rows = []
    for path in sorted(glob.glob(os.path.join(RES, "samples-*.jsonl"))):
        with open(path) as f:
            for line in f:
                line = line.strip()
                if not line:
                    continue
                r = json.loads(line)
                if "meta" in r:
                    continue
                rows.append(r)
    return rows


def load_quality():
    rows = []
    for path in sorted(glob.glob(os.path.join(RES, "quality-*.jsonl"))):
        with open(path) as f:
            for line in f:
                line = line.strip()
                if line:
                    rows.append(json.loads(line))
    return rows


def main():
    samples = load_samples()
    quality = load_quality()
    qmap = {(q["image"], q["config"]): q for q in quality}

    # Group encode-mode samples by (image, config).
    groups = {}
    for r in samples:
        if r.get("mode") != "encode":
            continue
        groups.setdefault((r["image"], r["config"]), []).append(r)

    agg_rows = []
    for (image, config), rs in sorted(groups.items()):
        rs_ok = [r for r in rs if r.get("error") is None]
        driver = stats([r["driver_ms"] for r in rs_ok])
        enc = stats([r["encode_ms"] for r in rs_ok])
        cpu = stats([r["cpu_ms"] for r in rs_ok])
        def sp50(key):
            vs = [r[key] for r in rs_ok if isinstance(r.get(key), (int, float))]
            return round(statistics.median(vs), 3) if vs else None
        def smean(key):
            vs = [r[key] for r in rs_ok if isinstance(r.get(key), (int, float))]
            return round(statistics.fmean(vs), 3) if vs else None
        fb = [r for r in rs_ok if r.get("fallback")]
        fb_reasons = sorted(set(r.get("fallback_reason") for r in fb if r.get("fallback_reason")))
        attempts = sorted(set(r["attempts"] for r in rs_ok))
        out_bytes = sorted(set(r["out_bytes"] for r in rs_ok))
        dims = sorted(set((r["out_w"], r["out_h"]) for r in rs_ok))
        quals = sorted(set(r["quality"] for r in rs_ok if r.get("quality") is not None))
        lossless = sorted(set(r["lossless"] for r in rs_ok))
        strategies = sorted(set(r["strategy"] for r in rs_ok if r.get("strategy")))
        q = qmap.get((image, config), {})
        agg_rows.append({
            "image": image, "config": config,
            "n": driver["n"], "failures": len(rs) - len(rs_ok),
            "driver_mean_ms": driver["mean"], "driver_p50_ms": driver["p50"], "driver_p95_ms": driver["p95"],
            "driver_p99_ms": driver["p99"],
            "driver_min_ms": driver["min"], "driver_max_ms": driver["max"],
            "encode_mean_ms": enc["mean"], "encode_p50_ms": enc["p50"], "encode_p95_ms": enc["p95"],
            "encode_p99_ms": enc["p99"],
            "cpu_mean_ms": cpu["mean"], "cpu_p50_ms": cpu["p50"], "cpu_p95_ms": cpu["p95"], "cpu_p99_ms": cpu["p99"],
            "lossless_p50_ms": sp50("lossless_ms"), "lossy_p50_ms": sp50("lossy_ms"),
            "lossless_cpu_p50_ms": sp50("lossless_cpu_ms"), "lossy_cpu_p50_ms": sp50("lossy_cpu_ms"),
            "classifier_decision": ";".join(sorted(set(str(r.get("classifier_decision")) for r in rs_ok if r.get("classifier_decision")))) or None,
            "classifier_ms_p50": sp50("classifier_ms"),
            "classifier_mean_absdiff": round(statistics.fmean([r["classifier_mean_absdiff"] for r in rs_ok if isinstance(r.get("classifier_mean_absdiff"), (int, float))]), 4) if any(isinstance(r.get("classifier_mean_absdiff"), (int, float)) for r in rs_ok) else None,
            "classifier_unique": sorted(set(r["classifier_unique"] for r in rs_ok if isinstance(r.get("classifier_unique"), int))),
            "classifier_samples": sorted(set(r["classifier_samples"] for r in rs_ok if isinstance(r.get("classifier_samples"), int))),
            "resize_p50_ms": sp50("resize_ms"), "copy_p50_ms": sp50("copy_ms"),
            "rss_p50_kib": sp50("rss_kib"), "rss_mean_kib": smean("rss_kib"),
            "fallback_n": len(fb), "fallback_rate": round(len(fb) / len(rs_ok), 4) if rs_ok else None,
            "fallback_reasons": ";".join(fb_reasons),
            "attempts": ",".join(map(str, attempts)),
            "out_bytes": ",".join(map(str, out_bytes)),
            "dims": ";".join(f"{w}x{h}" for w, h in dims),
            "quality": ",".join(map(str, quals)) if quals else ("lossless" if lossless == [True] else ""),
            "lossless": ",".join(map(str, lossless)),
            "strategy": ";".join(strategies),
            "psnr_rgb": q.get("psnr_rgb"), "psnr_alpha": q.get("psnr_alpha"),
            "ssim": q.get("ssim"), "lossless_exact": q.get("lossless_exact"),
            "visible_lossless_exact": q.get("visible_lossless_exact"),
            "alpha_maxdiff": q.get("alpha_maxdiff"), "alpha_mean_absdiff": q.get("alpha_mean_absdiff"),
            "rgb_maxdiff_alpha_gt0": q.get("rgb_maxdiff_alpha_gt0"),
            "psnr_comp_white": q.get("psnr_comp_white"), "ssim_comp_white": q.get("ssim_comp_white"),
            "psnr_comp_black": q.get("psnr_comp_black"), "ssim_comp_black": q.get("ssim_comp_black"),
            "psnr_r": q.get("psnr_r"), "psnr_g": q.get("psnr_g"), "psnr_b": q.get("psnr_b"), "psnr_a": q.get("psnr_a"),
            "maxdiff_r": q.get("maxdiff_r"), "maxdiff_g": q.get("maxdiff_g"),
            "maxdiff_b": q.get("maxdiff_b"), "maxdiff_a": q.get("maxdiff_a"),
            "meanabs_r": q.get("meanabs_r"), "meanabs_g": q.get("meanabs_g"),
            "meanabs_b": q.get("meanabs_b"), "meanabs_a": q.get("meanabs_a"),
            "preview_decode_ms": q.get("preview_decode_ms"),
            "peak_rss_kib": q.get("peak_rss_kib"),
        })

    # BASE-relative deltas per image (config-vs-config only; NOT vs Android).
    base = {(r["image"]): r for r in agg_rows if r["config"] == "BASE"}
    for r in agg_rows:
        b = base.get(r["image"])
        if b is None or r["config"] == "BASE":
            r["driver_p50_delta_vs_BASE_pct"] = None
            r["encode_p50_delta_vs_BASE_pct"] = None
            r["driver_p95_delta_vs_BASE_pct"] = None
            r["ssim_delta_vs_BASE"] = None
            r["psnr_delta_vs_BASE"] = None
            r["bytes_delta_vs_BASE_pct"] = None
            continue
        r["driver_p50_delta_vs_BASE_pct"] = round(100.0 * (r["driver_p50_ms"] / b["driver_p50_ms"] - 1), 2)
        r["encode_p50_delta_vs_BASE_pct"] = round(100.0 * (r["encode_p50_ms"] / b["encode_p50_ms"] - 1), 2)
        r["driver_p95_delta_vs_BASE_pct"] = round(100.0 * (r["driver_p95_ms"] / b["driver_p95_ms"] - 1), 2)
        r["ssim_delta_vs_BASE"] = None if (r["ssim"] is None or b["ssim"] is None) else round(r["ssim"] - b["ssim"], 6)
        r["psnr_delta_vs_BASE"] = None if (r["psnr_rgb"] is None or b["psnr_rgb"] is None) else round(r["psnr_rgb"] - b["psnr_rgb"], 4)
        bo = [int(x) for x in str(b["out_bytes"]).split(",") if x]
        ro = [int(x) for x in str(r["out_bytes"]).split(",") if x]
        r["bytes_delta_vs_BASE_pct"] = round(100.0 * (ro[0] / bo[0] - 1), 2) if bo and ro else None

    # E2E groups.
    e2e_groups = {}
    for r in samples:
        if r.get("mode") != "e2e":
            continue
        e2e_groups.setdefault((r["image"], r["config"]), []).append(r)
    e2e_rows = []
    for (image, config), rs in sorted(e2e_groups.items()):
        rs_ok = [r for r in rs if r.get("error") is None]
        e2e = stats([r["e2e_ms"] for r in rs_ok])
        enc = stats([r["encode_ms"] for r in rs_ok])
        cpu = stats([r["cpu_ms"] for r in rs_ok])
        def esp50(key):
            vs = [r[key] for r in rs_ok if isinstance(r.get(key), (int, float))]
            return round(statistics.median(vs), 3) if vs else None
        e2e_rows.append({
            "image": image, "config": config, "n": e2e["n"], "failures": len(rs) - len(rs_ok),
            "e2e_mean_ms": e2e["mean"], "e2e_p50_ms": e2e["p50"], "e2e_p95_ms": e2e["p95"],
            "e2e_p99_ms": e2e["p99"],
            "e2e_min_ms": e2e["min"], "e2e_max_ms": e2e["max"],
            "decode_input_p50_ms": esp50("decode_input_ms"),
            "crop_resize_p50_ms": esp50("crop_resize_ms"),
            "encode_mean_ms": enc["mean"], "encode_p50_ms": enc["p50"],
            "lossless_p50_ms": esp50("lossless_ms"), "lossy_p50_ms": esp50("lossy_ms"),
            "lossless_cpu_p50_ms": esp50("lossless_cpu_ms"), "lossy_cpu_p50_ms": esp50("lossy_cpu_ms"),
            "classifier_ms_p50": esp50("classifier_ms"),
            "preview_decode_p50_ms": esp50("preview_decode_ms"),
            "cpu_mean_ms": cpu["mean"], "cpu_p50_ms": cpu["p50"],
        })
    e2e_base = {r["image"]: r for r in e2e_rows if r["config"] == "BASE"}
    for r in e2e_rows:
        b = e2e_base.get(r["image"])
        r["e2e_p50_delta_vs_BASE_pct"] = None if (b is None or r["config"] == "BASE") else round(100.0 * (r["e2e_p50_ms"] / b["e2e_p50_ms"] - 1), 2)
        r["e2e_p95_delta_vs_BASE_pct"] = None if (b is None or r["config"] == "BASE") else round(100.0 * (r["e2e_p95_ms"] / b["e2e_p95_ms"] - 1), 2)
        r["e2e_p99_delta_vs_BASE_pct"] = None if (b is None or r["config"] == "BASE") else round(100.0 * (r["e2e_p99_ms"] / b["e2e_p99_ms"] - 1), 2)

    with open(os.path.join(RES, "aggregate.csv"), "w", newline="") as f:
        w = csv.DictWriter(f, fieldnames=list(agg_rows[0].keys()))
        w.writeheader()
        w.writerows(agg_rows)
    with open(os.path.join(RES, "aggregate-e2e.csv"), "w", newline="") as f:
        if e2e_rows:
            w = csv.DictWriter(f, fieldnames=list(e2e_rows[0].keys()))
            w.writeheader()
            w.writerows(e2e_rows)
    with open(os.path.join(RES, "summary.json"), "w") as f:
        json.dump({"encode": agg_rows, "e2e": e2e_rows}, f, indent=2)

    # Console digest: representative images (photo-like + real photos + gradient),
    # worst-case (noise, checker, alpha) separately.
    rep = ["photo_like_1080.png", "photo_like_2048.png", "picsum_1011.jpg", "picsum_1015.jpg",
           "picsum_1016.jpg", "picsum_1018.jpg", "picsum_1025.jpg", "picsum_1080.jpg",
           "picsum_1029.jpg", "gradient_1080.png", "gradient_2048.png"]
    # Representative set incl. the 4 supplementary photos + the 720 camera variants.
    REPRESENTATIVE = set(rep) | {"picsum_1035.jpg", "picsum_1043.jpg", "picsum_1074.jpg", "picsum_1084.jpg",
                                 "photo_like_720.png", "picsum_1011_720.png", "picsum_1015_720.png",
                                 "picsum_1016_720.png", "picsum_1018_720.png", "picsum_1025_720.png",
                                 "picsum_1029_720.png", "picsum_1035_720.png", "picsum_1043_720.png",
                                 "picsum_1074_720.png", "picsum_1080_720.png", "picsum_1084_720.png"}
    print("=== representative (driver p50 ms, delta vs BASE %) ===")
    for r in agg_rows:
        if r["image"] in rep:
            print(f"{r['image']:22s} {r['config']:6s} n={r['n']:2d} p50={r['driver_p50_ms']:9.1f} p95={r['driver_p95_ms']:9.1f} "
                  f"d_p50={r['driver_p50_delta_vs_BASE_pct']} d_p95={r['driver_p95_delta_vs_BASE_pct']} "
                  f"bytes={r['out_bytes']} q={r['quality']} ssim={r['ssim']} dSSIM={r['ssim_delta_vs_BASE']} dPSNR={r['psnr_delta_vs_BASE']}")
    print("=== worst-case / synthetic (driver p50 ms) ===")
    for r in agg_rows:
        if r["image"] not in rep:
            print(f"{r['image']:22s} {r['config']:6s} n={r['n']:2d} p50={r['driver_p50_ms']:9.1f} p95={r['driver_p95_ms']:9.1f} "
                  f"d_p50={r['driver_p50_delta_vs_BASE_pct']} bytes={r['out_bytes']} q={r['quality']} ssim={r['ssim']}")
    print("=== e2e (input-to-preview p50 ms) ===")
    for r in e2e_rows:
        print(f"{r['image']:22s} {r['config']:6s} n={r['n']:2d} p50={r['e2e_p50_ms']:9.1f} p95={r['e2e_p95_ms']:9.1f} p99={r.get('e2e_p99_ms')} "
              f"d_p50={r['e2e_p50_delta_vs_BASE_pct']} d_p95={r['e2e_p95_delta_vs_BASE_pct']} d_p99={r.get('e2e_p99_delta_vs_BASE_pct')} "
              f"dec_in={r.get('decode_input_p50_ms')} crop={r.get('crop_resize_p50_ms')} prev_dec={r.get('preview_decode_p50_ms')}")
    print("=== classifier (CLS) accuracy vs M0 oracle ===")
    # Oracle: M0 lossless fits iff any M0 row for the image used strategy lossless.
    oracle = {}
    for (image, config), rs in sorted(groups.items()):
        if config == "M0":
            oracle[image] = any(r.get("strategy") == "lossless" for r in rs if r.get("error") is None)
    cls_correct, cls_total = 0, 0
    for (image, config), rs in sorted(groups.items()):
        if config != "CLS":
            continue
        rs_ok = [r for r in rs if r.get("error") is None]
        if not rs_ok or image not in oracle:
            continue
        decs = sorted(set(r.get("classifier_decision") for r in rs_ok))
        dec = decs[0] if len(decs) == 1 else "MIXED:" + ",".join(map(str, decs))
        want = "lossless" if oracle[image] else "lossy"
        ok = (dec == want)
        cls_total += 1
        cls_correct += 1 if ok else 0
        cls_ms = round(statistics.median([r["classifier_ms"] for r in rs_ok if isinstance(r.get("classifier_ms"), (int, float))]), 3)
        print(f"{image:22s} CLS={dec:8s} oracle={want:8s} {'OK ' if ok else 'MISS'} cls_cost_p50={cls_ms} ms")
    if cls_total:
        print(f"classifier accuracy: {cls_correct}/{cls_total} = {cls_correct/cls_total:.2f}")
    print("=== failed-lossless cost (lossless attempt ran but did not fit) ===")
    for (image, config), rs in sorted(groups.items()):
        rs_ok = [r for r in rs if r.get("error") is None]
        failed = [r for r in rs_ok if r.get("lossless_ms", 0) and r.get("strategy") != "lossless"]
        if not failed:
            continue
        ll = round(statistics.median([r["lossless_ms"] for r in failed]), 3)
        llcpu = round(statistics.median([r["lossless_cpu_ms"] for r in failed if isinstance(r.get("lossless_cpu_ms"), (int, float))]), 3)
        print(f"{image:22s} {config:6s} failed-lossless n={len(failed)} wall_p50={ll} ms cpu_p50={llcpu} ms (strategy {sorted(set(r.get('strategy') for r in failed))})")
    print("=== M0F fallback rate ===")
    for r in agg_rows:
        if r["config"] == "M0F":
            print(f"{r['image']:22s} fallback {r['fallback_n']}/{r['n']} = {r['fallback_rate']} reasons: {r['fallback_reasons']}")
    print("=== adaptive (adapt plan, representative images) driver p50 delta vs BASE/M0 ===")
    for r in agg_rows:
        if r["config"] in ("M0L", "M2L", "M4L", "CLS", "M0F") and r["image"] in REPRESENTATIVE:
            m0 = next((x for x in agg_rows if x["image"] == r["image"] and x["config"] == "M0"), None)
            d_m0 = None if m0 is None else round(100.0 * (r["driver_p50_ms"] / m0["driver_p50_ms"] - 1), 2)
            print(f"{r['image']:22s} {r['config']:6s} p50={r['driver_p50_ms']:9.1f} dBASE={r['driver_p50_delta_vs_BASE_pct']}% dM0={d_m0}% cpu_p50={r['cpu_p50_ms']} bytes={r['out_bytes']} strat={r['strategy']}")
    print("=== camera720 (nominal real-camera 720x720) ===")
    for r in agg_rows:
        if r["image"].endswith("_720.png") and r["config"] in ("BASE", "M0", "M0L", "CLS"):
            print(f"{r['image']:22s} {r['config']:6s} p50={r['driver_p50_ms']:9.1f} p95={r['driver_p95_ms']:9.1f} p99={r['driver_p99_ms']:9.1f} dBASE={r['driver_p50_delta_vs_BASE_pct']}% bytes={r['out_bytes']} strat={r['strategy']}")
    print("=== representative-set mean driver-p50 delta vs BASE (per config) ===")
    worst = ["noise_1080.png", "noise_2048.png", "noise_720.png", "noise_1440.png", "noise_2160.png",
             "noise_4096.png", "checker_1080.png", "alpha_1080.png", "flat_1080.png",
             "gradient_720.png", "gradient_1080.png", "gradient_1440.png", "gradient_2048.png",
             "gradient_2160.png", "gradient_4096.png"]
    for cfg in sorted(set(r["config"] for r in agg_rows)):
        if cfg == "BASE":
            continue
        rvals = [r["driver_p50_delta_vs_BASE_pct"] for r in agg_rows if r["config"] == cfg and r["image"] not in worst and r["driver_p50_delta_vs_BASE_pct"] is not None]
        wvals = [r["driver_p50_delta_vs_BASE_pct"] for r in agg_rows if r["config"] == cfg and r["image"] in worst and r["driver_p50_delta_vs_BASE_pct"] is not None]
        if rvals:
            print(f"{cfg:6s} representative mean d_p50 = {statistics.fmean(rvals):7.2f}% (n={len(rvals)})"
                  + (f" | worst-case mean d_p50 = {statistics.fmean(wvals):7.2f}% (n={len(wvals)})" if wvals else ""))
    print(f"wrote aggregate.csv ({len(agg_rows)} rows), aggregate-e2e.csv ({len(e2e_rows)} rows), summary.json")


if __name__ == "__main__":
    main()
