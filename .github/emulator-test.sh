#!/bin/bash
# Runs on an Android 16 emulator: install and update checks, device tests and a screenshot.
P=com.yasincarplay.drive
APK=app/build/outputs/apk/debug/app-debug.apk
# Same resolution and density as the Xiaomi 13T Pro.
adb shell wm size 1220x2712
adb shell wm density 446
adb logcat -c

echo "INSTALL previous 1.0.1:"; adb install -r previous/app-debug.apk || exit 1
echo "INSTALL update to new APK:"; adb install -r "$APK" || exit 1
adb shell dumpsys package $P | grep -E "versionName|versionCode" | head -2

./gradlew --no-daemon :app:connectedDebugAndroidTest
result=$?
echo "----- device test log -----"
adb logcat -d -s DRIVETEST
[ $result -eq 0 ] || exit $result

# The test task uninstalls the app, so this is also a clean install.
echo "INSTALL clean:"; adb install -r "$APK" || exit 1
adb shell pm grant $P android.permission.ACCESS_FINE_LOCATION
adb shell am start -W -n $P/com.yasincarplay.dashboard.DashboardActivity
sleep 25
adb exec-out screencap -p > screenshot.png
adb shell dumpsys activity activities | grep -m1 -E "topResumedActivity|mResumedActivity"
