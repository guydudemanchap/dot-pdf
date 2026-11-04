#!/usr/bin/env bash
# Dot Tools on an emulator: open every screen, drive the edge panel, fuzz it, collect
# screenshots, and fail if the app crashed or froze anywhere.
set -u

PKG=app.dottools
APK=tools/build/outputs/apk/debug/tools-debug.apk
OUT=qa
mkdir -p "$OUT"

log() { echo "== $*"; }
shot() { adb exec-out screencap -p > "$OUT/$1.png" 2>/dev/null || true; }
qa() { adb shell am broadcast -n "$PKG/.QaReceiver" "$@" >/dev/null 2>&1 || true; }
open_tool() { adb shell am start -W -n "$PKG/.MainActivity" --es tool "$1" >/dev/null 2>&1 || true; }

adb wait-for-device
# Gesture navigation, like the phone.
adb shell cmd overlay enable com.android.internal.systemui.navbar.gestural >/dev/null 2>&1 || true
adb install -r -g "$APK"
adb shell appops set "$PKG" SYSTEM_ALERT_WINDOW allow
adb shell pm grant "$PKG" android.permission.POST_NOTIFICATIONS >/dev/null 2>&1 || true
adb logcat -c

SIZE=$(adb shell wm size | grep -oE '[0-9]+x[0-9]+' | tail -1)
W=${SIZE%x*}
H=${SIZE#*x}
log "screen ${W}x${H}"

log "home"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 4
shot 00-home
adb shell input swipe $((W / 2)) $((H * 3 / 4)) $((W / 2)) $((H / 4)) 300
sleep 1.5
shot 01-home-scrolled

log "every tool in the app"
for t in COMPASS LEVEL RULER TORCH TIMER STOPWATCH METRONOME TUNER CONVERTER GPS SOUND LIGHT COUNTER; do
  open_tool "$t"
  sleep 2.5
  shot "app-$t"
done

log "tools doing their thing"
open_tool STOPWATCH
qa --es stopwatch start
sleep 1.3
qa --es stopwatch lap
sleep 0.9
qa --es stopwatch lap
sleep 0.8
shot app-STOPWATCH-running
qa --es stopwatch pause
open_tool METRONOME
qa --es metronome on
sleep 2.2
shot app-METRONOME-running
qa --es metronome off
open_tool TIMER
qa --es timer 3
sleep 1.2
shot app-TIMER-running
sleep 3.5
shot app-TIMER-ringing
qa --es timer cancel
sleep 1
shot app-TIMER-after

log "edge panel"
qa --es panel on
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 2.5
adb shell input keyevent KEYCODE_HOME
sleep 2.5
shot panel-00-handle
HY=$((H * 42 / 100))
# A real swipe in from the right edge.
adb shell input swipe $((W - 2)) "$HY" $((W / 3)) "$HY" 280
sleep 2
shot panel-01-swiped
for t in COMPASS RULER TIMER CONVERTER METRONOME TUNER STOPWATCH LEVEL TORCH GPS LIGHT COUNTER SOUND; do
  qa --es tool "$t"
  sleep 1.6
  shot "panel-$t"
done

log "full-height and normal tools, back and forth fast (the old crash)"
for i in 1 2 3 4 5 6 7 8; do
  qa --es tool RULER
  sleep 0.12
  qa --es tool COMPASS
  sleep 0.2
  qa --es tool CONVERTER
  sleep 0.09
  qa --es tool TIMER
  sleep 0.15
done
sleep 1
shot panel-02-after-switching

log "metronome running behind the panel"
qa --es tool METRONOME
qa --es metronome on
sleep 1.5
qa --es close 1
sleep 1.2
shot panel-03-closed-beating
qa --es metronome off

log "Back closes the panel"
qa --es open 1
sleep 1.5
adb shell input keyevent KEYCODE_BACK
sleep 1.5
shot panel-04-after-back

log "random taps inside the open panel"
qa --es open 1
sleep 1.5
for t in RULER TIMER CONVERTER STOPWATCH METRONOME COUNTER; do
  qa --es tool "$t"
  sleep 0.8
  for i in $(seq 1 25); do
    X=$((W * 30 / 100 + RANDOM % (W * 68 / 100)))
    Y=$((H * 8 / 100 + RANDOM % (H * 84 / 100)))
    if (( RANDOM % 3 == 0 )); then
      adb shell input swipe "$X" "$Y" $((X + RANDOM % 200 - 100)) $((Y + RANDOM % 200 - 100)) 120 >/dev/null 2>&1
    else
      adb shell input tap "$X" "$Y" >/dev/null 2>&1
    fi
  done
  # Anything the taps started (a share sheet, settings), come back home.
  adb shell input keyevent KEYCODE_HOME
  sleep 0.5
  qa --es open 1
  sleep 0.8
done
shot panel-05-after-fuzz
qa --es metronome off
qa --es timer cancel

log "monkey in the app"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
adb shell monkey -p "$PKG" --pct-syskeys 0 --pct-appswitch 2 --throttle 20 -s 42 \
  --ignore-security-exceptions -v 5000 > "$OUT/monkey.txt" 2>&1 || true
tail -5 "$OUT/monkey.txt"
qa --es metronome off
qa --es timer cancel

log "results"
sleep 2
adb logcat -d -b crash > "$OUT/crash.txt" 2>&1 || true
adb logcat -d > "$OUT/logcat.txt" 2>&1 || true
adb shell run-as "$PKG" cat files/last_crash.txt > "$OUT/last_crash.txt" 2>/dev/null || true
adb shell dumpsys activity processes > /dev/null 2>&1 || true

PROBLEMS=0
if grep -q "Process: $PKG" "$OUT/crash.txt"; then
  echo "!! The app crashed:"
  grep -A 40 "Process: $PKG" "$OUT/crash.txt" | head -160
  PROBLEMS=1
fi
if grep -q "ANR in $PKG" "$OUT/logcat.txt"; then
  echo "!! The app froze (ANR):"
  grep -A 20 "ANR in $PKG" "$OUT/logcat.txt" | head -60
  PROBLEMS=1
fi
if grep -q "// CRASH: $PKG" "$OUT/monkey.txt"; then
  echo "!! Monkey found a crash:"
  grep -A 30 "// CRASH" "$OUT/monkey.txt" | head -80
  PROBLEMS=1
fi
if [ -s "$OUT/last_crash.txt" ]; then
  echo "!! In-app crash report:"
  head -60 "$OUT/last_crash.txt"
  PROBLEMS=1
fi
ls -1 "$OUT" | head -80
if [ "$PROBLEMS" = "1" ]; then exit 1; fi
echo "No crashes, no freezes."
