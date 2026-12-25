#!/bin/bash
# Negative and positive controls. Run only on the dedicated HTTPS AVD.
set -eu
umask 077
[ "$ANDROID_SERIAL" = emulator-5616 ]
adb emu avd name | tr -d '\r' | grep -Fx VivyHttps
mkdir "$1"
cd "$1"
sdk="$ANDROID_HOME/platforms/android-36/android.jar"
keys=$(mktemp -d)
trap 'for f in "$keys"/*.p12;do test ! -f "$f" || unlink "$f";done;rmdir "$keys"' EXIT
export LAB_PASS=$(openssl rand -hex 24)
for id in old new;do
 keytool -genkeypair -keystore "$keys/$id.p12" -storepass:env LAB_PASS -alias "$id" -keyalg EC -validity 2 -dname CN="$id"
done
apksigner rotate --out lineage --old-signer --ks "$keys/old.p12" --ks-pass env:LAB_PASS --set-installed-data true --set-permission false --set-shared-uid false --set-auth false --set-rollback false --new-signer --ks "$keys/new.p12" --ks-pass env:LAB_PASS
permission=lab.vivy.owner.RESTRICTED
for item in owner1 owner2 old new;do
 pkg=lab.vivy.$item
 v=1
 declaration="<uses-permission android:name=\"$permission\"/>"
 signer=$item
 flags=(--min-sdk-version 28)
 case $item in
  owner1) pkg=lab.vivy.owner; signer=old; declaration="";;
  owner2) pkg=lab.vivy.owner; signer=new; v=2; declaration="<permission android:name=\"$permission\" android:protectionLevel=\"signature\"/>";flags=(--lineage lineage --rotation-min-sdk-version 28 --v1-signing-enabled false --v2-signing-enabled false);;
 esac
 cat >AndroidManifest.xml <<MANIFEST
<manifest xmlns:android="http://schemas.android.com/apk/res/android" package="$pkg" android:versionCode="$v"><uses-sdk android:minSdkVersion="28" android:targetSdkVersion="36"/>$declaration<application android:hasCode="false"/></manifest>
MANIFEST
 aapt2 link -I "$sdk" --manifest AndroidManifest.xml -o "$item.raw"
 apksigner sign --ks "$keys/$signer.p12" --ks-pass env:LAB_PASS "${flags[@]}" --out "$item.apk" "$item.raw"
 adb install --no-incremental -r "$item.apk"
 adb shell dumpsys package "$pkg" > "$item.txt"
 grep -E 'signatures=|RESTRICTED' "$item.txt"
done
grep -q "flags: 1" owner2.txt
grep -q "$permission" old.txt
! grep -q "$permission: granted=true" old.txt || exit 1
grep -q "$permission: granted=true" new.txt
echo 'old denied, new granted'
