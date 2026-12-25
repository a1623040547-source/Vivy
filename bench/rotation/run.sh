#!/bin/bash
set -eu
umask 077
cd "$1"
[ "$ANDROID_SERIAL" = emulator-5604 ]
adb emu avd name | grep -F VivyRelease
pkg=lab.vivy.rotation
[ "$(adb shell getprop ro.build.version.sdk |tr -d '\r')" = 37 ]
adb shell getenforce
upload() { adb shell -T "run-as $pkg sh -c 'cat >files/$2'" < "$1"; }
getfile() { adb exec-out run-as "$pkg" cat "files/$1" > "$2"; }
launch() {
  adb shell am force-stop "$pkg"
  adb shell "run-as $pkg sh -c 'mkdir -p files; : >files/result'"
  adb shell am start -W -n "$pkg/.Rotate" > start.log
  for ((i=0;i<30;i++));do
    sleep 1
    getfile result result
    if [ -s result ];then break;fi
  done
  cat result;echo
  grep -q '^version=' result
}
install() {
  adb install --no-incremental -r "$1"
  adb shell dumpsys package "$pkg" | grep -E 'appId=|versionCode=|firstInstallTime='
}
if [ ! -s device.der ];then
  if adb shell pm path "$pkg" | grep -q package; then exit 1;fi
  tmp=$(mktemp -d)
  trap 'unlink "$tmp/test.p12"; rmdir "$tmp"' EXIT
  export LAB_PASS=$(openssl rand -hex 22)
  keytool -genkeypair -storetype PKCS12 -keystore "$tmp/test.p12" -storepass:env LAB_PASS -alias fixture -keyalg EC -groupname secp256r1 -validity 10 -dname CN=RotationLab
  apksigner sign --ks "$tmp/test.p12" --ks-pass env:LAB_PASS --out one.apk in1.apk
  install one.apk
  launch
  getfile device.der device.der
  cp result first
  shasum -a 256 device.der
  upload in2.apk in2
  launch
  getfile out2 unauthorized.apk
  if adb install --no-incremental -r unauthorized.apk >negative.log 2>&1; then exit 1;fi
  grep INSTALL_FAILED_UPDATE_INCOMPATIBLE negative.log
  java -cp ".:$VIVY_COMPILER_INPUTS/apksig.jar" Grant "$tmp/test.p12"
  unset LAB_PASS
fi
upload lineage lineage
launch
getfile out2 two.apk
verify() {
 apksigner verify --min-sdk-version 28 --verbose --print-certs "$1" > "$1.verify"
 grep -E 'Verified using v3 |certificate SHA-256' "$1.verify"
 grep -q "$(shasum -a 256 device.der|cut -c1-64)" "$1.verify"
}
verify two.apk
install two.apk
upload in3.apk in3
launch
getfile out3 three.apk
verify three.apk
install three.apk
launch
diff <(cut -d' ' -f2-4 first) <(cut -d' ' -f2-4 result)
grep -q 'version=3 ' result
