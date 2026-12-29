#!/usr/bin/env bash
set -euo pipefail
camera_root="$(cd "$(dirname "$0")/.." && pwd)"
export ANDROID_USER_HOME="$camera_root/.tools/android-user"
camera_adb="$camera_root/.tools/platform-tools/adb"
if [[ ! -x "$camera_adb" ]]; then
  camera_adb="$camera_root/.tools/android-sdk/platform-tools/adb"
fi
if [[ ! -x "$camera_adb" ]]; then
  echo "ADB is missing. See docs/INSTALL.md or prepare the Android SDK platform-tools." >&2
  exit 1
fi
exec "$camera_adb" "$@"
