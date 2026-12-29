#!/usr/bin/env bash
set -euo pipefail

PKG="com.aistudio.jarvisharness.kvxrmz"
OUT_DIR="artifacts/verify/$(date +%Y%m%d_%H%M%S)"
mkdir -p "$OUT_DIR"

echo "[1/5 LAUNCH] Building & installing debug APK..."
./gradlew assembleDebug --quiet
adb install -r app/build/outputs/apk/debug/app-debug.apk

echo "[2/5 DOCTOR] Checking AccessibilityService binding & crash logs..."
adb logcat -c
ENABLED=$(adb shell settings get secure enabled_accessibility_services || true)
echo "$ENABLED" | grep -q "$PKG" || echo "WARN: AccessibilityService not enabled on device yet."

echo "[3/5 DRIVE] Launching MainActivity..."
adb shell am start -n "$PKG/com.example.MainActivity" >/dev/null
sleep 2

echo "[4/5 EVIDENCE] Capturing UI dump, screenshot, and logcat..."
adb shell uiautomator dump /sdcard/window_dump.xml >/dev/null || true
adb pull /sdcard/window_dump.xml "$OUT_DIR/window_dump.xml" >/dev/null || true
adb exec-out screencap -p > "$OUT_DIR/after.png"
adb logcat -d -s AppCheckInit:I JarvisA11yService:I JarvisViewModel:I GeminiAiLogicProvider:I AndroidRuntime:E > "$OUT_DIR/logcat.txt"

echo "[5/5 VERIFY] Checking crash invariants..."
grep -q "FATAL EXCEPTION" "$OUT_DIR/logcat.txt" && { echo "FAIL: Crash detected"; exit 1; }
echo "PASS: Evidence saved to $OUT_DIR"
