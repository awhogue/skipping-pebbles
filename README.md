# Skipping Pebbles

A running app for Pebble with a companion Android app.

Track outdoor runs, walks and bike rides (GPS) and treadmill runs and walks on your
phone, and control them from a big, glanceable display on a Pebble Round 2.

| | |
| --- | --- |
| `watchapp/` | Pebble C watchapp (gabbro / Pebble Round 2) |
| `android/` | Android companion app (Kotlin, Jetpack Compose, PebbleKit Android 2) |
| `store/` | Appstore icons, banner, screenshots and listing text, plus the scripts that generate them |
| `DESIGN.md` | Architecture, watch ↔ phone message protocol, design decisions |
| `PRIVACY.md` | Privacy policy |

## Building

**Watch:** with the [Pebble SDK](https://developer.repebble.com) installed:

```sh
cd watchapp
pebble build
pebble install --phone <phone-ip>      # or --emulator gabbro
```

**Android:** open `android/` in Android Studio, or:

```sh
cd android
./gradlew assembleDebug
adb install -r --user 0 app/build/outputs/apk/debug/app-debug.apk
```

The phone needs the [Pebble app](https://repebble.com) by Core Devices. On first launch, follow
the setup cards: location "all the time", notifications, physical activity, no battery
optimization, and optionally Health Connect.

For a signed release build, create `android/keystore.properties` (see `android/app/build.gradle.kts`)
and run `./gradlew assembleRelease` (APK) or `./gradlew bundleRelease` (Play Store bundle).
