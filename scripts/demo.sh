#!/usr/bin/env bash
# Real scenario on the CI emulator, recorded with screenrecord.
set -x
APK="${1:-apk/app-debug.apk}"
PKG=com.smallassistant.app
SVC="$PKG/$PKG.AssistantAccessibilityService"
RUN="$PKG/.OverlayService"

adb install -r "$APK"
adb shell settings put secure enabled_accessibility_services "$SVC"
adb shell settings put secure accessibility_enabled 1
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
adb shell pm grant "$PKG" android.permission.CAMERA || true
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO || true
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
sleep 2
adb logcat -c || true

adb shell dumpsys accessibility | grep -i -m2 smallassistant || true

adb shell am start -n "$PKG/.MainActivity"
sleep 5
adb shell am start-foreground-service -n "$RUN"
sleep 5
adb shell dumpsys activity services "$PKG" | grep -i overlay || true
adb shell dumpsys window windows | grep -i smallassistant || true

adb shell screenrecord --time-limit 70 --bit-rate 6000000 /sdcard/demo.mp4 &
REC=$!
sleep 3

# ---- 1) drag the floating bubble to another spot
FRAME=$(adb shell dumpsys window windows | grep -A 40 -i "Window{.*smallassistant" | grep -m1 -o "mFrame=\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]")
if [ -n "$FRAME" ]; then
  COORDS=$(echo "$FRAME" | tr -dc '0-9,][' | sed 's/\]\[/,/; s/[][=]//g')
  X1=$(echo "$COORDS" | cut -d, -f1); Y1=$(echo "$COORDS" | cut -d, -f2)
  X2=$(echo "$COORDS" | cut -d, -f3); Y2=$(echo "$COORDS" | cut -d, -f4)
  CX=$(( (X1 + X2) / 2 )); CY=$(( (Y1 + Y2) / 2 ))
else
  D=$(adb shell wm density | tr -dc '0-9'); [ -z "$D" ] && D=440
  CX=$(( 48 * D / 160 )); CY=$(( 416 * D / 160 ))
fi
echo "bubble center: $CX,$CY"
adb shell input swipe "$CX" "$CY" $((CX + 200)) $((CY + 700)) 700
sleep 2

# ---- 2) open Settings by voice-style command
adb shell am start-foreground-service -a "$PKG.RUN_COMMAND" -n "$RUN" --es command "open settings"
sleep 7
adb shell dumpsys window | grep -i mCurrentFocus || true

# ---- 3) go back
adb shell am start-foreground-service -a "$PKG.RUN_COMMAND" -n "$RUN" --es command "back"
sleep 5
adb shell dumpsys window | grep -i mCurrentFocus || true

# ---- 4) camera, back lens, take a photo
adb shell am start-foreground-service -a "$PKG.RUN_COMMAND" -n "$RUN" --es command "photo back"
sleep 12
adb shell dumpsys window | grep -i mCurrentFocus || true

# ---- 5) read the screen out loud
adb shell am start-foreground-service -a "$PKG.RUN_COMMAND" -n "$RUN" --es command "read screen"
sleep 6

adb shell pkill -INT screenrecord || true
sleep 2
wait $REC || true
adb pull /sdcard/demo.mp4 demo.mp4 || true
ls -l demo.mp4 || true
adb logcat -d -s AndroidRuntime:E ActivityManager:W *:S | tail -40 || true
