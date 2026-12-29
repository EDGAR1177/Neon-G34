adb install -r testgame/build/outputs/apk/game/debug/testgame-game-debug.apk
G=com.neonx.testgame
run() { echo "===== $*"; adb shell "$*" 2>&1; echo "[saida $?]"; }
run "cmd game set --fps 60 $G"
run "cmd game list-modes $G"
run "cmd game list-configs $G"
sleep 40
adb reboot
sleep 15
adb wait-for-device
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; sleep 5; done
sleep 30
echo APOS-REINICIO
run "cmd game list-modes $G"
run "cmd game list-configs $G"
run "cmd game mode custom $G"
run "cmd game list-modes $G"
run "cmd game reset $G"
run "cmd game mode standard $G"
run "cmd game list-modes $G"
run "cmd game list-configs $G"
