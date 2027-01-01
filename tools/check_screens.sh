#!/bin/bash
# The phone tests that check what each heater type shows and that the layout holds, on the running test phone.
# Saves the pictures in build/screens. Needs :app:assembleDebug and :app:assembleDebugAndroidTest first.
#   bash tools/check_screens.sh [adb options, such as -s emulator-5570]
set -eu
export MSYS_NO_PATHCONV=1          # Git Bash on Windows must leave the phone's paths alone
P=com.dieselheater.app
CLASSES=$(for c in SupportedScreensTest ScreenSizesTest UnitsScreensTest TimerCardTest; do printf '%s.%s,' "$P" "$c"; done)
mkdir -p build/screens
for f in debug/app-debug androidTest/debug/app-debug-androidTest; do adb "$@" install -r -t "app/build/outputs/apk/$f.apk"; done
adb "$@" shell rm -f '/data/local/tmp/*.png'
adb "$@" shell am instrument -w -e class "${CLASSES%,}" "$P.test/androidx.test.runner.AndroidJUnitRunner" | tee build/screens/result.txt
for f in $(adb "$@" shell ls /data/local/tmp | tr -d '\r' | grep '\.png$' || true); do adb "$@" pull "/data/local/tmp/$f" "build/screens/$f" > /dev/null; done
grep -q '^OK (' build/screens/result.txt        # am instrument itself reports success either way
