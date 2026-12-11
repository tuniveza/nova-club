#!/usr/bin/env bash
# Android (gradle): ./make.sh [build|clean]
# run = build, then install + launch on a connected device/emulator (adb) if one is attached
set -e
cd "$(dirname "$0")"
. "$HOME/an/st/tools/env.sh"
APP_ID=uk.co.novacane.novaclub

case "$1" in
  clean) ./gradlew -q clean ;;
  build) ./gradlew -q assembleDebug ;;
  *)
    ./gradlew -q assembleDebug
    if adb get-state >/dev/null 2>&1; then
      ./gradlew -q installDebug
      adb shell monkey -p "$APP_ID" -c android.intent.category.LAUNCHER 1 >/dev/null
    else
      echo "no device attached — apk: app/build/outputs/apk/debug/app-debug.apk"
    fi ;;
esac
