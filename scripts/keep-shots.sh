#!/usr/bin/env bash
# Emulator screenshots of the last run: branch ci-shots, one folder per device.
set -euo pipefail
sudo apt-get install -y -qq webp >/dev/null 2>&1 || true
export GIT_AUTHOR_NAME='github-actions[bot]' GIT_COMMITTER_NAME='github-actions[bot]' GIT_AUTHOR_EMAIL='41898282+github-actions[bot]@users.noreply.github.com' GIT_COMMITTER_EMAIL='41898282+github-actions[bot]@users.noreply.github.com'
url="https://x-access-token:${GH_TOKEN}@github.com/${GITHUB_REPOSITORY}"
for attempt in 1 2 3 4; do
  rm -rf shots
  git clone -q --depth 1 --branch ci-shots "$url" shots 2>/dev/null || { git init -q -b ci-shots shots; git -C shots remote add origin "$url"; }
  rm -rf "shots/$1"; mkdir -p "shots/$1"
  for f in smoke-output/*.png; do cwebp -quiet -q 82 "$f" -o "shots/$1/$(basename "$f" .png).webp" || cp "$f" "shots/$1/"; done
  
  
  cp smoke-output/engine.txt smoke-output/engine-log.txt "shots/$1/" 2>/dev/null || true; grep -E "ReactNativeJS|ProEngine|ProTest|AndroidRuntime|libc|DEBUG" smoke-output/logcat.txt 2>/dev/null | tail -n 1500 | cut -c1-400 > "shots/$1/log.txt" || true
  git -C shots add -A; git -C shots commit -q -m "Run ${GITHUB_RUN_NUMBER}: $1" || exit 0
  git -C shots push -q origin ci-shots && exit 0
  sleep $((RANDOM % 8 + 2))
done
