#!/usr/bin/env bash
# Screenshot tour: seeds demo data (debug build only) and captures every screen of the redesign.
# Runs on the GitHub Actions emulator; the output is uploaded as the ntfy-android-screenshots artifact.
set -uo pipefail

PKG=io.heckel.ntfy.debug
OUT=artifacts/screenshots
LOGS=artifacts/logs
UI="python3 tools/ci/ui.py"

mkdir -p "$OUT" "$LOGS"

APK=$(ls app/build/outputs/apk/fdroid/debug/*.apk | head -1)
echo "Installing $APK"
adb install -r "$APK" >/dev/null

adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb shell dumpsys deviceidle whitelist +"$PKG" >/dev/null 2>&1 || true
adb shell settings put global window_animation_scale 0 >/dev/null 2>&1 || true
adb shell settings put global transition_animation_scale 0 >/dev/null 2>&1 || true
adb shell settings put global animator_duration_scale 0 >/dev/null 2>&1 || true
adb shell input keyevent KEYCODE_WAKEUP >/dev/null 2>&1 || true
adb shell wm dismiss-keyguard >/dev/null 2>&1 || true
# The takeover uses immersive mode; suppress the one-off system cling so it stays out of the capture.
adb shell settings put secure immersive_mode_confirmations confirmed >/dev/null 2>&1 || true
adb logcat -c >/dev/null 2>&1 || true

dump_logs() {
    echo "!! $1"
    adb logcat -d -b crash >"$LOGS/crash-$1.txt" 2>&1 || true
    adb logcat -d -t 800 >"$LOGS/logcat-$1.txt" 2>&1 || true
    adb shell dumpsys activity activities | grep -m5 -E "ResumedActivity|mFocusedApp" >"$LOGS/activity-$1.txt" 2>&1 || true
}

dump_ui() {
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 || true
    adb shell cat /sdcard/ui.xml >"$LOGS/ui-$1.xml" 2>/dev/null || true
}

shot() {
    sleep "${2:-2}"
    adb exec-out screencap -p >"$OUT/$1.png"
    dump_ui "$1"
    echo "captured $1"
}

start() {
    echo "-- am start $1"
    adb shell am force-stop "$PKG" >/dev/null 2>&1 || true
    sleep 1
    adb shell am start -W -n "$PKG/io.heckel.ntfy.debug.DemoSeedActivity" --es screen "$1" 2>&1 | tail -3
    sleep 4
}

echo "== Home"
start home
$UI wait-id home_search_input || dump_logs home
shot 01-home-all 3

$UI tap-text "Important" || dump_logs home-important
shot 02-home-important 2

$UI tap-id-contains home_tab_label "demo-urgent" || dump_logs home-channel
shot 03-home-channel-tab 2

echo "== Channel screen"
start detail
$UI wait-text "History" || dump_logs channel
shot 05-channel-active 3

$UI tap-text "History" || dump_logs channel-history
shot 06-channel-history 2

$UI tap-text "Customize" || dump_logs channel-options
shot 07-channel-options 3
adb shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
sleep 1

echo "== Message reader"
start home
$UI wait-id home_search_input || dump_logs home-reader
$UI tap-id home_row_meta || adb shell input tap 540 900
shot 04-message-reader 3
adb shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
sleep 1

echo "== Behavior"
start behavior
$UI wait-text "ANDROID PERMISSIONS" || dump_logs behavior
shot 08-behavior 3
$UI scroll 900 || true
shot 09-behavior-priority-rules 2

echo "== Urgent full-screen alert"
start alert
$UI tap-text "GOT IT" || true
shot 10-fullscreen-alert 3

adb logcat -d -t 1500 >"$LOGS/logcat-final.txt" 2>&1 || true
adb logcat -d -b crash >"$LOGS/crash-final.txt" 2>&1 || true

echo "== Done"
ls -la "$OUT"
