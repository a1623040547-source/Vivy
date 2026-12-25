set -eu
test "$(adb emu avd name|head -1|tr -d '\r')" = Vivy37Turn
test "$(adb shell getenforce |tr -d '\r')" = Enforcing
test "$(adb shell getprop ro.build.version.sdk|tr -d '\r')" = 37
file="$R/isolation/isolated.apk"
apksigner verify --print-certs "$file"|grep 3342dcf7f35097ea2ec19c8c824dbd79f3c17ff7bd7bd54c07165ec8fc824b8b
adb install "$file"
adb shell am start -W -n com.termux.terminal.vivyisolation/com.termux.terminal.Isolated
sleep 4
adb logcat -d -s VivyIsolation:I
