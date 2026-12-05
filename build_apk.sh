#!/usr/bin/env bash
set -e
npm install
[ -d "android" ] || npx cap add android
npx cap sync android
cd android
chmod +x gradlew
./gradlew assembleDebug
echo "APK built at: android/app/build/outputs/apk/debug/app-debug.apk"
