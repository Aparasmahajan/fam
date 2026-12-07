#!/usr/bin/env bash
# Run Gradle on the host with the JDK/SDK/Gradle copied out of the fam-android-build image
# (use this when Docker's network can't reach Maven Central):
#   T=~/.local/share/fam-toolchain; mkdir -p $T; cid=$(docker create fam-android-build)
#   for d in /opt/java/openjdk /opt/android-sdk /opt/gradle-8.11.1; do docker cp "$cid:$d" "$T/"; done; docker rm "$cid"
# Usage: android/docker/host-gradle.sh test | assembleDebug | installDebug
set -euo pipefail
T="${FAM_TOOLCHAIN:-$HOME/.local/share/fam-toolchain}"
ANDROID_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
export JAVA_HOME="$T/openjdk" ANDROID_HOME="$T/android-sdk" ANDROID_SDK_ROOT="$T/android-sdk"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH"
cd "$ANDROID_DIR"
if [[ -x "$T/gradle-8.11.1/bin/gradle" ]]; then GRADLE="$T/gradle-8.11.1/bin/gradle"; else GRADLE=./gradlew; fi
exec "$GRADLE" "$@"
