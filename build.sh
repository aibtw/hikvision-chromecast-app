#!/usr/bin/env bash
set -euo pipefail
task_root="$(cd "$(dirname "$0")" && pwd)"
export JAVA_HOME="$task_root/.tools/jdk"
export ANDROID_HOME="$task_root/.tools/android-sdk"
export ANDROID_SDK_ROOT="$ANDROID_HOME"
export ANDROID_USER_HOME="$task_root/.tools/android-user"
export GRADLE_USER_HOME="$task_root/.tools/gradle-user"
export PATH="$JAVA_HOME/bin:$PATH"
cd "$task_root"
exec "$task_root/.tools/gradle-8.13/bin/gradle" --no-daemon "$@"
