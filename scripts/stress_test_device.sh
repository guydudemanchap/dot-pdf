#!/usr/bin/env bash
# Nothing Phone (4a) / Android 16 ADB Stress Test & 120Hz Smoothness Harness
# Covers all 4 modules:
#   1. :tools   (app.dottools) — Unified Side Edge Capsule Stash & Portal + Edge Panel tools
#   2. :glyph4a (app.glyph4a)  — 6-zone 63-LED Glyph Bar app & cross-feature collision
#   3. :wall    (com.dot.wall) — Dot Wall live wallpaper preview & rotation
#   4. :app     (app.dotpdf)   — Dot PDF reader launch, rotation & resume
set -euo pipefail

TOOLS_PKG="app.dottools"
GLYPH_PKG="app.glyph4a"
WALL_PKG="com.dot.wall"
PDF_PKG="app.dotpdf"

TOOLS_APK="${TOOLS_APK:-tools/build/outputs/apk/debug/tools-debug.apk}"
GLYPH_APK="${GLYPH_APK:-glyph4a/build/outputs/apk/debug/glyph4a-debug.apk}"
WALL_APK="${WALL_APK:-wall/build/outputs/apk/debug/wall-debug.apk}"
PDF_APK="${PDF_APK:-app/build/outputs/apk/debug/app-debug.apk}"
OUT_DIR="${OUT_DIR:-stress_report}"
mkdir -p "$OUT_DIR"

log() { printf '\n==> %s\n' "$*"; }
fail() { printf 'FAIL: %s\n' "$*" >&2; exit 1; }

qa() {
  adb shell am broadcast -n "$TOOLS_PKG/.QaReceiver" "$@" >/dev/null
}

count_windows_matching() {
  local title="$1"
  adb shell dumpsys window windows | grep -c "Window{.*$title}" || true
}

window_has_not_focusable() {
  local title="$1"
  adb shell dumpsys window windows | awk -v pat="Window\\{.*${title}\\}" '
    $0 ~ pat { in_win = 1; next }
    /Window\{/ { in_win = 0 }
    in_win && /NOT_FOCUSABLE/ { found = 1 }
    END { exit(found ? 0 : 1) }
  '
}

log "Checking connected ADB device"
adb get-state >/dev/null 2>&1 || fail "No Android device/emulator connected via adb."
adb devices -l

for apk in "$TOOLS_APK" "$GLYPH_APK" "$WALL_APK" "$PDF_APK"; do
  [ -f "$apk" ] || fail "Missing $apk — run ./gradlew assembleDebug first."
done

log "Installing all 4 debug APKs & granting overlay/notification permissions"
adb install -r -g "$TOOLS_APK"
adb install -r -g "$GLYPH_APK"
adb install -r -g "$WALL_APK"
adb install -r -g "$PDF_APK"
adb shell appops set "$TOOLS_PKG" SYSTEM_ALERT_WINDOW allow
adb shell pm grant "$TOOLS_PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true
adb shell pm grant "$GLYPH_PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true

adb logcat -c
for pkg in "$TOOLS_PKG" "$GLYPH_PKG" "$WALL_PKG" "$PDF_PKG"; do
  adb shell dumpsys gfxinfo "$pkg" reset >/dev/null 2>&1 || true
done

log "Starting Unified Side Edge Capsule (PanelService)"
adb shell am start -W -n "$TOOLS_PKG/.MainActivity" >/dev/null
qa --es panel on
sleep 1.5
adb shell input keyevent KEYCODE_HOME
sleep 1.5

HANDLE_COUNT="$(count_windows_matching 'Dot Tools handle')"
LEGACY_PILL_COUNT="$(count_windows_matching 'Dot Pill')"
[ "$HANDLE_COUNT" -eq 1 ] || fail "Expected exactly 1 Side Capsule handle window, found $HANDLE_COUNT"
[ "$LEGACY_PILL_COUNT" -eq 0 ] || fail "Found $LEGACY_PILL_COUNT legacy top Dot Pill window(s); must be 0"
window_has_not_focusable 'Dot Tools handle' || fail "Side Capsule handle is missing FLAG_NOT_FOCUSABLE"
echo "OK: Exactly 1 unified Side Capsule handle window (0 legacy top-pill windows) with FLAG_NOT_FOCUSABLE"

log "Capturing baseline meminfo"
for pair in "tools:$TOOLS_PKG" "glyph4a:$GLYPH_PKG" "wall:$WALL_PKG" "pdf:$PDF_PKG"; do
  name="${pair%%:*}"
  pkg="${pair##*:}"
  adb shell dumpsys meminfo "$pkg" > "$OUT_DIR/meminfo_${name}_before.txt" 2>/dev/null || true
done

log "Test A: End-to-end ACTION_PROCESS_TEXT (AVASDA) + 50x rapid-fire stress"
adb shell am start -a android.intent.action.PROCESS_TEXT -t text/plain \
  --es android.intent.extra.PROCESS_TEXT "AVASDA" \
  -n "$TOOLS_PKG/.pill.ProcessTextActivity" >/dev/null
sleep 0.5
adb logcat -d -s DotPillStash | grep -q 'preview="AVASDA"' || fail "AVASDA not found in DotPillStash logcat"
echo "OK: AVASDA received and stashed via ACTION_PROCESS_TEXT into Side Capsule"

for i in $(seq 1 50); do
  if (( i % 5 == 0 )); then
    PAYLOAD="https://youtu.be/test$i?si=tracker$i&utm_source=stress&fbclid=fb$i&t=$i"
  elif (( i % 7 == 0 )); then
    PAYLOAD="🔥 مرحبا שלום नमस्ते item-$i"
  else
    PAYLOAD="STRESS_ITEM_$i"
  fi
  adb shell am start -a android.intent.action.PROCESS_TEXT -t text/plain \
    --es android.intent.extra.PROCESS_TEXT "$PAYLOAD" \
    -n "$TOOLS_PKG/.pill.ProcessTextActivity" >/dev/null
done
sleep 1.5
adb logcat -d -s DotPillStash | grep -q 'count=8' || fail "Expected 8-item FIFO cap in DotPillStash logs"
echo "OK: 50 consecutive PROCESS_TEXT intents capped cleanly at count=8"

log "Test B: 20x Catch Clipboard focus/IME torture test inside Side Capsule Stash"
qa --es stash_open 1
sleep 0.6
for i in $(seq 1 20); do
  qa --es stash_catch 1
  sleep 0.22
done
sleep 0.5
window_has_not_focusable 'Dot Tools shelf' || fail "FLAG_NOT_FOCUSABLE was NOT restored on Side Capsule shelf after 20x Catch Clipboard"
window_has_not_focusable 'Dot Tools handle' || fail "FLAG_NOT_FOCUSABLE missing on Side Capsule handle"
qa --es close 1
sleep 0.4
echo "OK: FLAG_NOT_FOCUSABLE consistently restored after 20x Catch Clipboard"

log "Test C: Cross-feature collision (glyph4a + Metronome + Side Capsule Stash + Edge Panel)"
adb shell am start -W -n "$GLYPH_PKG/.MainActivity" >/dev/null
sleep 1.2
qa --es metronome on
qa --es open 1
for t in COMPASS RULER TIMER CONVERTER METRONOME TORCH; do
  qa --es tool "$t"
  adb shell am start -a android.intent.action.PROCESS_TEXT -t text/plain \
    --es android.intent.extra.PROCESS_TEXT "COLLISION_$t" \
    -n "$TOOLS_PKG/.pill.ProcessTextActivity" >/dev/null
  sleep 0.25
done
qa --es stash_open 1
sleep 0.5
qa --es close 1
qa --es metronome off
sleep 0.5
echo "OK: Cross-feature collision with glyph4a, Edge Panel, Metronome, and Stash completed cleanly"

log "Test D: Lifecycle hygiene (rotation, screen off/on, permission revoke & re-grant)"
adb shell settings put system accelerometer_rotation 0
for rot in 1 0 3 0; do
  adb shell settings put system user_rotation "$rot"
  sleep 0.8
done
adb shell input keyevent KEYCODE_SLEEP
sleep 1
adb shell input keyevent KEYCODE_WAKEUP
sleep 1
adb shell appops set "$TOOLS_PKG" SYSTEM_ALERT_WINDOW ignore
qa --es panel off
sleep 0.6
adb shell appops set "$TOOLS_PKG" SYSTEM_ALERT_WINDOW allow
qa --es panel on
sleep 1.2
HANDLE_COUNT="$(count_windows_matching 'Dot Tools handle')"
LEGACY_PILL_COUNT="$(count_windows_matching 'Dot Pill')"
[ "$HANDLE_COUNT" -eq 1 ] || fail "Expected exactly 1 Side Capsule handle window after lifecycle stress, found $HANDLE_COUNT"
[ "$LEGACY_PILL_COUNT" -eq 0 ] || fail "Legacy Dot Pill window appeared after lifecycle stress: $LEGACY_PILL_COUNT"
window_has_not_focusable 'Dot Tools handle' || fail "Side Capsule handle missing FLAG_NOT_FOCUSABLE after lifecycle stress"
echo "OK: Single clean Side Capsule overlay survived rotation, sleep/wake, and permission revoke/re-grant"

log "Test E: Dot Wall (:wall) + Dot PDF (:app) launch, rotation, and resume stress"
for target in "$WALL_PKG/.MainActivity" "$PDF_PKG/.MainActivity"; do
  adb shell am start -W -n "$target" >/dev/null
  sleep 1.5
  for rot in 1 0; do
    adb shell settings put system user_rotation "$rot"
    sleep 0.8
  done
  adb shell input keyevent KEYCODE_HOME
  sleep 0.6
  adb shell am start -W -n "$target" >/dev/null
  sleep 1.0
done

log "Capturing 120Hz gfxinfo & post-stress meminfo across all 4 apps"
for pair in "tools:$TOOLS_PKG" "glyph4a:$GLYPH_PKG" "wall:$WALL_PKG" "pdf:$PDF_PKG"; do
  name="${pair%%:*}"
  pkg="${pair##*:}"
  adb shell dumpsys gfxinfo "$pkg" > "$OUT_DIR/gfxinfo_${name}.txt" 2>/dev/null || true
  adb shell dumpsys meminfo "$pkg" > "$OUT_DIR/meminfo_${name}_after.txt" 2>/dev/null || true
  echo "--- $name ($pkg) gfxinfo (target < 8.33ms for 120Hz) ---"
  grep -E "Total frames rendered|Janky frames|90th percentile|95th percentile|99th percentile" "$OUT_DIR/gfxinfo_${name}.txt" || true
done

echo "--- Dot Tools memory (TOTAL PSS) ---"
printf 'Before: ' && grep -m1 "TOTAL PSS:" "$OUT_DIR/meminfo_tools_before.txt" || true
printf 'After:  ' && grep -m1 "TOTAL PSS:" "$OUT_DIR/meminfo_tools_after.txt" || true

log "Zero-Error Logcat Gate"
adb logcat -d -s DotPillStash > "$OUT_DIR/dotpillstash_logcat.txt"
adb logcat -d "*:E" > "$OUT_DIR/errors_logcat.txt"
if grep -E "($TOOLS_PKG|$GLYPH_PKG|$WALL_PKG|$PDF_PKG).*(FATAL EXCEPTION|ANR in|SecurityException|BadTokenException|FileUriExposedException|TransactionTooLargeException|StrictMode)" "$OUT_DIR/errors_logcat.txt"; then
  fail "Critical error found in logcat — inspect $OUT_DIR/errors_logcat.txt"
fi

echo "ALL DEVICE STRESS CHECKS PASSED! Reports saved to $OUT_DIR/"
