# Deployment

[Documentation](../README.md)

## Requirements

| Component | Requirement |
| --- | --- |
| Android build | JDK 21, Android SDK Platform 37 and the included Gradle wrapper. |
| Phone | Android 8.0 or later. Wi-Fi setup for the ESP32 requires Android 10 or later. |
| Controller | ESP32-C3 with 4 MB flash, a USB data cable and a 2.4 GHz Wi-Fi network. |
| MQTT | MQTT 3.1.1 endpoint over TLS, reachable from Android and the ESP32. |
| Computer | Wired Ethernet and Wake-on-LAN enabled. SSH access is required for the terminal, SFTP and SSH power controls. |

## Install Android

Open `wakectlAndroidApp` in Android Studio and run the `app` configuration, or
build the debug APK from the repository root.

```sh
cd wakectlAndroidApp
./gradlew :app:assembleDebug
adb install app/build/outputs/apk/debug/app-debug.apk
```

Enable USB debugging before using `adb install`. On Windows, use
`gradlew.bat :app:assembleDebug`.

## Install the controller

1. [Build the firmware](../../esp32wakectl/SETTINGS.md#build-from-source) and
   [flash the board](../../esp32wakectl/SETTINGS.md#full-installation).
2. Keep the 64-character board pairing code for Wi-Fi provisioning. Retrieve it
   again over USB with `python flash.py pair-info`.
3. [Configure the broker and register the computer](../../esp32wakectl/SETTINGS.md#configure-android).
4. [Verify the controller and wake a computer](../../esp32wakectl/SETTINGS.md#verify-status-and-wake-on-lan).

Use the [application-only update](../../esp32wakectl/SETTINGS.md#application-only-update)
for an already configured board with the matching partition layout. Full
installation overwrites the saved configuration.

## Local tests

Run the Android JVM tests from `wakectlAndroidApp`.

```sh
./gradlew :app:testDebugUnitTest
```

From `esp32wakectl`, run the flash tool tests and compile the host-side firmware
protocol test. Neither test requires a connected board.

```sh
python3 -m unittest discover -s tests
test_bin=$(mktemp -d)
c++ -std=c++17 tests/wake_protocol.cpp -o "$test_bin/wake_protocol"
"$test_bin/wake_protocol"
```
