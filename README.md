# Elevate Precision

An offline Android field notebook for measuring vertical displacement. It supports Android 8.0 and later. The pressure sensor is the preferred source for short moves. An accepted vertical location fix is a coarse fallback. A phone with neither source shows no elevation.

## Version 1.1 on a phone without a barometer

1. Install the new debug APK over the previous debug build. Keep the old app installed to retain its history.
2. In **Point to point** or **Precision**, tap **Enable precise GPS** if shown. Allow precise location while using the app. Leave Building mode for devices with a pressure sensor.
3. Stand still in open sky away from walls and trees. Choose **Use 20-second GPS averaging** or Precision mode. Wait for a usable vertical fix.
4. Tap **Set Reference Point**. Keep the phone still and uncovered until A locks. Move to B, hold it at the same height and tap **Measure Elevation**. The counter shows distinct fixes, with a short extension if the readings disagree.
5. Read the rise, estimated ± uncertainty and explanation. **Live GPS quality** describes the current location solution. **Confidence** on the completed result assesses support for the direction of the rise. A small height change can remain unresolved even with good GPS reception. Check repeated readings before relying on a result.

For GPS-only captures the app requests one position per second, then returns to the profile rate. Selecting High Precision is unnecessary for the faster endpoint sampling. The algorithm never classifies GPS-only measurements as Excellent. GPS cannot reliably measure small indoor height changes.

## Install and build

Install the supplied debug APK on a test phone, or open the project root in Android Studio with Android Gradle Plugin 9.5 support. Use JDK 21, Android SDK Platform 37.2 and Build Tools 37.0.0. Install platform tools for adb. The wrapper pins Gradle 9.9.4 and verifies its distribution checksum. The first build needs Google Maven and Maven Central. The JVM integration tests also download a Robolectric Android runtime.

```sh
./gradlew :engine:test :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest
adb install -r app/build/outputs/apk/debug/app-debug.apk
./gradlew :app:connectedDebugAndroidTest
```

Use gradlew.bat on Windows. Connected tests require an unlocked phone or emulator with a clean app data directory. Keep the phone connected through the test run. The debug build uses the build machine's debug key. A separately built APK may need a fresh install. Export valuable records before uninstalling. This build is for evaluation.

## First survey

1. Open the sliders at the top right. Choose display units, sampling profile and a 5–30 second endpoint window. For unequal phone heights enter both before setting A. Enter a measured **horizontal** run for a short slope. Empty run uses the positions at A and B. Clear a previous run when it no longer applies.
2. Precise location is optional and off initially. Enable it outdoors for coordinates, slope estimates and absolute reference. Grant activity recognition for step events and notification permission for visible tracking controls on supported releases. Building mode disables location acquisition. No background location permission is requested.
3. Select a mode in the dashboard menu. Hold the pressure vent clear of hands and clothing, keep the device still at A, then tap **Set Reference Point**. Movement restarts the window. A brief GPS gap can be tolerated. Keep the app visible for both endpoint captures.
4. Move to B. Use the same orientation and sensor height above the surface, or use the height inputs. Let pressure equalize. Tap **Measure Elevation**. The large result is then the ground rise from A to B. Positive is uphill. Altitudes at A and B refer to the phone. A new B can reuse the same A.
5. In **Precision**, use at least three captures of B. Inspect repeat SD. Optionally return to exactly A at the original sensor height, then tap **Return to A**. Closure estimates linear drift for the most recent B. A failed GPS closure check leaves that rise uncorrected. Large closure is a reason to repeat the survey.
6. Choose **Save Measurement**. **Export** during a session saves and ends it. With no active session it opens the latest record. History allows renaming, notes, comparison, graph review, export and deletion. Reset discards the open recording after confirmation and starts a fresh relative zero. It preserves absolute calibration.

### Other modes

- **Building** works offline with a pressure sensor. Keep away from vents, doors and fan jets. For lift rides wait outside the cabin for pressure to settle at each endpoint. A pressure step can look exactly like a floor change.
- **Terrain** shows rise, run, grade, angle and straight line length. A measured run is preferred. Grade is hidden when run is unresolved. Route length along a path is a different quantity.
- **Continuous** starts at the current phone height. Start Tracking records through screen-off in a foreground service. Pause omits elapsed time and gain/loss while paused. Resume at the same spot to avoid a discontinuity in relative height. Save to stop. When the system kills a process, completed batches remain in History as an interrupted session. Recording does not restart automatically.
- **Traces** offers a scrubber and three time ranges. Elevation compares fused and pressure-derived relative height. Pressure compares raw and low-pass readings. The GNSS page plots WGS84 ellipsoid heights. Fused altitude follows the available absolute datum. View all underlying acquisition events in the export.
- **Sensors** shows actual hardware, recent rates, sensor status, first-channel noise, GNSS signals, gains and battery change. Sensor status is vendor reported. Battery drop is the whole device's charge change.

## Calibration

Set Reference is a relative operation. Use **Calibrate** for an absolute pressure reference. Benchmark and manual methods require the known phone altitude above mean sea level and its estimated one-sigma uncertainty. GNSS calibration uses a recent quality-screened fix. External calibration needs a simultaneous pressure reading in hPa at a known reference altitude, with uncertainty expressed in equivalent vertical units. Sea level pressure uses altitude zero. Refresh old references as conditions change. The wizard stores these references separately from the per-session endpoint information.

The app labels mean sea level (MSL) and WGS84 ellipsoid heights separately. Only a provider reading or supported Android conversion can turn a GNSS height into MSL. Without a reference it is possible to measure a rise while absolute altitude remains unavailable. No battery temperature or assumed sea-level pressure is used as a measurement.

## Privacy and storage

There is no account, server, map download or app Internet permission. Android location and Play services, when enabled, are controlled by the device's own settings. Room and Preferences DataStore live in private app storage. Backups are disabled. Raw event recording starts with a survey or track. Dashboard preview alone is transient. Batch writes occur every five seconds or 1,400 events, whichever comes first. Monitor free space on long surveys.

CSV and JSON preserve raw events, derived frames, settings, calibration and sensor availability. CSV is a tagged stream with session, frame, location and raw rows. Read the detail_json column for nested values. JSON contains a summary and ordered batches. GPX and KML are geographical views with one point per accepted horizontal fix and extra measurement fields. They omit unavailable MSL heights and require positions. Sharing explicitly grants the chosen Android app access to a private cache copy. Old copies are pruned on a later export after 24 hours. Deleting a record cannot recall copies already shared.

## Engineering

- [Design and equations](docs/ENGINEERING.md)
- [Validation protocol](docs/FIELD_VALIDATION.md)
- [Test report and limitations](docs/TESTING.md)
- [Implementation plan](docs/PLAN.md)

The :engine module is Kotlin/JVM with no Android dependency. The :app module contains device adapters, recorder, Room and DataStore persistence, stream exporters, an AndroidViewModel and Material 3 screens. Raw GNSS pseudoranges are deliberately excluded. See the engineering notes for the rationale and the empirical constants that need field validation.

### Running the packaged device tests

The two supplied APKs share a debug certificate. Only the main APK is needed to use the app. On a dedicated test device install both files and start AndroidJUnitRunner.

```sh
adb install -r ElevatePrecision-debug.apk
adb install -r ElevatePrecision-instrumentation.apk
adb shell am instrument -w dev.elevate.precision.test/androidx.test.runner.AndroidJUnitRunner
```
