#!/usr/bin/env bash
# Boot at the tested resolution. Live `wm size` changes can crash the emulator renderer.
set -eu
config="${ANDROID_AVD_HOME:-$HOME/.android/avd}/$1.avd/config.ini"
sed -i -E '/^(hw\.lcd\.(height|width|density)|skin\.(name|path))\s*=/d' "$config"
cat >>"$config" <<EOF
hw.lcd.width=880
hw.lcd.height=$2
hw.lcd.density=440
skin.name=880x$2
skin.path=_no_skin
EOF
