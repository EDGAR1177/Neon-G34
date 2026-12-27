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
run pm list packages deskclock
run am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p $T
sleep 3
run input keyevent KEYCODE_HOME
sleep 3
for op in RUN_ANY_IN_BACKGROUND RUN_IN_BACKGROUND WAKE_LOCK; do
  run cmd appops get $T $op
  run cmd appops set $T $op ignore
  run cmd appops get $T $op
  run cmd appops set $T $op allow
  run cmd appops get $T $op
done
run am get-standby-bucket $T
run am set-standby-bucket $T 40
run am get-standby-bucket $T
run am set-standby-bucket $T 10
run am get-standby-bucket $T
run 'ps -A -o NAME,RSS | grep -E "deskclock|g34"'
run am compact full $T
sleep 4
run 'ps -A -o NAME,RSS | grep -E "deskclock|g34"'
run am kill $T
sleep 2
run 'ps -A -o NAME,RSS | grep deskclock'
run am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p $T
run input keyevent KEYCODE_HOME
run am force-stop $T
sleep 2
run 'ps -A -o NAME,RSS | grep deskclock'
run settings get global zen_mode
run cmd notification set_dnd priority
sleep 2
run settings get global zen_mode
run cmd notification set_dnd off
sleep 2
run settings get global zen_mode
run cmd game list-modes $P
run cmd game list-configs $P
run dumpsys SurfaceFlinger --timestats -clear
run dumpsys SurfaceFlinger --timestats -enable
run am start -W -n $P/.MainActivity
for i in 1 2 3 4 5 6; do adb shell input swipe 500 1500 500 300 300; adb shell input swipe 500 300 500 1500 300; done
echo "### timestats" >> $out
adb shell dumpsys SurfaceFlinger --timestats -dump > timestats.txt 2>&1
head -40 timestats.txt >> $out
grep -A30 "$P" timestats.txt | head -90 >> $out
run dumpsys SurfaceFlinger --timestats -disable
cat $out
