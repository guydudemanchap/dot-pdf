#!/usr/bin/env bash
# Nothing Phone (4a) / Android 16 ADB Stress Test & 120Hz Smoothness Harness
# Covers: Dot Pill Stash & Portal, Dot Tools (Edge Panel + Metronome + Tools), and Dot PDF.
set -euo pipefail

TOOLS_PKG="app.dottools"
PDF_PKG="app.dotpdf"
TOOLS_APK="${TOOLS_APK:-tools/build/outputs/apk/debug/tools-debug.apk}"
PDF_APK="${PDF_APK:-app/build/outputs/apk/debug/app-debug.apk}"
OUT_DIR="${OUT_DIR:-stress_report}"
mkdir -p "$OUT_DIR"

log() { printf '\n==> %s\n' "$*"; }
fail() { printf 'FAIL: %s\n' "$*" >&2; exit 1; }

qa() {
  adb shell am broadcast -n "$TOOLS_PKG/.QaReceiver" "$@" >/dev/null
}

count_pill_windows() {
  adb shell dumpsys window windows | grep -c 'Window{.*Dot Pill}' || true
}

pill_has_not_focusable() {
  adb shell dumpsys window windows | awk '
    /Window\{.*Dot Pill\}/ { in_pill = 1; next }
    /Window\{/ { in_pill = 0 }
    in_pill && /NOT_FOCUSABLE/ { found = 1 }
    END { exit(found ? 0 : 1) }
  '
}

log "Checking connected ADB device"
adb get-state >/dev/null 2>&1 || fail "No Android device/emulator connected via adb."
adb devices -l

[ -f "$TOOLS_APK" ] || fail "Missing $TOOLS_APK — run ./gradlew :tools:assembleDebug first."
[ -f "$PDF_APK" ] || fail "Missing $PDF_APK — run ./gradlew :app:assembleDebug first."

log "Installing debug APKs & granting permissions"
adb install -r -g "$TOOLS_APK"
adb install -r -g "$PDF_APK"
adb shell appops set "$TOOLS_PKG" SYSTEM_ALERT_WINDOW allow
adb shell pm grant "$TOOLS_PKG" android.permission.POST_NOTIFICATIONS 2>/dev/null || true

adb logcat -c
adb shell dumpsys gfxinfo "$TOOLS_PKG" reset >/dev/null 2>&1 || true
adb shell dumpsys gfxinfo "$PDF_PKG" reset >/dev/null 2>&1 || true

log "Starting Dot Pill + Edge Panel overlay service"
adb shell am start -W -n "$TOOLS_PKG/.MainActivity" >/dev/null
qa --es pill on --es panel on
sleep 1.5
adb shell input keyevent KEYCODE_HOME
sleep 1.5

PILL_COUNT="$(count_pill_windows)"
[ "$PILL_COUNT" -eq 1 ] || fail "Expected exactly 1 Dot Pill overlay window, found $PILL_COUNT"
pill_has_not_focusable || fail "Dot Pill resting window is missing FLAG_NOT_FOCUSABLE"
echo "OK: Exactly 1 Dot Pill overlay window attached with FLAG_NOT_FOCUSABLE"

log "Capturing baseline meminfo"
adb shell dumpsys meminfo "$TOOLS_PKG" > "$OUT_DIR/meminfo_tools_before.txt"
adb shell dumpsys meminfo "$PDF_PKG" > "$OUT_DIR/meminfo_pdf_before.txt" || true

log "Test A: End-to-end ACTION_PROCESS_TEXT (AVASDA) + 50x rapid-fire stress"
adb shell am start -a android.intent.action.PROCESS_TEXT -t text/plain \
  --es android.intent.extra.PROCESS_TEXT "AVASDA" \
  -n "$TOOLS_PKG/.pill.ProcessTextActivity" >/dev/null
sleep 0.5
adb logcat -d -s DotPillStash | grep -q 'preview="AVASDA"' || fail "AVASDA not found in DotPillStash logcat"
echo "OK: AVASDA received and stashed via ACTION_PROCESS_TEXT"

for i in $(seq 1 50); do
  if (( i % 5 == 0 )); then
    PAYLOAD="https://youtu.be/test$i?si=tracker$i&utm_source=stress&t=$i"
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

log "Test B: 20x Catch Clipboard focus/IME torture test"
qa --es pill_tray toggle
sleep 0.5
for i in $(seq 1 20); do
  qa --es pill_catch 1
  sleep 0.22
done
sleep 0.5
pill_has_not_focusable || fail "FLAG_NOT_FOCUSABLE was NOT restored after 20x Catch Clipboard torture"
qa --es pill_tray close
sleep 0.4
pill_has_not_focusable || fail "FLAG_NOT_FOCUSABLE missing after closing Pill tray"
echo "OK: FLAG_NOT_FOCUSABLE consistently restored after 20x Catch Clipboard"

log "Test C: Cross-feature collision (Metronome + Edge Panel + Dot Pill simultaneously)"
qa --es metronome on
qa --es open 1
for t in COMPASS RULER TIMER CONVERTER METRONOME TORCH; do
  qa --es tool "$t"
  adb shell am start -a android.intent.action.PROCESS_TEXT -t text/plain \
    --es android.intent.extra.PROCESS_TEXT "COLLISION_$t" \
    -n "$TOOLS_PKG/.pill.ProcessTextActivity" >/dev/null
  sleep 0.25
done
qa --es close 1
qa --es metronome off
sleep 0.5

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
qa --es pill off
sleep 0.6
adb shell appops set "$TOOLS_PKG" SYSTEM_ALERT_WINDOW allow
qa --es pill on
sleep 1.2
PILL_COUNT="$(count_pill_windows)"
[ "$PILL_COUNT" -le 1 ] || fail "Duplicate zombie Dot Pill windows detected: $PILL_COUNT"
[ "$PILL_COUNT" -eq 1 ] || fail "Dot Pill failed to re-attach after permission re-grant"
pill_has_not_focusable || fail "Dot Pill missing FLAG_NOT_FOCUSABLE after lifecycle stress"
echo "OK: Single clean Dot Pill overlay survived rotation, sleep/wake, and permission revoke/re-grant"

log "Test E: Dot PDF (:app) launch, rotation, and resume stress"
adb shell am start -W -n "$PDF_PKG/.MainActivity" >/dev/null
sleep 1.5
for rot in 1 0; do
  adb shell settings put system user_rotation "$rot"
  sleep 0.8
done
adb shell input keyevent KEYCODE_HOME
sleep 0.6
adb shell am start -W -n "$PDF_PKG/.MainActivity" >/dev/null
sleep 1.0

log "Capturing 120Hz gfxinfo & post-stress meminfo"
adb shell dumpsys gfxinfo "$TOOLS_PKG" > "$OUT_DIR/gfxinfo_tools.txt"
adb shell dumpsys gfxinfo "$PDF_PKG" > "$OUT_DIR/gfxinfo_pdf.txt"
adb shell dumpsys meminfo "$TOOLS_PKG" > "$OUT_DIR/meminfo_tools_after.txt"
adb shell dumpsys meminfo "$PDF_PKG" > "$OUT_DIR/meminfo_pdf_after.txt"

echo "--- Dot Tools gfxinfo summary (target < 8.33ms for 120Hz) ---"
grep -E "Total frames rendered|Janky frames|90th percentile|95th percentile|99th percentile" "$OUT_DIR/gfxinfo_tools.txt" || true
echo "--- Dot PDF gfxinfo summary ---"
grep -E "Total frames rendered|Janky frames|90th percentile|95th percentile|99th percentile" "$OUT_DIR/gfxinfo_pdf.txt" || true
echo "--- Dot Tools memory (TOTAL PSS) ---"
printf 'Before: ' && grep -m1 "TOTAL PSS:" "$OUT_DIR/meminfo_tools_before.txt" || true
printf 'After:  ' && grep -m1 "TOTAL PSS:" "$OUT_DIR/meminfo_tools_after.txt" || true

log "Zero-Error Logcat Gate"
adb logcat -d -s DotPillStash > "$OUT_DIR/dotpillstash_logcat.txt"
adb logcat -d "*:E" > "$OUT_DIR/errors_logcat.txt"
if grep -E "($TOOLS_PKG|$PDF_PKG).*(FATAL EXCEPTION|ANR in|SecurityException|BadTokenException|FileUriExposedException|TransactionTooLargeException|StrictMode)" "$OUT_DIR/errors_logcat.txt"; then
  fail "Critical error found in logcat — inspect $OUT_DIR/errors_logcat.txt"
fi

echo "ALL DEVICE STRESS CHECKS PASSED! Reports saved to $OUT_DIR/"
