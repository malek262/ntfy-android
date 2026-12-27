#!/usr/bin/env bash
# Screenshot tour: seeds demo data (debug build only) and captures every screen of the redesign.
# Runs on the GitHub Actions emulator; the output is uploaded as the ntfy-android-screenshots artifact.
set -uo pipefail

PKG=io.heckel.ntfy.debug
OUT=artifacts/screenshots
LOGS=artifacts/logs
UI="python3 tools/ci/ui.py"
MODE=${1:-all}

mkdir -p "$OUT" "$LOGS"

# A disconnected emulator can leave even logcat -d waiting indefinitely.
adb() {
    timeout --kill-after=5s 40s adb "$@"
}

APK=$(ls app/build/outputs/apk/fdroid/debug/*.apk | head -1)
echo "Installing $APK"
adb install -r "$APK" >/dev/null || exit 1
adb shell wm density || exit 1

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
    adb get-state || exit 1
    adb logcat -d -b crash >"$LOGS/crash-$1.txt" 2>&1 || true
    adb logcat -d -t 800 >"$LOGS/logcat-$1.txt" 2>&1 || true
    adb shell dumpsys activity activities | grep -m5 -E "ResumedActivity|mFocusedApp" >"$LOGS/activity-$1.txt" 2>&1 || true
}

shot() {
    sleep "${2:-2}"
    for attempt in 1 2; do
        if adb exec-out screencap -p >"$OUT/$1.png" && test -s "$OUT/$1.png" &&
            $UI dump "$LOGS/ui-$1.xml"; then
            echo "captured $1"
            return
        fi
        echo "Capture $1 failed on attempt $attempt" >&2
        if [[ $attempt == 1 ]]; then adb wait-for-device || break; fi
    done
    dump_logs "$1"
    exit 1
}

start() {
    echo "-- am start $1"
    adb shell am force-stop "$PKG" >/dev/null 2>&1 || true
    sleep 1
    adb shell am start -W -n "$PKG/io.heckel.ntfy.debug.DemoSeedActivity" --es screen "$1" 2>&1 | tail -3
    sleep 4
}

resize() {
    # Avoid resizing an active immersive window while the renderer is still drawing it.
    adb shell am force-stop "$PKG" || exit 1
    adb shell wm size "$1" || exit 1
    adb shell settings put system font_scale "$2" || exit 1
    sleep 2
}

if [[ $MODE == standard || $MODE == all ]]; then
echo "== Home"
start home
$UI wait-id home_search_input || dump_logs home
shot 01-home-all 3

$UI tap-id home_nav_urgent || dump_logs home-important
shot 02-home-important 2

$UI tap-id home_nav_inbox || dump_logs home-inbox
$UI tap-id home_channel_filter || dump_logs home-channel-filter
shot 11-channel-picker 1
$UI tap-text "demo-urgent-alerts-7f3k" || dump_logs home-channel
shot 03-home-channel-tab 2
$UI tap-id home_open_channel || dump_logs open-channel
$UI wait-id detail_channel_title || dump_logs open-channel-title
shot 20-open-channel 1
adb shell input keyevent KEYCODE_BACK
$UI wait-id home_channel_filter || dump_logs return-from-channel
$UI tap-id home_channel_filter || dump_logs home-other-filter
$UI tap-contains "demo-notveryimportant" || dump_logs home-other
shot 12-home-other 1

echo "== Channel screen"
start detail
$UI wait-text "History" || dump_logs channel
shot 05-channel-active 3

$UI tap-text "History" || dump_logs channel-history
shot 06-channel-history 2

$UI tap-id detail_channel_customize || dump_logs channel-options
shot 07-channel-options 3
$UI reveal-id channel_options_summary || dump_logs rules-summary
shot 21-channel-rules 1
$UI reveal-id channel_options_unsubscribe || dump_logs channel-options-more
shot 13-channel-options-more 1
$UI tap-id channel_options_unsubscribe || dump_logs unsubscribe
shot 22-confirm-channel 1
adb shell input keyevent KEYCODE_BACK
sleep 1
adb shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
sleep 1

echo "== Message reader"
start home
$UI wait-id home_search_input || dump_logs home-reader
$UI tap-id home_row_content || dump_logs reader
shot 04-message-reader 3
adb shell input keyevent KEYCODE_BACK >/dev/null 2>&1 || true
sleep 1
shot 23-manual-close 1

echo "== Behavior"
start behavior
$UI wait-id settings_chip_label || dump_logs behavior
shot 08-behavior 3
$UI reveal-text P2 || dump_logs priority-rules
shot 09-behavior-priority-rules 2
$UI reveal-text System || dump_logs time-format
shot 18-behavior-inbox 1

echo "== Urgent full-screen alert"
start home
$UI tap-id home_pinned_takeover || dump_logs open-alert
shot 10-fullscreen-alert 3
$UI tap-id alert_silence || dump_logs silence
shot 14-after-silence 1
$UI tap-id home_pinned_takeover || dump_logs reopen-alert
$UI tap-id alert_acknowledge || dump_logs acknowledge
shot 15-after-ack 1
$UI tap-id home_history || dump_logs global-history
shot 24-global-history 2
$UI tap-id history_search || dump_logs history-search
adb shell input text 07dc266
shot 25-history-query 2
$UI tap-id history_clear || dump_logs history-clear
$UI wait-text provider.internal || dump_logs history-unfiltered
adb shell input keyevent KEYCODE_BACK
start home
$UI tap-id home_overflow || dump_logs restore-more
$UI tap-text "Message history" || dump_logs restore-list
$UI tap-id home_row_content || dump_logs restore-open
shot 26-history-reader 1
$UI tap-id reader_acknowledge || dump_logs restore
sleep 2
adb shell input keyevent KEYCODE_BACK
shot 27-restored-inbox 2
start alert
shot 16-alert-preview 2
start alert-ar
shot 28-alert-arabic 2

echo "== Compact inbox and bottom boundaries"
start behavior
$UI reveal-text Compact || dump_logs density-options
$UI tap-text Compact || dump_logs compact
sleep 1
start home
shot 31-compact-inbox 2
$UI reveal-id home_footer || dump_logs last-row
shot 32-inbox-bottom 1
fi

if [[ $MODE == narrow || $MODE == all ]]; then
if [[ $MODE == all ]]; then resize 880x1540 1.0; fi
start detail
$UI tap-id detail_channel_customize || dump_logs narrow-options
$UI reveal-id channel_options_unsubscribe || dump_logs narrow-unsubscribe
shot 33-narrow-options 1
echo "== Large type and mixed-direction content"
adb shell am force-stop "$PKG"
adb shell settings put system font_scale 2.0 || exit 1
start long-alert
shot 34-long-mixed-alert 1
$UI reveal-id alert_meta_time || dump_logs long-alert-end
shot 35-long-mixed-end 1
fi

if [[ $MODE == scaled || $MODE == all ]]; then
if [[ $MODE == all ]]; then resize 880x1760 2.0; fi
adb shell settings put system font_scale 2.0 || exit 1
start alert
shot 17-alert-large-type 2
$UI reveal-id alert_meta_time || dump_logs alert-time
shot 19-alert-large-end 1
start alert-ar
shot 29-alert-large-arabic 1
$UI reveal-id alert_meta_time || dump_logs alert-arabic-time
shot 30-alert-large-arabic-end 1
fi
if [[ $MODE == all ]]; then resize reset 1.0; fi

adb logcat -d -t 1500 >"$LOGS/logcat-$MODE.txt" 2>&1 || true
adb logcat -d -b crash >"$LOGS/crash-$MODE.txt" 2>&1 || true

echo "== Done"
ls -la "$OUT"
if [[ $MODE == all ]]; then python3 tools/ci/verify_tour.py; fi
