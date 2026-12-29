# Test evidence and limits

The deterministic simulator is in engine/src/test/kotlin/dev/elevate/Simulation.kt. Change the Scenario functions to prescribe height, sensor availability, added pressure, GNSS errors and acceleration bias. Pressure is synthesized by inverting the same hydrostatic model used for estimation. Tests therefore check implementation and behavior under controlled noise. They do not independently validate the atmospheric model.

## Engine replay

The default series has 10 samples per second, 0.012 hPa Gaussian pressure noise, acceleration bias 0.025 m/s² and acceleration noise SD 0.025 m/s². The seed is 41. The hill scenario uses a 24 m climb over 95 seconds, GNSS SD 3 m, a 150 m GNSS outlier at 30 seconds and a GNSS outage from 40 to 90 seconds. Endpoint tests use 5 s stable windows. The 2 h stationary test runs at 2 Hz.

Values below are metres for the entire live trace, including movement. SD is sample SD of signed error. Coverage is the fraction of available estimates within 1.96 model standard deviations of the simulated truth.

| Synthetic trajectory | MAE | RMSE | Max absolute | SD | Coverage |
| --- | ---: | ---: | ---: | ---: | ---: |
| +3.10 m staircase | 0.062 | 0.067 | 0.144 | 0.052 | 100% |
| −3.25 m floor | 0.099 | 0.113 | 0.236 | 0.056 | 100% |
| +15 m elevator | 0.173 | 0.249 | 0.547 | 0.240 | 100% |
| +24 m hill | 0.050 | 0.058 | 0.145 | 0.057 | 100% |

The initial slow-climb regression produced 0.652 m RMSE. A pressure trend guard on zero velocity updates removed most of that failure in this scenario. The A–B–A simulation uses a true rise of 4 m and 0.8 m/min equivalent linear atmospheric drift over a return interval of 52 s. Ten seeds yielded a corrected mean of 3.998 m and repeat SD of 0.018 m. The test checks closure against 0.69 m with ±0.13 m tolerance.

Full coverage in these simplified runs may indicate conservative estimates. Time-adjacent errors are correlated. The small repeat SD is conditional on identical simulated geometry and linear weather drift. It gives no basis for claiming centimetre accuracy on a device.

## GPS-only comparison in version 1.1

GnssTest compares the new estimator with the arithmetic mean on the same simulated fixes. The 300 deterministic trials have an 18 m true rise, a 20 s target per endpoint, independent 1 m SD site offsets, temporally correlated noise (coefficient 0.6), mixed reported accuracy (2.8 and 10 m) and a ±38 m spike at each endpoint in half the trials. The comparison isolates the estimator. It does not measure the old app end to end.

| Estimator | Mean absolute error | Root mean square error |
| --- | ---: | ---: |
| Equal-weight mean | 3.06 m | 3.79 m |
| Robust weighted estimate | 1.90 m | 2.38 m |

Both points finished in the target span in 257 of 300 trials. The model's nominal 95% range covered 299 of 300 simulated rises. This high coverage suggests conservative uncertainty for these inputs. There is no implied field coverage or accuracy guarantee. No real battery measurements were performed. Further tests cover weak fixes, abrupt spikes, duplicate providers, short and long gaps, motion, stationarity, failed closure and unresolved changes.

## Android verification

LocalIntegrationTest exercises Android runtime behavior with Robolectric. DeviceTest is an Android instrumentation suite for dashboard navigation, configuration, permissions in the installed manifest and activity recreation. Run connectedDebugAndroidTest against a fresh test install to avoid touching the mode on a personal field session. For raw hardware, operating-system throttling and field checks see [the field procedure](FIELD_VALIDATION.md).

## Verification in this workspace

The JVM suite ran 23 tests. All passed. The Android integration suite ran two tests with Robolectric on API 37. Both passed. The launch test checks that the activity installs a content view. The export test uses a synthetic location and pressure, then checks Room round trips, tracing, metadata edits, deletion, CSV contents, JSON decoding and GPX/KML parsing. XML parsing does not constitute validation against a full geospatial schema.

The device test APK was compiled separately. No physical device or emulator was connected to ADB, so on-device tests were not executed. Sensor accuracy, air-flow sensitivity, GNSS availability and datum conversion on an actual device, screen-off continuity, battery consumption, OS permission interactions and the share sheet require device trials.
