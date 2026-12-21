#!/usr/bin/env bash
# Screenshot tour: seeds demo data (debug build only) and captures every screen of the redesign.
# Runs on the GitHub Actions emulator; the output is uploaded as the ntfy-android-screenshots artifact.
set -uo pipefail

PKG=io.heckel.ntfy.debug
OUT=artifacts/screenshots
UI="python3 tools/ci/ui.py"

mkdir -p "$OUT"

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

shot() {
    sleep "${2:-2}"
    adb exec-out screencap -p >"$OUT/$1.png"
    echo "captured $1"
}

start() {
    adb shell am start -W -n "$PKG/io.heckel.ntfy.debug.DemoSeedActivity" --es screen "$1" >/dev/null
    sleep 3
}

echo "== Home"
start home
$UI wait-id home_search_input || true
shot 01-home-all 3

$UI tap-text "Important" || true
shot 02-home-important 2

$UI tap-contains "opencode-notvery" || true
shot 03-home-channel-tab 2

echo "== Message reader"
$UI tap-id home_row_content || adb shell input tap 540 900
shot 04-message-reader 3
adb shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
sleep 1

echo "== Channel screen"
start detail
shot 05-channel-active 3

$UI tap-text "History" || true
shot 06-channel-history 2

$UI tap-text "Customize" || true
shot 07-channel-options 3
adb shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
sleep 1

echo "== Behavior"
start behavior
shot 08-behavior 3
$UI scroll 900 || true
shot 09-behavior-priority-rules 2

echo "== Urgent full-screen alert"
start alert
shot 10-fullscreen-alert 3

echo "== Done"
ls -la "$OUT"
