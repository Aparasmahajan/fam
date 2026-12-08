# Fam Android app

Single `:app` module (ARCHITECTURE §6.2). Phase 0 = a debug screen that calls the backend's `health` action.

## Requirements
- JDK 17 and the Android SDK (platform 35). The easiest way to get both is Android Studio (Ladybug or newer).

## First-time setup
1. Create `android/local.properties` (gitignored):
   ```properties
   sdk.dir=/path/to/Android/Sdk
   fam.endpoint=https://script.google.com/macros/s/<deployment-id>/exec
   MAPS_API_KEY=<key restricted to com.fam.app + your SHA-1>
   ```
   `fam.endpoint` is the default server for new groups and plain invite codes (it can be changed in Settings → Advanced).
   `MAPS_API_KEY`: without it the map stays blank. To make one: Google Cloud console → APIs & Services → enable **Maps SDK for Android** → Credentials → Create API key → restrict it to **Android apps**, package `com.fam.app` + your signing SHA-1 (debug: `keytool -list -v -keystore ~/.android/debug.keystore -alias androiddebugkey -storepass android`). The Maps SDK for Android is free for mobile map loads.
2. Optional until Phase 2 (FCM): put `google-services.json` in `android/app/`. The build applies the Google Services plugin only when the file exists.
3. The Gradle wrapper (`gradlew`, `gradle/wrapper/`) is committed, pinned to Gradle 8.11.1.

## Building without Android Studio
- `docker build -t fam-android-build android/docker` builds an image with JDK 21, Android SDK 35 and Gradle 8.11.1.
- `android/docker/gradle.sh <task>` runs Gradle inside that image.
- `android/docker/host-gradle.sh <task>` runs Gradle on the host, using the toolchain copied out of the image into `~/.local/share/fam-toolchain` (copy steps are in the script header). Use this when Docker's network can't reach Maven Central, which happens on the dev laptop.

## Commands
```sh
./gradlew test             # JVM unit tests (envelope contract, ErrorMapper)
./gradlew installDebug     # install on a connected device
```

## Checking the connection
Settings → Advanced → **Test connection** → "Connected. API v1 · … ms".

| Shown error | Usual cause |
|---|---|
| `MALFORMED_RESPONSE` | The web app's access is not "Anyone" (Google returns a sign-in HTML page), or the URL is the `/dev` URL instead of `/exec`. |
| `NETWORK` | No connection, or a typo in the host. |
| `INTERNAL` | Server-side exception, usually because `setup()` has not been run (the Config tab is missing). See Executions in the Apps Script editor. |
| `INVALID_ENDPOINT` | The URL doesn't start with `https://` or contains spaces. |
