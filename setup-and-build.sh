#!/usr/bin/env bash
set -euo pipefail

echo "========================================================"
echo "  XianStream - One-Click Automatic Setup & APK Builder"
echo "========================================================"

# 1. Auto-detect Android SDK
if [ -z "${ANDROID_HOME:-}" ]; then
  for candidate in "$HOME/Android/Sdk" "$HOME/Library/Android/sdk" "/opt/android-sdk"; do
    if [ -d "$candidate" ]; then
      export ANDROID_HOME="$candidate"
      echo "[OK] Auto-detected Android SDK at $ANDROID_HOME"
      break
    fi
  done
fi

if [ -z "${ANDROID_HOME:-}" ]; then
  echo "[!] Android SDK not found automatically."
  echo "    Install Android Studio once OR push this repo to GitHub to auto-build via GitHub Actions!"
  exit 1
fi

# 2. Generate local.properties
echo "sdk.dir=$ANDROID_HOME" > local.properties
echo "[OK] Generated local.properties"

# 3. Build Debug APK
chmod +x ./gradlew
echo "[*] Building XianStream Debug APK..."
./gradlew :app:assembleDebug

# 4. Copy APK to project root
APK_PATH=$(find app/build/outputs/apk/debug -name "*.apk" | head -n 1)
if [ -n "$APK_PATH" ]; then
  cp "$APK_PATH" ./XianStream-debug.apk
  echo ""
  echo "[SUCCESS] Built ./XianStream-debug.apk! Transfer to your phone and install."
fi
