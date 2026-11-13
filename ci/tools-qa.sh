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

# ---------------------------------------------------------------- finding things on screen
# Reads the screen the way a screen reader does and finds a piece of text on it.
ui_dump() {
  for i in 1 2 3; do
    adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1 && adb shell cat /sdcard/ui.xml 2>/dev/null | sed 's/>/>\n/g' > "$OUT/ui.xml" && [ -s "$OUT/ui.xml" ] && return 0
    sleep 1
  done
  return 1
}
has_text() { ui_dump && grep -qF -e "text=\"$1\"" -e "content-desc=\"$1\"" "$OUT/ui.xml"; }
center_of() {
  ui_dump || return 1
  local b
  b=$( { grep -F "text=\"$1\"" "$OUT/ui.xml"; grep -F "content-desc=\"$1\"" "$OUT/ui.xml"; } | head -1 | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' | grep -oE '[0-9]+' | tr '\n' ' ')
  [ -n "$b" ] || return 1
  set -- $b
  echo "$(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))"
}
tap_text() { local c; c=$(center_of "$1") || { echo "   (no \"$1\" on screen)"; return 1; }; echo "   tap \"$1\" at $c"; adb shell input tap $c; }
hold_text() { local c; c=$(center_of "$1") || { echo "   (no \"$1\" on screen)"; return 1; }; adb shell input swipe $c $c "${2:-1700}"; }
CHAMBER_FAIL=0
expect() { if has_text "$1"; then echo "   ok: $2"; else echo "!! $2 (expected \"$1\" on screen)"; CHAMBER_FAIL=1; fi; }
expect_not() { if has_text "$1"; then echo "!! $2 (\"$1\" should not be on screen)"; CHAMBER_FAIL=1; else echo "   ok: $2"; fi; }
to_morse() {
  # Through another tool first, so the Morse box always starts empty.
  open_tool COUNTER
  sleep 1
  open_tool TORCH
  sleep 2
  to_bottom
}
# Scrolls to the end of a screen, whatever its length.
to_bottom() {
  for i in 1 2 3; do
    adb shell input swipe $((W / 2)) $((H * 3 / 4)) $((W / 2)) $((H / 5)) 300
    sleep 0.6
  done
  sleep 0.8
}
# Puts a message in the Morse box. (Typing through adb lands on whatever has keyboard focus,
# which on the emulator is the Back button, so the debug build takes the text directly.)
type_message() {
  qa --es morse "$1"
  sleep 1.2
}

log "first launch: the one-time chamber setup"
qa --es chamber qa
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 4
shot 00-setup
expect "HOLD TO SEAL" "the first launch offers the one-time setup"
type_message "HE_IS_ALIVE"
hold_text "HOLD TO SEAL" 2200
sleep 9
shot 00b-sealed
expect "MOVE IN" "sealing at setup opens the new chamber"
qa --es chamber lock
sleep 1.5
adb shell input keyevent KEYCODE_HOME
sleep 1
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 2.5
expect_not "HOLD TO SEAL" "the setup never appears again"


log "home"
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 4
shot 00-home
adb shell input swipe $((W / 2)) $((H * 3 / 4)) $((W / 2)) $((H / 4)) 300
sleep 1.5
shot 01-home-scrolled

log "every tool in the app"
for t in COMPASS LEVEL RULER TORCH TIMER STOPWATCH METRONOME TUNER CONVERTER GPS TRAIL SUN SOUND LIGHT COUNTER; do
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

panel_up() { adb shell dumpsys window windows 2>/dev/null | grep -q "Dot Tools panel"; }
# Waits for the panel window; prints how long it took. Fails after 15 s.
wait_panel() {
  local t0=$(date +%s%N)
  for i in $(seq 1 60); do
    if panel_up; then
      echo "   panel window up after $(( ($(date +%s%N) - t0) / 1000000 )) ms"
      sleep 1.4
      return 0
    fi
    sleep 0.25
  done
  echo "!! the panel window never appeared"
  PANEL_FAIL=1
  return 1
}
wait_closed() {
  for i in $(seq 1 40); do panel_up || return 0; sleep 0.25; done
  return 1
}
PANEL_FAIL=0

log "torch: the Morse card scrolled into view"
open_tool TORCH
sleep 2
adb shell input swipe $((W / 2)) $((H * 3 / 4)) $((W / 2)) $((H / 5)) 400
sleep 1.5
shot app-TORCH-morse

log "trail: a real walk fed through the emulator's GPS"
qa --es place "WELL,27.98920,86.92610"
open_tool TRAIL
sleep 2
adb emu geo fix 86.92500 27.98800 >/dev/null 2>&1 || true
sleep 3
shot trail-00-before
qa --es trail start
sleep 2
LAT=2798800
LON=8692500
for i in $(seq 1 16); do
  LAT=$((LAT + 18 + (i % 3) * 6))
  LON=$((LON + 26 - (i % 4) * 14))
  adb emu geo fix "${LON:0:2}.${LON:2}" "${LAT:0:2}.${LAT:2}" >/dev/null 2>&1 || true
  sleep 2.3
done
sleep 2
shot trail-01-recording
if has_text "BACK TO START"; then echo "   ok: the trail knows the way back"; else echo "!! the trail recorded nothing from the GPS"; CHAMBER_FAIL=1; fi
qa --es trail stop
sleep 1.5
shot trail-02-stopped
open_tool SUN
sleep 4
shot sun-00
adb shell input swipe $((W / 2)) $((H * 3 / 4)) $((W / 2)) $((H / 4)) 400
sleep 1.5
shot sun-01-scrolled

log "torch: tapping Morse on the key"
to_morse
tap_text "TAP"
sleep 1.2
to_bottom
key_at=$(center_of "Morse key. Tap for a dot, press longer for a dash.")
if [ -n "$key_at" ]; then
  set -- $key_at
  for letter in "..." "---" "..."; do
    for (( k=0; k<${#letter}; k++ )); do
      if [ "${letter:$k:1}" = "." ]; then adb shell input tap $1 $2; else adb shell input swipe $1 $2 $1 $2 520; fi
      sleep 0.2
    done
    sleep 1.4
  done
fi
sleep 1
shot torch-tap-sos
# The letters appear one by one under the message; a lone "O" is only ever there.
if has_text "O"; then echo "   ok: tapping · · · – – – · · · on the key spells SOS"; else echo "!! tapping on the Morse key didn't spell SOS"; CHAMBER_FAIL=1; fi
tap_text "TYPE"
sleep 1

log "chamber: holding Flash message never shows anything about a chamber"
to_morse
shot chamber-00a-morse-box
type_message "HE_IS_DEAD"
hold_text "FLASH MESSAGE" 1400
sleep 2.5
shot chamber-01-held
expect_not "NEW CHAMBER" "holding Flash message offers nothing"
expect_not "MOVE IN" "held with another phrase, nothing opens"
tap_text "STOP" >/dev/null 2>&1 || true
sleep 1

log "chamber: held or pressed, the right key opens it"
to_morse
type_message "HE_IS_ALIVE"
hold_text "FLASH MESSAGE" 1400
sleep 3
shot chamber-02-open
expect "MOVE IN" "held with the key, it opens, the same as a press"

log "chamber: contents and every viewer"
qa --es chamber fill
sleep 6
qa --es chamber list
sleep 1.5
shot chamber-03-list
qa --es chamber PHOTO
sleep 3
shot chamber-04-photo
adb shell input swipe $((W * 4 / 5)) $((H / 2)) $((W / 5)) $((H / 2)) 250
sleep 2
shot chamber-04b-photo-swiped
if has_text "2/5"; then echo "   ok: swiping moves to the next photo"; else echo "!! swiping didn't move to the next photo"; CHAMBER_FAIL=1; fi

log "chamber: a sealed video plays, pauses and plays again"
qa --es chamber VIDEO
sleep 2.5
shot chamber-04v-video-playing
if has_text "Pause"; then echo "   ok: the video plays, with a pause button"; else echo "!! the video didn't start, or has no pause button"; CHAMBER_FAIL=1; fi
tap_text "Pause"
sleep 1.5
shot chamber-04w-video-paused
if has_text "Play"; then echo "   ok: pause works"; else echo "!! pause didn't pause"; CHAMBER_FAIL=1; fi
tap_text "Play"
sleep 1.5
if has_text "Pause"; then echo "   ok: and it plays again"; else echo "!! it didn't play again"; CHAMBER_FAIL=1; fi

log "chamber: turning the phone turns the viewer; the rest stays upright"
wide() { python3 -c "import struct,sys; d=open(sys.argv[1],'rb').read(24); w,h=struct.unpack('>II',d[16:24]); sys.exit(0 if w>h else 1)" "$1"; }
adb shell settings put system accelerometer_rotation 0
adb shell settings put system user_rotation 1
sleep 3
shot chamber-04x-video-sideways
if wide "$OUT/chamber-04x-video-sideways.png"; then echo "   ok: the video turns sideways"; else echo "!! the video stayed upright"; CHAMBER_FAIL=1; fi
if has_text "Move out"; then echo "!! sideways, the controls didn't get out of the way"; CHAMBER_FAIL=1; else echo "   ok: sideways it fills the screen"; fi
adb shell input tap $((H / 6)) $((W / 2))
sleep 1.5
shot chamber-04y-video-sideways-controls
if has_text "Pause" || has_text "Play"; then echo "   ok: a tap brings the controls back"; else echo "!! a tap didn't bring the controls back"; CHAMBER_FAIL=1; fi
adb shell input keyevent KEYCODE_BACK
sleep 2
shot chamber-04z-list-upright
if wide "$OUT/chamber-04z-list-upright.png"; then echo "!! the list turned sideways too"; CHAMBER_FAIL=1; else echo "   ok: back in the list, it's upright again"; fi
adb shell settings put system user_rotation 0
sleep 1.5

log "chamber: a sealed video shrinks in place"
qa --es chamber VIDEO
sleep 2.5
before=$(ui_dump && grep -o 'text="[0-9.]* [KMG]B · [^"]*"' "$OUT/ui.xml" | head -1)
echo "   before: $before"
tap_text "SHRINK"
sleep 3
shot chamber-04s-shrink
if has_text "HOLD TO SHRINK"; then echo "   ok: Shrink opens, with sizes before and after"; else echo "!! Shrink didn't open"; CHAMBER_FAIL=1; fi
tap_text "SMALLEST"
sleep 1.5
shot chamber-04t-shrink-smallest
if c=$(center_of "HOLD TO SHRINK"); then adb shell input swipe $c $c 1700; fi
shrunk=""
for i in $(seq 1 60); do
  sleep 2
  ui_dump >/dev/null 2>&1 || continue
  if grep -q 'text="SAVED ' "$OUT/ui.xml"; then shrunk=yes; break; fi
  if grep -q "text=\"COULDN'T SHRINK" "$OUT/ui.xml"; then break; fi
  if grep -q 'text="[0-9]*%"' "$OUT/ui.xml" && [ $i = 3 ]; then shot chamber-04u-shrinking; fi
done
shot chamber-04v2-shrunk
after=$(ui_dump && grep -o 'text="[0-9.]* [KMG]B · [^"]*"' "$OUT/ui.xml" | head -1)
echo "   after: $after"
if [ "$shrunk" = yes ]; then echo "   ok: the video was made smaller and sealed in its place"; else echo "!! the video wasn't made smaller"; CHAMBER_FAIL=1; fi
adb logcat -d 2>/dev/null | grep -E "DotShrink|TransformerInternal|ExportException|Caused by|MediaMuxer|CCodec.*rror" | tail -60 | sed 's/^/   log: /' 
qa --es chamber VIDEO
sleep 3
if has_text "Pause"; then echo "   ok: the smaller video plays"; else echo "!! the smaller video doesn't play"; CHAMBER_FAIL=1; fi
qa --es chamber list
sleep 1.5

log "chamber: the camera takes a photo straight in"
adb shell pm grant "$PKG" android.permission.CAMERA >/dev/null 2>&1 || true
adb shell pm grant "$PKG" android.permission.RECORD_AUDIO >/dev/null 2>&1 || true
qa --es chamber camera
sleep 6
shot chamber-04c-camera
tap_text "Take photo"
sleep 5
shot chamber-04d-camera-taken
qa --es chamber list
sleep 1.5
if has_text "06"; then echo "   ok: the photo from the camera is in the chamber"; else echo "!! the camera's photo didn't arrive"; CHAMBER_FAIL=1; fi

log "chamber: a voice note"
qa --es chamber voice
sleep 2
tap_text "Record"
sleep 4
shot chamber-04e-recording
tap_text "Stop recording"
sleep 3
shot chamber-04f-recorded
qa --es chamber list
sleep 1.5
shot chamber-04g-list-after
if has_text "AUDIO"; then echo "   ok: the voice note is in the chamber"; else echo "   (no voice note: the emulator has no microphone)"; fi

log "chamber: choosing several"
qa --es chamber list
sleep 1.5
c=$(center_of "IMG_2042.jpg") || c=""
if [ -n "$c" ]; then
  set -- $c
  adb shell input swipe $1 $2 $1 $2 900
  sleep 0.8
  set -- $(center_of "IMG_2041.jpg")
  [ -n "${1:-}" ] && adb shell input tap $1 $2
  sleep 1.2
  shot chamber-04h-selecting
  if has_text "SELECTED"; then echo "   ok: holding a photo starts choosing several"; else echo "!! holding a photo didn't start choosing"; CHAMBER_FAIL=1; fi
  adb shell input keyevent KEYCODE_BACK
  sleep 1
else
  echo "   (photo tiles not found by name)"
fi
qa --es chamber pdf
sleep 4
shot chamber-05-pdf
qa --es chamber txt
sleep 2.5
shot chamber-06-text
qa --es chamber note
sleep 2.5
shot chamber-07-note
qa --es chamber settings
sleep 2
shot chamber-08-settings
adb shell input swipe $((W / 2)) $((H * 3 / 4)) $((W / 2)) $((H / 5)) 400
sleep 1.5
shot chamber-09-settings-scrolled
qa --es chamber list
sleep 1.5

log "chamber: Lock goes back to the torch, and only the phrase reopens it"
tap_text "Lock chamber"
sleep 2.5
shot chamber-10-locked
expect_not "MOVE IN" "Lock closes the chamber"
to_morse
type_message "HE_IS_DEAD"
tap_text "FLASH MESSAGE"
sleep 2.5
expect_not "MOVE IN" "a different phrase opens nothing"
adb shell input keyevent KEYCODE_HOME
sleep 1
to_morse
type_message "HE_IS_ALIVE"
tap_text "FLASH MESSAGE"
sleep 4
shot chamber-11-reopened
expect "MOVE IN" "the phrase opens the chamber again, with its contents"
if has_text "06"; then echo "   ok: all six photos are still inside"; else echo "!! the reopened chamber lost its contents"; CHAMBER_FAIL=1; fi

log "chamber: leaving the app locks it"
adb shell input keyevent KEYCODE_HOME
sleep 2
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 2.5
shot chamber-12-after-leaving
expect_not "MOVE IN" "leaving the app locks the chamber"
adb shell "run-as $PKG sh -c 'cat no_backup/c/* 2>/dev/null'" < /dev/null > "$OUT/chamber-raw.bin" 2>/dev/null || true
echo "   chamber files hold $(wc -c < "$OUT/chamber-raw.bin") bytes"
if grep -aq "Meet at the well\|route notes\|IMG_20\|Sealed document\|JFIF" "$OUT/chamber-raw.bin"; then
  echo "!! something readable was found in the chamber's files"; CHAMBER_FAIL=1
else
  echo "   ok: nothing readable in the chamber's files on disk"
fi
[ "$(wc -c < "$OUT/chamber-raw.bin")" -gt 100000 ] || { echo "!! the chamber's files weren't there to inspect"; CHAMBER_FAIL=1; }
rm -f "$OUT/chamber-raw.bin"
adb shell "run-as $PKG ls -la no_backup/c" < /dev/null > "$OUT/chamber-files.txt" 2>&1 || true
qa --es chamber lock
adb shell input keyevent KEYCODE_HOME
sleep 1

if [ "${QUICK:-false}" = "true" ]; then
  echo "== quick run: stopping after the chamber"
  adb logcat -d > "$OUT/logcat.txt" 2>&1 || true
  grep -E "AndroidRuntime|DotRoute" "$OUT/logcat.txt" | tail -300 > "$OUT/app-log.txt" || true
  [ "$CHAMBER_FAIL" = "1" ] && exit 1
  exit 0
fi

log "edge panel"
qa --es panel on
adb shell am start -W -n "$PKG/.MainActivity" >/dev/null
sleep 2.5
adb shell input keyevent KEYCODE_HOME
sleep 3
shot panel-00-handle
HY=$((H * 42 / 100))

# The emulator does heavy background work after boot (system GC pauses of many seconds);
# give it a chance to calm down so a dropped touch isn't mistaken for a bug.
settle() {
  for i in $(seq 1 40); do
    LOAD=$(adb shell cat /proc/loadavg 2>/dev/null | cut -d' ' -f1)
    awk "BEGIN { exit !($LOAD < 3.0) }" && return 0
    sleep 2
  done
  echo "   (emulator still busy: load $LOAD)"
}

log "a real swipe in from the right edge (first open)"
settle
adb shell input swipe $((W - 2)) "$HY" $((W / 3)) "$HY" 280
if ! wait_panel; then
  # Only retry if the system was visibly stalled; a second miss is a real failure.
  if grep -q "WaitForGcToComplete\|Application Not Responding" <(adb logcat -d -t 400 2>/dev/null); then
    echo "   the first swipe was lost while the emulator was stalled; trying once more"
    PANEL_FAIL=0
    settle
    adb shell input swipe $((W - 2)) "$HY" $((W / 3)) "$HY" 280
    wait_panel
  fi
fi
if panel_up; then
  sleep 1.5
  if panel_up; then echo "   swipe: the panel opened and stayed open"; else echo "!! swipe: the panel opened, then closed by itself"; PANEL_FAIL=1; fi
fi
shot panel-01-swiped
panel_up || { qa --es open 1; wait_panel; }

log "every tool in the panel"
for t in COMPASS RULER TIMER CONVERTER METRONOME TUNER STOPWATCH LEVEL TORCH GPS TRAIL SUN LIGHT COUNTER SOUND; do
  qa --es tool "$t"
  sleep 2.4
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
sleep 2
shot panel-02-after-switching
panel_up && echo "   still open after fast switching" || { echo "!! the panel closed during fast switching"; PANEL_FAIL=1; }

log "Back closes the panel"
adb shell input keyevent KEYCODE_BACK
if wait_closed; then echo "   Back closed it"; else echo "!! Back did not close the panel"; PANEL_FAIL=1; fi
shot panel-03-after-back

log "a second swipe (warm)"
adb shell input swipe $((W - 2)) "$HY" $((W / 3)) "$HY" 220
wait_panel
shot panel-04-second-swipe

log "a tap outside closes it"
adb shell input tap $((W / 12)) $((H / 2))
if wait_closed; then echo "   tap outside closed it"; else echo "!! a tap outside did not close the panel"; PANEL_FAIL=1; fi

log "metronome beating on the handle"
qa --es tool METRONOME
qa --es metronome on
sleep 1.5
shot panel-05-handle-beating
qa --es metronome off

log "random taps inside the open panel"
for t in RULER TIMER CONVERTER STOPWATCH METRONOME COUNTER; do
  qa --es tool "$t"
  panel_up || { qa --es open 1; wait_panel; }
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
  sleep 0.6
done
shot panel-06-after-fuzz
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
grep -E "AndroidRuntime|app\.dottools|ActivityTaskManager.*dottools|Config changes" "$OUT/logcat.txt" | tail -400 > "$OUT/app-log.txt" || true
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
if [ "$CHAMBER_FAIL" = "1" ]; then
  echo "!! The chamber or the trail didn't behave (see the lines marked !! above)."
  PROBLEMS=1
fi
if [ "$PANEL_FAIL" = "1" ]; then
  echo "!! The edge panel didn't behave (see above). Its decisions:"
  grep "DotPanel" "$OUT/logcat.txt" | tail -40
  PROBLEMS=1
fi
grep "DotPanel" "$OUT/logcat.txt" > "$OUT/panel-decisions.txt" || true
if [ -s "$OUT/last_crash.txt" ]; then
  echo "!! In-app crash report:"
  head -60 "$OUT/last_crash.txt"
  PROBLEMS=1
fi
ls -1 "$OUT" | head -80
if [ "$PROBLEMS" = "1" ]; then exit 1; fi
echo "No crashes, no freezes."
