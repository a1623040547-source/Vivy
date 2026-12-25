#!/bin/bash
set -eu
img="$L/pssdk/system-images/android-35/google_apis_ps16k/arm64-v8a"
test -e "$img/system.img"
test ! -e "$ANDROID_AVD_HOME/VivyPort16.ini"
mkdir "$ANDROID_AVD_HOME/VivyPort16.avd"
sed 's/VivyPort64/VivyPort16/g' avd/VivyPort64.ini >avd/VivyPort16.ini
sed -e "s@^image.sysdir.1=.*@image.sysdir.1=$img/@" -e 's/google_apis_playstore/google_apis/g' -e 's/Google Play/Google APIs/g' -e 's/VivyPort64/VivyPort16/g' avd/VivyPort64.avd/config.ini >avd/VivyPort16.avd/config.ini
