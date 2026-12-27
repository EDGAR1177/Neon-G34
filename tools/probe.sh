#!/bin/bash
# Testa no Android 15 emulado, como usuario shell (UID 2000, o mesmo do Shizuku via adb), cada comando do motor.
out=probe.txt; : > $out
P=com.g34.optimizer
T=com.google.android.deskclock
run() { echo "### $*" >> $out; adb shell "$@" >> $out 2>&1; echo "[exit $?]" >> $out; }
adb wait-for-device
run id
adb install -r NeonG34.apk >> $out 2>&1
adb logcat -c
run am start -W -n $P/.MainActivity
sleep 6
adb exec-out screencap -p > tela.png
echo "### crash" >> $out; adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime" | head -20 >> $out
run pm list packages -3
run pm grant $P android.permission.POST_NOTIFICATIONS
run am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p $T
sleep 3
run input keyevent KEYCODE_HOME
sleep 20
echo "### MOTOR REAL (como shell)" >> $out
APK=$(adb shell pm path $P | head -1 | cut -d: -f2 | tr -d '\r')
adb shell "CLASSPATH=$APK app_process /system/bin $P.ProbeMain $T $P" >> $out 2>&1 &
sleep 30
for i in 1 2 3 4 5 6 7 8; do adb shell am start -n $P/.MainActivity >/dev/null 2>&1; adb shell input swipe 500 1500 500 300 200; adb shell input swipe 500 300 500 1500 200; done
wait
echo "### crash do app" >> $out; adb logcat -d | grep -E -A8 "FATAL EXCEPTION" | head -30 >> $out
cat $out
