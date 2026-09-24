#!/usr/bin/env bash
# Renders the editing-ad keyframes to PNG with headless Chrome. ad.html is the source.
#   ./store/v2/ad/render.sh
set -euo pipefail
cd "$(dirname "$0")"
mkdir -p out
CHROME="${CHROME:-/Applications/Google Chrome.app/Contents/MacOS/Google Chrome}"
render() { # scene, mode, output
  "$CHROME" --headless --disable-gpu --hide-scrollbars --allow-file-access-from-files \
    --force-device-scale-factor=1 --window-size=1080,1920 --virtual-time-budget=2000 \
    --screenshot="out/$3" "file://$PWD/ad.html?scene=$1&mode=$2" >/dev/null 2>&1
  echo "  out/$3"
}
n=1
for s in text fixed erase add saved; do
  render "$s" phone  "frame-$n-$s-phone.png"
  render "$s" screen "frame-$n-$s-screen.png"
  n=$((n+1))
done
render end screen "frame-6-end.png"
