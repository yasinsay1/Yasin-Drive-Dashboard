#!/bin/bash
N=com.yasincarplay.drive
run() { echo "RESULT [$1] \$ ${*:2}"; "${@:2}" 2>&1 | sed "s/^/RESULT [$1]   /"; }
run info adb shell getprop ro.build.version.release
run clean adb install -r apk/new/app-debug.apk
run clean adb uninstall $N
run old-test adb install -r apk/old/app-debug.apk
run over-old-test adb install -r apk/new/app-debug.apk
run start adb shell am start -W -n $N/com.yasincarplay.dashboard.DashboardActivity
run reinstall adb install -r apk/new/app-debug.apk
run reset adb uninstall $N
run reset adb uninstall com.yasincarplay.dashboard
run old-1.0 adb install -r apk/prev/app-debug.apk
run over-old-1.0 adb install -r apk/new/app-debug.apk
run list adb shell pm list packages yasincarplay
run update adb uninstall $N
run update adb install -r apk/before/app-debug.apk
run update adb install -r apk/new/app-debug.apk
