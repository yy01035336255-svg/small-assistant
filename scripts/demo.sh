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

tap_id() {
  adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1
  adb shell cat /sdcard/ui.xml > /tmp/ui.xml 2>/dev/null
  COORDS=$(python3 - "$1" <<'PY2'
import re, sys
import xml.etree.ElementTree as ET
try:
    tree = ET.parse('/tmp/ui.xml')
except Exception:
    sys.exit(0)
target = sys.argv[1]
for node in tree.getroot().iter('node'):
    rid = node.get('resource-id', '')
    if target in rid:
        m = re.match(r'\[(\d+),(\d+)\]\[(\d+),(\d+)\]', node.get('bounds', ''))
        if m:
            x1, y1, x2, y2 = map(int, m.groups())
            print((x1 + x2) // 2, (y1 + y2) // 2)
            break
PY2
)
  if [ -n "$COORDS" ]; then
    echo "tap id '$1' at $COORDS"
    adb shell input tap $COORDS
  else
    echo "id '$1' not found"
  fi
}

run_in_app() {
  tap_id commandInput
  sleep 1
  adb shell input text "$1"
  sleep 1
  tap_id btnRun
  sleep "$2"
}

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
  FRAME=$(adb shell dumpsys window windows | grep -A 120 -i "smallassistant.app}:" | grep -m1 -E "mFrame=\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]")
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
adb shell dumpsys activity services "$PKG" | grep -i "isForeground" || true
adb shell dumpsys window windows | grep -i "Window{.*smallassistant" | head -4 || true

# the app logs where it placed the bubble; the icon is 56dp inside a 72dp view
adb shell wm size; adb shell wm density
BPOS=$(adb logcat -d -s SmallAssistant:I | grep -o "bubble at [0-9-]*,[0-9-]*" | tail -1 | sed 's/bubble at //')
BDENS=$(adb logcat -d -s SmallAssistant:I | grep -o "density [0-9.]*" | tail -1 | awk '{print int($2)}')
if [ -n "$BPOS" ] && [ -n "$BDENS" ]; then
  BX0=$(echo "$BPOS" | cut -d, -f1); BY0=$(echo "$BPOS" | cut -d, -f2)
  CX=$(( BX0 + 36 * BDENS / 160 )); CY=$(( BY0 + 36 * BDENS / 160 ))
else
  D=$(adb shell wm density | tr -dc '0-9'); [ -z "$D" ] && D=240
  CX=$(( 36 * D / 160 )); CY=$(( 1000 + 36 * D / 160 ))
fi
echo "bubble center: $CX,$CY (logged at $BPOS density $BDENS)"

adb shell screenrecord --time-limit 80 --bit-rate 6000000 /sdcard/demo.mp4 &
REC=$!
sleep 3

# 2) drag the bubble down the screen
adb shell input swipe "$CX" "$CY" $((CX + 180)) $((CY + 600)) 700
sleep 2
CX=$((CX + 180)); CY=$((CY + 600))
echo "bubble moved to: $CX,$CY"

panel_focus() {
  # the panel loses input focus when another app comes to the front: close and reopen it
  adb shell input tap "$CX" "$CY"
  sleep 1
  adb shell input tap "$CX" "$CY"
  sleep 2
}

MODE=panel
# 3) first command through the floating panel
adb shell input tap "$CX" "$CY"
sleep 3
adb shell dumpsys window windows | grep -i "Window{.*smallassistant" | head -4 || true
adb shell input text 'open%ssettings'
sleep 1
adb shell input keyevent 66
sleep 8
if adb shell dumpsys window | grep -i mCurrentFocus | grep -qi settings; then
  echo "PANEL_MODE_OK"
else
  echo "PANEL_MODE_FAILED -> using the in-app command box"
  MODE=box
  adb shell am start -n "$PKG/.MainActivity"
  sleep 3
  run_in_app 'open%ssettings' 8
fi
adb shell dumpsys window | grep -i mCurrentFocus || true

# 4) back
if [ "$MODE" = "panel" ]; then
  panel_focus
  adb shell input text 'back'; sleep 1; adb shell input keyevent 66; sleep 5
else
  adb shell am start -n "$PKG/.MainActivity"; sleep 2; run_in_app 'back' 5
fi
adb shell dumpsys window | grep -i mCurrentFocus || true

# 5) read the screen
if [ "$MODE" = "panel" ]; then
  panel_focus
  adb shell input text 'read%sscreen'; sleep 1; adb shell input keyevent 66; sleep 5
else
  adb shell am start -n "$PKG/.MainActivity"; sleep 2; run_in_app 'read%sscreen' 5
fi

# 6) camera, back lens, take a photo
if [ "$MODE" = "panel" ]; then
  panel_focus
  adb shell input text 'photo%sback'; sleep 1; adb shell input keyevent 66; sleep 14
else
  adb shell am start -n "$PKG/.MainActivity"; sleep 2; run_in_app 'photo%sback' 12
fi
adb shell dumpsys window | grep -i mCurrentFocus || true

adb shell pkill -INT screenrecord || true
sleep 2
wait $REC || true
adb pull /sdcard/demo.mp4 demo.mp4 || true
ls -l demo.mp4 || true
adb logcat -d -s AndroidRuntime:E ActivityManager:W '*:S' | tail -20 || true
