# Field validation protocol

## Scope

Validate each phone and firmware combination separately. Define the intended use, tolerable absolute error and required interval coverage before looking at results. A claimed uncertainty represents a model until field measurements establish its calibration. An ordinary phone cannot substitute for a survey instrument in safety-critical work.

## Reference and traceability

1. Mark A, B and a check point using stable surfaces. Use a calibrated surveyor's level and staff, a verified horizontal laser plane with a graduated rod, or a traceable survey control network. Record instrument serial number, calibration date, resolution, uncertainty, staff scale and operator. Check the instrument according to its manufacturer before and after each test.
2. For optical leveling, balance backsight and foresight distances. At each setup record the reading on the backsight and foresight. Reference rise is the sum of backsights minus the sum of foresights. Reverse the run with independent setups and close on known control. Reject or investigate instrument misclosure according to the survey plan. Use a tape or an EDM reduced to horizontal for run. A laser slant range by itself is insufficient.
3. Measure the height of the phone's pressure inlet above each mark with a rigid jig. Use identical orientation and placement first. Repeat with deliberately unequal heights entered in settings. Check for obstructions. Record shaded air temperature, relative humidity, time, wind, door position, HVAC state, battery, device case and an independent stationary barometer if available.
4. For absolute tests, record datum, geoid model and benchmark epoch. Add the sensor height above the mark. Reserve independent checkpoints. Never evaluate the absolute calibration on the benchmark that defined it. Compare MSL to MSL and ellipsoid to ellipsoid.

## Trials

Use at least ten independent A–B–A runs per condition as a pilot, then select sample size based on observed variance and the desired precision of the study. Vary order and direction. For performance claims use separate sites, devices and days held out from tuning. Keep the operator blind to the expected reading where possible.

| Condition | Procedure | Inspect |
| --- | --- | --- |
| Stationary | Leave a phone on a flat surface for 30 minutes and repeat for two hours | apparent gain, velocity, drift, false motion and battery |
| Steps and floors | Survey individual steps, a flight and several floors in both directions | signed error, missed small rises and repeatability |
| Lift | Measure floor marks outside the cabin, log a continuous trip separately | transient pressure, settle time, sign and gate recovery |
| Outdoor hill | Survey a sequence of waypoints and the reverse traverse | GNSS outages, cumulative gain, loss and reference drift |
| Short slope | Measure short level and inclined runs by tape, then try GNSS alone | uncertainty gate, angular and grade error |
| Position and motion | Repeat face up, tilted, hand-held, in a pocket, at different heights and after abrupt movement | cover warnings, height correction and attitude recovery |
| Pressure disturbance | Repeat in ordinary airflow near a door or vent and during weather change | warning sensitivity, closure and remaining bias |
| Missing sources | Disable location, try poor sky view, then use hardware without pressure or without an IMU | explicit missing data, uncertainty and recovery |
| Lifecycle | Rotate, background, lock screen for 30 min, pause and resume, interrupt process between writes, decline permissions | timestamps, missing batches, foreground notification and battery |
| Storage | Compare all four exports against Room records, including Unicode notes, empty location and long records | units, gaps, datum, timestamps and file sharing |

Use a safe stationary support and an observer when moving. Avoid looking at the screen on stairs. Do not obstruct lift doors or tamper with ventilation.

## Analysis

Save complete CSV or JSON and a separate reference log. Preserve all trials, including rejected readings, timeouts and failed captures. For continuous trials, synchronize the reference and phone clocks at both ends and compare at common times. Report lag separately. Do not shift traces after observing errors. Partition by device, motion, weather, mode and confidence class.

For signed error eᵢ = measuredᵢ − referenceᵢ, report mean bias, MAE = mean(|e|), RMSE = √mean(e²), max |e|, sample SD = √[Σ(e−mean(e))²/(n−1)] and repeated-reading SD at fixed points. Report uncorrected return-to-A closure, corrected and uncorrected A–B error, median settle time, rejection rate and missing-data duration. Compare coverage using |e| ≤ k hypot(σapp,σref) for k = 1 and 1.96 with independent reference uncertainty. Account for correlated samples by aggregating over independent runs, or by a block bootstrap. Include confidence intervals on coverage. Report biases and scatter together.

If coverage is poor, inspect time alignment, pressure offsets, portability of the temperature model and antenna multipath before tuning. Re-run the entire protocol on untouched trials following any changes. Keep results specific to the tested conditions.

## Suggested field log

```csv
trial_id,session_id,device,os,mode,profile,window_s,operator,ref_instrument,datum,ref_rise_m,ref_sigma_m,run_m,height_a_m,height_b_m,temp_c,rh_percent,wind,hvac,case,orientation,start_time_utc,measured_m,sigma_m,closure_m,confidence,status,notes
```
