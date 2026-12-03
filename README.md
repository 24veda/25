# GRAM-MESH — Communication Beyond Connectivity

Standalone native Android app (Kotlin, Jetpack Compose, Material 3) for **offline Bluetooth Low Energy peer-to-peer
messaging with store-and-forward**. No website, login, API, Firebase, cloud, server or internet is used or required.

> **Honest status:** this source tree was written without access to the Android SDK/Gradle, so it has **not been compiled
> or run on any phone**. Expect a few compile fixes on first build. Nothing in `docs/TESTING.md` has been executed.
> No APK is included; you produce the debug APK in Android Studio (below).

GRAM-MESH is an *opportunistic* store-and-forward network, not a cellular network or a full Bluetooth Mesh. It never
promises delivery, unlimited range or continuous connectivity. It is not a replacement for official emergency services.
Android only (no iPhone support).

## Build
Requirements: Android Studio Koala (2024.1) or newer, JDK 17 (bundled), Android SDK 34, internet for the first Gradle sync.
1. Open the `GRAM-MESH` folder in Android Studio and accept the Gradle sync (uses Gradle 8.7, AGP 8.5.2, Kotlin 1.9.24).
   The wrapper JAR is not included; Android Studio downloads Gradle itself. For the command line run `gradle wrapper` once.
2. **Build > Build APK(s)**, or `./gradlew assembleDebug`.
3. APK: `app/build/outputs/apk/debug/app-debug.apk`. If the build fails, paste the errors back to get fixes.

## Install on several phones
Enable *Developer options > USB debugging* on each phone (Android 8.0 / API 26 or newer, with BLE hardware), then
`adb -s <serial> install -r app-debug.apk` for each, or copy the APK to each phone and open it.

## Quick test (two phones)
Open the app, create an identity, tap **Start mesh** on Home and grant the Nearby-devices permissions.
On *Nearby*, request pairing on one phone, approve on the other, and confirm both show the same 6-digit code.
Then open *Chats* and exchange messages. Allow ~30 s: phones scan in short duty-cycled windows to save battery.
Three-phone store-and-forward procedure: `docs/TESTING.md`.

## Documentation
`docs/ARCHITECTURE.md` · `docs/SECURITY_PRIVACY.md` · `docs/TESTING.md` · `docs/LIMITATIONS.md`
