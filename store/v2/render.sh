#!/usr/bin/env bash
# Renders the v2 ("for class, for work") Play Store art to PNG with headless Chrome.
# The HTML here is the source of truth; never hand-edit the PNGs in out/.
#
#   ./store/v2/render.sh
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p out
CHROME="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"

render() { # page, width, height, output
  "$CHROME" --headless --disable-gpu --hide-scrollbars --allow-file-access-from-files \
    --force-device-scale-factor=1 --window-size="$2,$3" \
    --virtual-time-budget=2000 --screenshot="out/$4" "$PWD/$1" >/dev/null 2>&1
  echo "  out/$4  (${2}x${3})"
}

echo "Rendering store art v2:"
render feature.html 1024 500  feature-1024x500.png
render shot1.html   1080 1920 screenshot-1-scan.png
render shot2.html   1080 1920 screenshot-2-class-notes.png
render shot3.html   1080 1920 screenshot-3-study.png
render shot4.html   1080 1920 screenshot-4-receipts.png
render shot5.html   1080 1920 screenshot-5-convert.png
render shot6.html   1080 1920 screenshot-6-password.png
render shot7.html   1080 1920 screenshot-7-save-share.png
echo "Done."
