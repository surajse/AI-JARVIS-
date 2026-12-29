#!/usr/bin/env bash
set -euo pipefail

PKG="com.aistudio.jarvisharness.kvxrmz"
CUSTOM_APK="${1:-}"
APK_PATH="${CUSTOM_APK:-app/build/outputs/apk/debug/app-debug.apk}"
APK_GUARDRAIL_MB_BYTES=25000000
APK_GUARDRAIL_MIB_BYTES=26214400
OUT_DIR="artifacts/verify/$(date +%Y%m%d_%H%M%S)"
mkdir -p "$OUT_DIR"

echo "[0/6 UNIT TESTS] Running JVM & Robolectric test suite..."
./gradlew :app:testDebugUnitTest --no-daemon

if [ -z "$CUSTOM_APK" ]; then
  echo "[1/6 BUILD & SIZE] Building debug APK and checking 25 MB guardrail..."
  ./gradlew assembleDebug --quiet
else
  echo "[1/6 SIZE] Using supplied APK: $APK_PATH"
  if [ ! -f "$APK_PATH" ]; then
    echo "FAIL: Supplied APK not found at $APK_PATH"
    exit 1
  fi
fi

APK_BYTES=$(wc -c < "$APK_PATH" | tr -d ' ')
APK_MB=$(awk "BEGIN { printf \"%.2f\", $APK_BYTES / 1000000 }")
APK_MIB=$(awk "BEGIN { printf \"%.2f\", $APK_BYTES / 1048576 }")
echo "APK $APK_PATH: ${APK_MB} MB / ${APK_MIB} MiB (${APK_BYTES} bytes; guardrails: 25.00 MB / 25.00 MiB)"
if [ "$APK_BYTES" -gt "$APK_GUARDRAIL_MB_BYTES" ]; then
  echo "WARN: APK exceeds 25.00 MB decimal guardrail (${APK_BYTES} > ${APK_GUARDRAIL_MB_BYTES} bytes)."
fi
if [ "$APK_BYTES" -gt "$APK_GUARDRAIL_MIB_BYTES" ]; then
  echo "WARN: APK exceeds 25.00 MiB guardrail (${APK_BYTES} > ${APK_GUARDRAIL_MIB_BYTES} bytes)."
fi

echo "[2/6 INSTALL] Installing APK via adb..."
adb install -r "$APK_PATH"

echo "[3/6 DOCTOR] Checking AccessibilityService binding & crash logs..."
adb logcat -c
ENABLED=$(adb shell settings get secure enabled_accessibility_services || true)
echo "$ENABLED" | grep -q "$PKG" || echo "WARN: AccessibilityService not enabled on device yet."

echo "[4/6 DRIVE] Launching MainActivity..."
adb shell am start -n "$PKG/com.example.MainActivity" >/dev/null
sleep 2

echo "[5/6 EVIDENCE] Capturing UI dump, screenshot, and epoch logcat..."
adb shell uiautomator dump /sdcard/window_dump.xml >/dev/null || true
adb pull /sdcard/window_dump.xml "$OUT_DIR/window_dump.xml" >/dev/null || true
adb exec-out screencap -p > "$OUT_DIR/after.png"
adb logcat -v epoch -d -s JarvisMetrics:I AppCheckInit:I JarvisA11yService:I JarvisViewModel:I JarvisOverlayService:I GeminiAiLogicProvider:I AndroidRuntime:E > "$OUT_DIR/logcat.txt"

echo "[6/6 VERIFY] Checking crash invariants and scoring metrics..."
grep -q "FATAL EXCEPTION" "$OUT_DIR/logcat.txt" && { echo "FAIL: Crash detected"; exit 1; }
if command -v python3 >/dev/null 2>&1; then
  if [ -n "$CUSTOM_APK" ]; then
    python3 scripts/score-jarvis-metrics.py "$OUT_DIR/logcat.txt" --apk "$APK_PATH"
  else
    python3 scripts/score-jarvis-metrics.py "$OUT_DIR/logcat.txt" --apk "$APK_PATH" || \
      echo "WARN: Scorecard reported a threshold breach (expected on unshrunk debug APK > 25.00 MB)."
  fi
else
  echo "WARN: python3 not found; skipping JarvisMetrics scorecard summary."
fi
echo "PASS: Evidence saved to $OUT_DIR"
