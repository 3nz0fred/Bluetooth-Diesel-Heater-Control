#!/bin/bash
# The phone tests that check what each heater type shows and that the layout holds, on the running test phone.
# Saves the pictures in build/screens. Needs :app:assembleDebug and :app:assembleDebugAndroidTest first.
#   bash tools/check_screens.sh [adb options, such as -s emulator-5570]
# NO_GRAPHICS_CHIP=1 leaves out the two tests of the live picture. GitHub's phones draw with the processor alone, where one
# frame of it took up to 25 seconds and the app was never idle long enough to test. Run them on a PC before a release.
set -eu
export MSYS_NO_PATHCONV=1          # Git Bash on Windows must leave the phone's paths alone
P=com.dieselheater.app
has() { [ -f "app/src/androidTest/kotlin/com/dieselheater/app/$1.kt" ]; }          # the stable branch has fewer
CLASSES=$(for c in SupportedScreensTest ScreenSizesTest UnitsScreensTest TimerCardTest; do if has $c; then printf '%s.%s,' "$P" "$c"; fi; done)
SKIP=()
if [ "${NO_GRAPHICS_CHIP:-}" = 1 ]; then
    SKIP="$P.UnitsScreensTest#the_live_picture_carries_both_estimates"
    if has ScreenSizesTest; then SKIP="$SKIP,$P.ScreenSizesTest#with_the_moving_picture"; fi
    SKIP=(-e notClass "$SKIP")
    echo "::notice::The two tests of the live picture were left out: this phone has no graphics chip. Run them on a PC before a release."
fi
mkdir -p build/screens
for f in debug/app-debug androidTest/debug/app-debug-androidTest; do adb "$@" install -r -t "app/build/outputs/apk/$f.apk"; done
adb "$@" shell rm -f '/data/local/tmp/*.png'
adb "$@" shell am instrument -w -e class "${CLASSES%,}" ${SKIP[@]+"${SKIP[@]}"} "$P.test/androidx.test.runner.AndroidJUnitRunner" | tee build/screens/result.txt
for f in $(adb "$@" shell ls /data/local/tmp | tr -d '\r' | grep '\.png$' || true); do adb "$@" pull "/data/local/tmp/$f" "build/screens/$f" > /dev/null; done
grep -q '^OK (' build/screens/result.txt        # am instrument itself reports success either way
