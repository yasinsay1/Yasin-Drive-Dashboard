#!/bin/sh
# Installs the APK on the CI emulator, opens the dashboard and captures the screen.
set -e
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell pm grant com.yasincarplay.drive android.permission.ACCESS_FINE_LOCATION
adb shell am start -W -n com.yasincarplay.drive/com.yasincarplay.dashboard.DashboardActivity
sleep 20
adb exec-out screencap -p > screenshot.png
