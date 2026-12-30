#!/usr/bin/env bash
# usage: smoke.sh <android api>. Engine test first, then the walk through the installed app.
set -uo pipefail
mkdir -p smoke-output; bad=0
adb shell wm size 540x1170; adb shell wm density 220; adb shell settings put global hide_error_dialogs 1; adb logcat -G 8M; adb logcat -c
adb install -r -g engine-test.apk
timeout 600 adb shell am instrument -w -e class expo.modules.proengine.EngineTest expo.modules.proengine.test/androidx.test.runner.AndroidJUnitRunner | tee smoke-output/engine.txt
grep -q '^OK (' smoke-output/engine.txt || bad=1
adb logcat -d -s ProTest ProEngine AndroidRuntime | tail -150 | cut -c1-700 | tee smoke-output/engine-log.txt
adb install -r -g YAi-Pro-Camera.apk
# The emulator speaks English, the robot reads Russian.
home=/data/data/com.yai.procamera; adb root; sleep 4; adb wait-for-device
adb shell "mkdir -p $home/files && echo '{\"language\":\"ru\"}' > $home/files/settings.json && chown -R \$(stat -c %u:%g $home) $home/files && restorecon -R $home/files"
adb shell am start -W -n com.yai.procamera/.MainActivity; sleep 8
python3 -u scripts/robot.py "$1" || bad=1
adb logcat -d > smoke-output/logcat.txt
grep -E 'FATAL EXCEPTION|ANR in com.yai|JavascriptException|Unable to load script' -A25 smoke-output/logcat.txt | cut -c1-300 | head -80 && bad=1
grep -E ' (W|E) (ReactNativeJS|ProEngine)' smoke-output/logcat.txt | tail -60 | cut -c1-400
exit $bad
