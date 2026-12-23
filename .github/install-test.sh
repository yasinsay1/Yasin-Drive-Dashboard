#!/bin/bash
P=com.yasincarplay.dashboard
run() { echo "RESULT [$1] \$ ${*:2}"; "${@:2}" 2>&1 | sed "s/^/RESULT [$1]   /"; }
run info adb shell getprop ro.build.version.release
run clean adb install -r apk/new/app-debug.apk
run clean adb shell am start -W -n $P/.DashboardActivity
run clean adb uninstall $P
run old adb install -r apk/old/app-debug.apk
run over-old adb install -r apk/new/app-debug.apk
run after-uninstall adb uninstall $P
run after-uninstall adb install -r apk/new/app-debug.apk
