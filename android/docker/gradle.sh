#!/usr/bin/env bash
# Run Gradle for the Android project inside the fam-android-build container.
#   android/docker/gradle.sh test              # unit tests
#   android/docker/gradle.sh assembleDebug     # APK → android/app/build/outputs/apk/debug/
# Runs as your user, so build outputs aren't root-owned. Gradle caches persist in ~/.cache/fam-gradle.
set -euo pipefail

ANDROID_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
CACHE="${FAM_GRADLE_CACHE:-$HOME/.cache/fam-gradle}"
IMAGE="${FAM_ANDROID_IMAGE:-fam-android-build}"
mkdir -p "$CACHE/home"

if [[ -x "$ANDROID_DIR/gradlew" ]]; then GRADLE=./gradlew; else GRADLE=gradle; fi

exec docker run --rm \
  -u "$(id -u):$(id -g)" \
  -e HOME=/cache/home \
  -e GRADLE_USER_HOME=/cache/gradle \
  -v "$CACHE:/cache" \
  -v "$ANDROID_DIR:/work" \
  "$IMAGE" "$GRADLE" --no-daemon \
  -Dorg.gradle.internal.repository.max.retries=10 \
  -Dorg.gradle.internal.repository.initial.backoff=2000 \
  -Dorg.gradle.internal.http.connectionTimeout=60000 \
  -Dorg.gradle.internal.http.socketTimeout=120000 \
  "$@"
