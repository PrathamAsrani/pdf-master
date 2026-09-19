#!/usr/bin/env bash
# Build IntelliPDF, put it on a device, and open it.
#
#   ./scripts/run.sh              # use whatever device/emulator is attached,
#                                 # starting the first AVD if none is
#   ./scripts/run.sh --release    # build and install the release variant
#                                 # (needs keystore.properties — see RELEASE.md)
set -euo pipefail

cd "$(dirname "$0")/.."

SDK="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
ADB="$SDK/platform-tools/adb"
EMULATOR="$SDK/emulator/emulator"
VARIANT="debug"
APP_ID="app.pdfmaster.debug"

if [ "${1:-}" = "--release" ]; then
  VARIANT="release"
  APP_ID="app.pdfmaster"
fi

if [ ! -x "$ADB" ]; then
  echo "adb not found at $ADB. Set ANDROID_HOME to your SDK." >&2
  exit 1
fi

# Boot an emulator only if nothing is attached.
if ! "$ADB" devices | grep -qE "device$"; then
  AVD="$("$EMULATOR" -list-avds | head -1)"
  if [ -z "$AVD" ]; then
    echo "No device attached and no AVD to start. Plug in a phone or create an AVD." >&2
    exit 1
  fi
  echo "Starting emulator: $AVD"
  "$EMULATOR" -avd "$AVD" -no-boot-anim >/dev/null 2>&1 &
  echo -n "Waiting for boot"
  for _ in $(seq 1 60); do
    if [ "$("$ADB" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; then
      echo " ready."
      break
    fi
    echo -n "."
    sleep 5
  done
fi

if [ "$VARIANT" = "release" ]; then
  ./gradlew :app:installRelease
else
  ./gradlew :app:installDebug
fi

"$ADB" shell am start -n "$APP_ID/app.pdfmaster.MainActivity"
echo
echo "IntelliPDF is running. Handy follow-ups:"
echo "  $ADB exec-out screencap -p > shot.png     # screenshot"
echo "  $ADB logcat -s AndroidRuntime:E           # crashes only"
