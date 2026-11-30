#!/usr/bin/env bash
# Run all benchmark plans sequentially (single job at a time; the VM has
# ~700 MiB free RAM and 4 vCPUs, so no concurrent benchmark jobs).
# Usage: ./run_all.sh [plan ...]   (default: 1080 2048 scale crop e2e)
set -u
cd "$(dirname "$0")"
export PATH="$HOME/.cargo/bin:$PATH"
BIN="./bench/target/release/photo-encoder-bench"
PLANS="${*:-1080 2048 scale crop e2e}"
{
echo "run started: $(date -u +%FT%TZ)"
echo "rustc: $(rustc --version 2>/dev/null)"
echo "cargo: $(cargo --version 2>/dev/null)"
echo "libwebp: $(dpkg-query -W -f='${Version}\n' libwebp7 2>/dev/null)"
echo "cpu: $(grep -m1 'model name' /proc/cpuinfo | cut -d: -f2 | xargs)"
echo "mem: $(grep MemTotal /proc/meminfo)"
echo "nproc: $(nproc)"
for plan in $PLANS; do
  case "$plan" in e2e|supp-e2e|adapt-e2e) mode="--mode e2e";; *) mode="--mode encode";; esac
  echo "=== plan $plan started $(date -u +%FT%TZ) ==="
  "$BIN" --images-dir images --out results $mode --plan "$plan" > "results/plan-$plan.log" 2>&1
  rc=$?
  tail -3 "results/plan-$plan.log"
  echo "=== plan $plan finished $(date -u +%FT%TZ) rc=$rc ==="
  if [ "$rc" -ne 0 ]; then echo "ERROR: plan $plan failed (rc=$rc); stopping."; exit "$rc"; fi
done
echo "run finished: $(date -u +%FT%TZ)"
} 2>&1 | tee "results/run-$(date -u +%Y%m%dT%H%M%SZ).log"
