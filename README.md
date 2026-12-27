# Bathroom Signal

Bathroom Signal is an Android prototype for leaving your phone outside the bathroom. It compares the signal strength of your connected Wi-Fi with two samples taken in your home. It also considers precise Android location when the reported accuracy can distinguish the two spots. Calibration stays on the phone.

## Install and try it

Download `Bathroom-Signal.apk` from the [GitHub release](https://github.com/ishpreet36752/bathroom-signal/releases/tag/v0.5.0). The app requires Android 10 or later.

If you have labeled trials, install the update over the previous version. With monitoring stopped, open **Doorway setup → Use saved trials**. The app learns missing profiles on the phone from completed calibrations and readings labeled Bathroom or Hallway. Each radio needs at least three readings on each side and a clear signal gap. Existing usable profiles are kept. Use a new silent walk to verify both directions before arming.

1. Connect to your home Wi-Fi. Open the app and choose **Start silent trial**. Allow precise location.
2. In **Doorway setup**, save an 18-second sample in the hallway and another in the bathroom. Hold the phone as you normally would. Repeat for each Wi-Fi band the phone uses. Each access point and frequency keeps its own pair.
3. Walk through the doorway in each direction several times, including with the phone locked. Check **Recent detections** after each pass.
4. If detections match your movements, choose **Arm alarm**. The sound loops after a confirmed entry and stops on a confirmed exit. Use **Stop monitoring** in the app or notification if the phone switches to a radio you haven’t calibrated.

Doorway accuracy depends on your phone, Wi-Fi and layout. Adjacent areas can have overlapping readings. Switching to a different access point or band can also interrupt Wi-Fi detection. Android’s alarm volume controls the sound.

## Live trials on your PC

On this PC, open **Start live feed.cmd** in the project folder. The receiver uses Node.js 22 and the OpenSSL executable supplied with Git for Windows. For a fresh checkout, run `npm ci` in the `receiver` directory first. Open [the local dashboard](http://127.0.0.1:47880) if the browser does not open automatically.

1. Install the APK over your previous version. Connect your phone to the same home network as the PC. The PC can use Ethernet. If Windows asks about access, allow the receiver on your private network.
2. Scan the dashboard QR code and open Bathroom Signal. If your scanner only shows text, copy the full link and paste it into **Connect to PC**. Confirm the PC address. The pairing link is private and changes whenever the receiver restarts.
3. Choose **Start silent trial**. Tap **Hallway**, **Bathroom** or **Other room** when you reach that spot. Tap **Moving** while walking. Tap the selected label again to clear it. The label applies to subsequent readings until you change it, stop, or start calibration.
4. Stay in each spot for about 20 seconds. Repeat several times with the door open and closed. Include a walk past the doorway. The dashboard shows your labels alongside the detector output. Look for increasing sample counts.
5. Tap **Stop monitoring** and wait for **0 pending**. The PC writes a CSV in the project’s `data` folder. Tap **Disconnect PC** and choose **Stop receiver** on the dashboard when finished.

The receiver accepts new readings only after pairing. It uses encrypted HTTPS on TCP port 47881 with an ephemeral certificate verified by the app and a random per-run token. The dashboard listens on the PC's loopback address only. No cloud service is involved. Data can include precise coordinates and stays in the local CSV and the phone history. A temporary network interruption queues new rows in the phone process until it reconnects. If you close the app or restart the receiver before the queue drains, use the phone CSV to recover any missing data.

In the CSV, `user_label` is your independent location label. `zone` is the app’s confirmed state during monitoring. For calibration rows it denotes the intended calibration location. Use `monitor_sample` and `detection` rows for comparing labels to predictions. `label_changed` records each change. The phone still saves readings when no receiver is connected.

## Saved data and CSV

Tap **Testing & saved data** to see the live feed, labels, recent detections and calibrations. History stays visible after monitoring stops. Installing the update over v0.3.0 retains its last saved hallway and bathroom samples. Complete any missing samples shown in the app.

**Export CSV** saves the recorded history to a folder you choose. The file includes samples taken about every two seconds during monitoring, calibration samples and summaries, and confirmed detections. Rows include the Wi-Fi signal strength, band frequency, and an anonymous radio label. Location columns include the chosen Android fix and a separate GPS fix when available, with their coordinates, accuracy and age. Missing readings are blank. Times in the CSV are UTC.

Use **Share CSV** after saving to send the file. Exported coordinates can identify where the trial took place. **Clear recorded history** deletes saved recordings from the app, while keeping your active calibration and previously exported files.

## Build from source

Open the repository in Android Studio with Android SDK 35 installed. Use JDK 17 or newer. To build from a terminal, run `./gradlew assembleDebug` on macOS or Linux, or `gradlew.bat assembleDebug` on Windows. The APK is created in `app/build/outputs/apk/debug/`.

## Detector checks

The detector and CSV checks run with the JDK alone. From the repository root:

```sh
javac -d build/detector-checks app/src/main/java/app/bathroomsignal/Detector.java app/src/main/java/app/bathroomsignal/Calibrations.java app/src/main/java/app/bathroomsignal/TrialCalibration.java app/src/main/java/app/bathroomsignal/Csv.java tests/DetectorTrial.java tests/CsvTrial.java
java -cp build/detector-checks app.bathroomsignal.DetectorTrial
java -cp build/detector-checks app.bathroomsignal.CsvTrial
```
