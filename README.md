# Bathroom Signal

Bathroom Signal is an Android prototype for leaving your phone outside the bathroom. It compares the signal strength of your connected Wi-Fi with two samples taken in your home. It also considers precise Android location when the reported accuracy can distinguish the two spots. Calibration stays on the phone.

## Install and try it

Download `Bathroom-Signal.apk` from the [GitHub release](https://github.com/ishpreet36752/bathroom-signal/releases/tag/v0.1.0). The app requires Android 10 or later.

1. Connect to your home Wi-Fi. Open the app and choose **Start silent trial**. Allow precise location.
2. Save an 18-second sample in the hallway and another in the bathroom. Hold the phone as you normally would.
3. Walk through the doorway in each direction several times, including with the phone locked. Check **Recent detections** after each pass.
4. If detections match your movements, choose **Enable loud alarm**. The sound loops after a confirmed entry and stops on a confirmed exit. The app and the monitoring notification both give you a way to stop the trial.

Doorway accuracy depends on your phone, Wi-Fi and layout. Adjacent areas can have overlapping readings. Switching to a different access point or band can also interrupt Wi-Fi detection. Android’s alarm volume controls the sound.

## Build from source

Open the repository in Android Studio with Android SDK 35 installed. Use JDK 17 or newer. To build from a terminal, run `./gradlew assembleDebug` on macOS or Linux, or `gradlew.bat assembleDebug` on Windows. The APK is created in `app/build/outputs/apk/debug/`.

## Detector checks

The detector checks run with the JDK alone. From the repository root:

```sh
javac -d build/detector-checks app/src/main/java/app/bathroomsignal/Detector.java tests/DetectorTrial.java
java -cp build/detector-checks app.bathroomsignal.DetectorTrial
```
