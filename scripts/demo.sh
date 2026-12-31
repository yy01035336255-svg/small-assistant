#!/usr/bin/env bash
# Real scenario on the CI emulator, driven by real taps, recorded with screenrecord.
set -x
APK="${1:-apk/app-debug.apk}"
PKG=com.smallassistant.app
SVC="$PKG/$PKG.AssistantAccessibilityService"

adb install -r "$APK"
adb shell settings put secure enabled_accessibility_services "$SVC"
adb shell settings put secure accessibility_enabled 1
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
adb shell pm grant "$PKG" android.permission.CAMERA || true
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO || true
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true
sleep 2
adb logcat -c || true
adb shell appops get "$PKG" SYSTEM_ALERT_WINDOW || true
adb shell dumpsys accessibility | grep -i -m2 smallassistant || true

tap_text() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb shell cat /sdcard/ui.xml > /tmp/ui.xml 2>/dev/null
  COORDS=$(python3 - "$1" <<'PY'
import re, sys
try:
    xml = open('/tmp/ui.xml', encoding='utf-8', errors='ignore').read()
except Exception:
    sys.exit(0)
target = sys.argv[1]
for m in re.finditer(r'text="([^"]*)"[^>]*bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', xml):
    if target in m.group(1):
        x1, y1, x2, y2 = map(int, m.groups()[1:])
        print((x1 + x2) // 2, (y1 + y2) // 2)
        break
PY
)
  if [ -n "$COORDS" ]; then
    echo "tap '$1' at $COORDS"
    adb shell input tap $COORDS
  else
    echo "text '$1' not found on screen"
  fi
}

bubble_center() {
  FRAME=$(adb shell dumpsys window windows | grep -A 40 -i "Window{.*smallassistant" | grep -m1 -o "mFrame=\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]")
  if [ -n "$FRAME" ]; then
    echo "$FRAME" | tr -dc '0-9,][' | sed 's/\]\[/,/; s/[][=]//g'
  fi
}

type_command() {
  adb shell input text "$1"
  sleep 1
  adb shell input keyevent 66
}

adb shell am start -n "$PKG/.MainActivity"
sleep 5

# 1) start the assistant with the real button
tap_text "تشغيل المساعد"
sleep 6
adb shell dumpsys activity services "$PKG" | grep -i overlay || true
adb shell dumpsys window windows | grep -i "smallassistant" | head -5 || true

BC=$(bubble_center)
if [ -z "$BC" ]; then
  D=$(adb shell wm density | tr -dc '0-9'); [ -z "$D" ] && D=440
  BC="$(( 48 * D / 160 )),$(( 416 * D / 160 ))"
fi
X1=$(echo "$BC" | cut -d, -f1); Y1=$(echo "$BC" | cut -d, -f2)
X2=$(echo "$BC" | cut -d, -f3); Y2=$(echo "$BC" | cut -d, -f4)
if [ -n "$X2" ] && [ -n "$Y2" ]; then
  CX=$(( (X1 + X2) / 2 )); CY=$(( (Y1 + Y2) / 2 ))
else
  CX=$X1; CY=$Y1
fi
echo "bubble center: $CX,$CY"

adb shell screenrecord --time-limit 70 --bit-rate 6000000 /sdcard/demo.mp4 &
REC=$!
sleep 3

# 2) drag the bubble down the screen
adb shell input swipe "$CX" "$CY" $((CX + 180)) $((CY + 620)) 700
sleep 2
CX=$((CX + 180)); CY=$((CY + 620))

# 3) open the panel and say: open settings
adb shell input tap "$CX" "$CY"
sleep 3
type_command 'open%ssettings'
sleep 7
adb shell dumpsys window | grep -i mCurrentFocus || true

# 4) back
type_command 'back'
sleep 5
adb shell dumpsys window | grep -i mCurrentFocus || true

# 5) read the screen
type_command 'read%sscreen'
sleep 5

# 6) camera, back lens, take a photo
type_command 'photo%sback'
sleep 12
adb shell dumpsys window | grep -i mCurrentFocus || true

adb shell pkill -INT screenrecord || true
sleep 2
wait $REC || true
adb pull /sdcard/demo.mp4 demo.mp4 || true
ls -l demo.mp4 || true
adb logcat -d -s AndroidRuntime:E ActivityManager:W '*:S' | tail -20 || true
