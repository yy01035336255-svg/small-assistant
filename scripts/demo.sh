#!/usr/bin/env bash
# Runs a real scenario on the CI emulator and records the screen.
set -x
APK="${1:-apk/app-debug.apk}"
PKG=com.smallassistant.app
SVC="$PKG/$PKG.AssistantAccessibilityService"
OUT=demo.mp4

adb install -r "$APK"
adb shell settings put secure enabled_accessibility_services "$SVC"
adb shell settings put secure accessibility_enabled 1
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
adb shell pm grant "$PKG" android.permission.CAMERA || true
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO || true
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS || true

sleep 2
adb shell dumpsys accessibility | grep -i -m3 "smallassistant" || true

adb shell am start -n "$PKG/.MainActivity"
sleep 5
adb shell am start-foreground-service -n "$PKG/.OverlayService"
sleep 5
adb shell dumpsys window | grep -i mCurrentFocus || true

adb shell screenrecord --time-limit 70 --bit-rate 6000000 /sdcard/demo.mp4 &
REC=$!
sleep 3

DENSITY=$(adb shell wm density | tr -dc '0-9')
[ -z "$DENSITY" ] && DENSITY=440
BX=$(( (12 + 36) * DENSITY / 160 ))
BY=$(( (380 + 36) * DENSITY / 160 ))

# 1) drag the floating bubble
adb shell input swipe "$BX" "$BY" $((BX + 120)) $((BY + 420)) 600
sleep 2

# 2) open the panel and say: open settings
adb shell am start-foreground-service -a com.smallassistant.app.SHOW_PANEL -n "$PKG/.OverlayService"
sleep 3
adb shell input text 'open%ssettings'
sleep 1
adb shell input keyevent 66
sleep 6
adb shell dumpsys window | grep -i mCurrentFocus || true

# 3) go back
adb shell am start-foreground-service -a com.smallassistant.app.SHOW_PANEL -n "$PKG/.OverlayService"
sleep 2
adb shell input text 'back'
sleep 1
adb shell input keyevent 66
sleep 4

# 4) camera: back lens, take a photo
adb shell am start-foreground-service -a com.smallassistant.app.SHOW_PANEL -n "$PKG/.OverlayService"
sleep 2
adb shell input text 'photo%sback'
sleep 1
adb shell input keyevent 66
sleep 8
adb shell dumpsys window | grep -i mCurrentFocus || true

# 5) read the screen
adb shell am start-foreground-service -a com.smallassistant.app.SHOW_PANEL -n "$PKG/.OverlayService"
sleep 2
adb shell input text 'read%sscreen'
sleep 1
adb shell input keyevent 66
sleep 5

wait $REC || true
adb pull /sdcard/demo.mp4 "$OUT"
ls -l "$OUT"
