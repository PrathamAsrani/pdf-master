#!/usr/bin/env bash
# Store art v3 (Adobe-style, real screenshots). HTML is the source; never hand-edit out/.
set -euo pipefail
cd "$(dirname "$0")"; mkdir -p out
CHROME="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
render() { "$CHROME" --headless --disable-gpu --hide-scrollbars --allow-file-access-from-files --force-device-scale-factor=1 \
  --window-size="$2,$3" --virtual-time-budget=2000 --screenshot="out/$4" "$PWD/$1" >/dev/null 2>&1; echo "  out/$4"; }
render feature.html 1024 500 feature-1024x500.png
for f in shot*.html; do n="${f#shot}"; render "$f" 1080 1920 "screenshot-${n%.html}.png"; done
for f in out/screenshot-*.html; do mv "$f" "${f%.html}.png"; done 2>/dev/null || true
for f in tablet*.html; do render "$f" 2560 1440 "${f%.html}.png"; done
