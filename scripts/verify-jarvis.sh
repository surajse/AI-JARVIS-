#!/usr/bin/env bash
set -euo pipefail

PKG="com.aistudio.jarvisharness.kvxrmz"
APK_PATH="app/build/outputs/apk/debug/app-debug.apk"
APK_GUARDRAIL_BYTES=26214400
OUT_DIR="artifacts/verify/$(date +%Y%m%d_%H%M%S)"
mkdir -p "$OUT_DIR"

echo "[0/6 UNIT TESTS] Running JVM & Robolectric test suite..."
./gradlew :app:testDebugUnitTest --no-daemon

echo "[1/6 BUILD & SIZE] Building debug APK and checking 25 MB guardrail..."
./gradlew assembleDebug --quiet
APK_BYTES=$(wc -c < "$APK_PATH" | tr -d ' ')
APK_MB=$(awk "BEGIN { printf \"%.2f\", $APK_BYTES / 1048576 }")
echo "Built $APK_PATH: ${APK_MB} MB (${APK_BYTES} bytes, guardrail: 25.00 MB)"
if [ "$APK_BYTES" -gt "$APK_GUARDRAIL_BYTES" ]; then
  echo "WARN: Debug APK exceeds 25 MB guardrail (${APK_MB} MB); enable R8/shrinkResources for release builds."
fi

echo "[2/6 INSTALL] Installing debug APK via adb..."
adb install -r "$APK_PATH"

echo "[3/6 DOCTOR] Checking AccessibilityService binding & crash logs..."
adb logcat -c
ENABLED=$(adb shell settings get secure enabled_accessibility_services || true)
echo "$ENABLED" | grep -q "$PKG" || echo "WARN: AccessibilityService not enabled on device yet."

echo "[4/6 DRIVE] Launching MainActivity..."
adb shell am start -n "$PKG/com.example.MainActivity" >/dev/null
sleep 2

echo "[5/6 EVIDENCE] Capturing UI dump, screenshot, and logcat..."
adb shell uiautomator dump /sdcard/window_dump.xml >/dev/null || true
adb pull /sdcard/window_dump.xml "$OUT_DIR/window_dump.xml" >/dev/null || true
adb exec-out screencap -p > "$OUT_DIR/after.png"
adb logcat -d -s AppCheckInit:I JarvisA11yService:I JarvisViewModel:I JarvisOverlayService:I GeminiAiLogicProvider:I AndroidRuntime:E > "$OUT_DIR/logcat.txt"

echo "[6/6 VERIFY] Checking crash invariants..."
grep -q "FATAL EXCEPTION" "$OUT_DIR/logcat.txt" && { echo "FAIL: Crash detected"; exit 1; }
echo "PASS: Evidence saved to $OUT_DIR"
