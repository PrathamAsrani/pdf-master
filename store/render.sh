#!/usr/bin/env bash
# Renders the Play Store art to PNG with headless Chrome.
#
# The HTML files here are the source of truth: re-run this after any brand
# change and never hand-edit the PNGs in out/.
#
#   ./store/render.sh
#
# Screenshots in screens/ are real captures from the app. Refresh them with:
#   adb exec-out screencap -p > store/screens/<name>.png
set -euo pipefail

cd "$(dirname "$0")"
mkdir -p out

CHROME="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
if [ ! -x "$CHROME" ]; then
  echo "Chrome not found at $CHROME — set CHROME=/path/to/chrome" >&2
  exit 1
fi

render() { # page, width, height, output
  "$CHROME" --headless --disable-gpu --hide-scrollbars \
    --allow-file-access-from-files \
    --force-device-scale-factor=1 \
    --default-background-color=00000000 \
    --window-size="$2,$3" \
    --screenshot="out/$4" \
    "$PWD/$1" >/dev/null 2>&1
  echo "  out/$4  (${2}x${3})"
}

echo "Rendering store art:"
render icon.html    512  512  icon-512.png
render feature.html 1024 500  feature-1024x500.png
render shot1.html   1080 1920 screenshot-1-hero.png
render shot2.html   1080 1920 screenshot-2-crop.png
render shot3.html   1080 1920 screenshot-3-arrange.png
render shot4.html   1080 1920 screenshot-4-reader.png
render shot5.html   1080 1920 screenshot-5-privacy.png
echo "Done."
