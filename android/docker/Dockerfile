# Fam Android build environment: JDK + Android SDK + Gradle, no Android Studio needed.
# Build:  docker build -t fam-android-build android/docker
# Use:    android/docker/gradle.sh test        (see that script)
FROM maven:3.9-eclipse-temurin-21

ENV ANDROID_HOME=/opt/android-sdk \
    ANDROID_SDK_ROOT=/opt/android-sdk \
    GRADLE_VERSION=8.11.1
ENV PATH=$PATH:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:/opt/gradle-${GRADLE_VERSION}/bin

RUN apt-get update \
 && apt-get install -y --no-install-recommends unzip \
 && rm -rf /var/lib/apt/lists/*

# Android command-line tools 12.0
RUN mkdir -p $ANDROID_HOME/cmdline-tools \
 && curl -fsSL --retry 5 https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip -o /tmp/ct.zip \
 && unzip -q /tmp/ct.zip -d $ANDROID_HOME/cmdline-tools \
 && mv $ANDROID_HOME/cmdline-tools/cmdline-tools $ANDROID_HOME/cmdline-tools/latest \
 && rm /tmp/ct.zip

# compileSdk 35; AGP 8.7 uses build-tools 34.0.0 by default.
RUN yes | sdkmanager --licenses > /dev/null \
 && sdkmanager --install "platform-tools" "platforms;android-35" "build-tools;34.0.0" \
 && chmod -R a+rwX $ANDROID_HOME

# Gradle (used once to generate the wrapper; afterwards ./gradlew downloads the same version)
RUN curl -fsSL --retry 5 https://services.gradle.org/distributions/gradle-${GRADLE_VERSION}-bin.zip -o /tmp/g.zip \
 && unzip -q /tmp/g.zip -d /opt \
 && rm /tmp/g.zip

WORKDIR /work
