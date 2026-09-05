#!/usr/bin/env bash
# Renders the Devpost gallery cards to 3:2 PNGs with headless Chrome.
#   ./store/devpost/render.sh [output-dir]
# Screenshots in screens/ are real captures from the app on a device.
set -euo pipefail
cd "$(dirname "$0")"
OUT="${1:-$HOME/Downloads/output}"
mkdir -p "$OUT"

CHROME="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
[ -x "$CHROME" ] || { echo "Chrome not found — set CHROME=/path/to/chrome" >&2; exit 1; }

for page in [0-9]*.html; do
  name="${page%.html}"
  "$CHROME" --headless --disable-gpu --hide-scrollbars \
    --allow-file-access-from-files --force-device-scale-factor=1 \
    --window-size=1536,1024 \
    --virtual-time-budget=8000 \
    --screenshot="$OUT/$name.png" "$PWD/$page" >/dev/null 2>&1
  printf "  %-22s %s\n" "$name.png" "$(du -h "$OUT/$name.png" | cut -f1)"
done
echo "-> $OUT"
