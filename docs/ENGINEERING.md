# Measurement model and implementation notes

## Data path and clocks

DeviceSensors exposes Android sensor events in their native units. PositionSource obtains GPS fixes and, if installed, Play services high-accuracy fused fixes. Sensor callbacks, the Recorder and the state estimator have one writer on the main looper. Conversion to MSL and ordered compression and database work run off the main thread. The ViewModel exposes immutable StateFlow snapshots. Room holds a session header, compressed event blocks and absolute references. Preferences DataStore holds acquisition and display settings.

Use elapsedRealtimeNanos for elapsed times. Location.elapsedRealtimeNanos, SensorEvent.timestamp and ticks share the boot clock. Frame UTC is wall time in milliseconds. Raw sensor UTC in CSV is inferred from a nearby frame, so a system clock adjustment can affect that field. Every raw event retains its original monotonic timestamp. Reject non-increasing timestamps by stream. Filter ticks target 100 ms (200 ms in GPS-only point modes on phones without pressure hardware), relaxing to 400 ms after 15 stationary seconds outside capture except in High Precision. Motion sampling requests 12, 25 or 50 Hz and idle sampling requests 10 Hz. GNSS requests 5, 2 or 1 second spacing. A GPS-only point capture temporarily requests 1 s spacing. On devices without a barometer, non-track motion acquisition is capped at 20 Hz. Pausing a track releases the listeners. Diagnostics refresh at most once per second while visible and battery polling is limited to once per 15 s. The selected pressure interval is 50–1000 ms, at least 500 ms during reduced sampling. Rates are hints to Android. Requested 20 Hz pressure is recorded at source rate, with at most one new pressure observation assimilated per filter tick. Endpoint statistics use the latest distinct observation at each tick. This prevents counting held values multiple times.

No automatic sensor simulator runs in the Android app. Missing values are nullable. Availability describes installed hardware, while sources in each frame describe usable inputs. The current low-rate display uses a bounded buffer. Stored traces are subsampled for large records. Export reads one block at a time. A partial wake lock is renewed during user-started continuous recording. Location mode uses a location foreground service from a visible activity. Offline recording uses specialUse on Android 14 and later. Review special-use store declarations before any Play distribution. No background start or reboot receiver is installed.

## Atmospheric model

For upstream and downstream pressures in the same units,

    z = (Rd Tv / g) ln(P1/P2)
    Rd = 287.05 J kg⁻¹ K⁻¹
    g = 9.80665 m s⁻²

The hydrostatic, ideal-gas approximation assumes a representative mean layer temperature, approximately constant g and a shared air mass. Internally pressure follows Android's hPa convention and time differences use seconds. Height is in metres and positive up. The two endpoint temperatures are averaged. Manual temperature takes priority over reliable ambient readings within −40 to 55 °C. Without either, use 288.15 K. When reliable relative humidity RH and temperature are both available, estimate virtual temperature with a Magnus water-vapour approximation, c in Celsius and e in hPa.

    e = RH / 100 × 6.112 exp(17.67c / (c + 243.5))
    Tv = (c + 273.15) / (1 − 0.378e/P)

Humidity outside 0–100% is ignored. Sensor self-heating, thermal lag, saturated cold air and nonuniform vertical temperature can bias this approximation. No battery-temperature input exists. Neither the displayed decimal places nor the sensor resolution measures accuracy.

Raw pressure must lie in 250–1150 hPa. A three-sample median feeds a first-order low-pass with gain 1 − exp(−dt/0.32). Gaps above 2.5 s reset this smoother. A deviation from the preceding median exceeding 0.27 + 1.25 dt hPa flags a five-second disturbance. That interval is excluded from pressure updates and endpoint capture. On the 2.6 s median history require at least three values spanning 1.4 s, SD below 0.055 hPa, end-to-end change below 0.075 hPa and absolute least-squares trend below 0.020 hPa/s. A stationary motion report during rapid pressure movement also triggers a warning. These rules cannot identify the cause. An elevator can move at constant speed and a ventilated room can have a different static pressure.

## Motion and linear Kalman filter

A rotation vector quaternion (x,y,z,w) gives world up in device coordinates by normalizing the third rotation-matrix row.

    u = [2(xz − wy), 2(yz + wx), 1 − 2(x² + y²)]
    a_up = u · a_linear

Fallbacks are game rotation, normalized gravity and a 0.9 s low-pass of raw acceleration. Prefer Android linear acceleration. Otherwise subtract u times measured gravity magnitude or standard g. Magnetic north is irrelevant to the projection. Magnetometer readings are preserved for diagnostics, and the system rotation vector can use them internally. A gyro speed above 0.12 rad/s or linear acceleration above 0.25 m/s² breaks quiet time. Quiet eligibility needs 0.25 s since motion, 1 s since the last step and another 1.2 s sustained quiet. A step in the previous 1.6 s or a recent acceleration over 1.1 m/s² indicates likely walking or brisk motion. Magnitude above 4.5 m/s² flags a 1.5 s shock. Missing motion samples after 0.6 s yield unknown motion. Near proximity below min(5 cm, device maximum range) flags possible cover. It provides no range to ground.

The linear state is x = [z, v, b_a, b_p] in m, m/s, m/s² and m. The pressure observation includes a slowly varying height bias. With time increment d and measured acceleration clipped to ±4 m/s²,

    F = [[1,d,−d²/2,0], [0,1,−d,0], [0,0,1,0], [0,0,0,1]]
    x' = F x + [d²/2,d,0,0]ᵀ a_up
    P' = F P Fᵀ + Q

When acceleration is absent or shocked, remove the input and its bias coupling. Initial covariance diagonal is [1,1,0.05,0.01]. Q uses integrated white acceleration q times [[d³/3,d²/2],[d²/2,d]], q = 1.5 moving or without IMU, 0.18 quiet. Random walk variances are 0.00008d for accelerometer bias and 0.00025d for pressure bias. Bias magnitude is clipped to 0.6 m/s². Prediction gaps over 1.5 s reset speed and inflate height variance by (2d)². With neither recent observations nor a usable source the speed is stopped, uncertainty grows, and the display withholds position. The engine never uses free-running inertial double integration as a height solution.

    Hpressure = [1,0,0,1]     Hlocation = [1,0,0,0]     Hstill = [0,1,0,0]
    residual = observation − H x'
    S = H P' Hᵀ + σobs²
    K = P' Hᵀ / S
    x = x' + K residual
    P = P' − K H P'

Pressure standard deviation for filtering is 0.14 + min(0.7,3 SD_hPa) metres, plus 0.22 when covered and 0.35 for shock. Innovations above 4.5√S are gated. Four consecutive rejects inflate variance for reacquisition. A zero velocity observation uses σ = 0.045 m/s with gate 5√S only when the motion and stability checks pass, speed magnitude is below 0.16 m/s, ground speed is below 0.5 m/s when present and the absolute pressure trend is below 0.010 hPa/s when present. Displayed gains are the last position component of K for each active source. They are sequential and need not sum to one.

## GNSS and absolute calibration

Use horizontal fixes with 0 < reported horizontal error ≤ 35 m. Vertical use requires ellipsoid altitude and 0 < reported vertical error ≤ 20 m. When available for GPS, require four used satellites and mean used C/N₀ ≥ 16 dB-Hz. The effective vertical error has a 2 m floor and a 1.6 multiplier below 23 dB-Hz. The two providers are correlated. Retain raw fixes but assimilate at most one vertical fix per 5 s with pressure, per 0.8 s otherwise. Incoming fixes older than the latest are ignored. A fix expires after 7 s. Anchor the first ellipsoidal fix to the current relative state. Use root sum squares of initial and current vertical errors and a 2.5 multiplier when pressure is present. Gate innovations above 3.5√S. These rules downweight ordinary poor geometry but cannot catch all multipath.

The filter uses consistent ellipsoid differences. For absolute results prefer Android Location MSL fields or API 34+ AltitudeConverter, executed off main. Otherwise show WGS84 ellipsoid. A GNSS absolute pressure anchor is refreshed at most once per minute using compatible datum, innovation gating and at most 25% new weight. A newly available MSL solution can replace an ellipsoid anchor. An explicit calibration overrides automatic anchors. For calibration height H₀ at pressure P₀, H = H₀ + z(P₀,P). Combine reference uncertainty, 0.20 m residual error, 4% of pressure-derived rise and 0.10 m per minute of reference age in quadrature. This conservative drift allowance makes old references visibly less useful. The user must verify the altitude datum of external references.

Raw pseudorange and carrier-phase fixes would need trustworthy receiver clock and bias estimates, cycle-slip handling, ephemerides, antenna characterization and often differential corrections. This application has no such corrections or validation. It uses platform positions and satellite status instead. Mixing uncorrected raw ranges into a pressure survey would lack scientific justification.

## Endpoints, uncertainty and closure

Capture a consecutive stable window, with no gap over 1.3 s. Precision mode enforces at least 20 s. Reject covered devices. On barometer-equipped devices trim pressures farther than 0.16 hPa from the window median, then use the mean of the remaining distinct pressure observations. The raw SD remains available. Pressure windows use the best reported horizontal position. The GPS-only estimator is described below. Endpoints require a common vertical source. The ground rise is

    rise = z_AB − correction + phoneHeightA − phoneHeightB

With an independent return to A at the same phone height, closure C = z_AA′ and correction = C (tB − tA)/(tA′ − tA) using window midpoints. This assumes linear time drift. GPS closure beyond 2.5 times the combined A and return uncertainty is flagged and excluded from the correction. Otherwise for pressure windows separated by over 90 s, subtract the estimated pressure bias change bounded to ±0.20 m/min. Real elevation and environmental drift cannot always be identified separately on one phone. A clean closure can still hide a pressure offset local to B.

Estimated pressure endpoint σ = hypot(0.10, Rd Tv SD_P / (g P √max(1,duration/2))). This allows one effective independent reading per two seconds. Combine endpoint uncertainties, 0.10 m/min drift, temperature allowance of 5% of absolute rise (2% with manual air temperature), and a 0.05 m placement allowance in quadrature. A warning or closure over 0.8 m replaces placement allowance with 0.6 m for pressure. For A–B–A add the closure endpoint uncertainty scaled by the interpolation fraction and 25% of absolute closure in quadrature. This approximates dependence conservatively. For GNSS-only differences use the RSS of effective fix errors. Live pressure estimates combine Kalman height variance, drift, temperature, a 0.18 m floor and a 0.8 m warning term. GNSS-only estimates have at least the combined reference and fix error.

These values are engineering estimates, not instrument certifications. The 1.96σ interval assumes centered Gaussian errors. Wind, pressure offsets, phone height errors and correlated drift can invalidate it. For pressure measurements confidence is Insufficient Data without an estimate, Poor for warnings or σ > 1.5 m, Moderate without verified motion or stability or if σ > 0.55 m, Good for σ > 0.24 m, short windows under 18 s or degraded available positioning, and Excellent otherwise. Horizontal confidence is evaluated separately by the run gate. None of the labels implies experimentally verified accuracy.

## GPS-only capture and confidence in version 1.1

A window starts at the first stationary tick after capture begins. The estimator accepts fresh, quality-screened vertical observations no older than 2.5 s, timestamped within the window. Fixes within 0.8 s of one another share an epoch, with preference for lower estimated noise. Stored raw events remain unchanged. Movement, cover, a frame gap beyond 1.3 s or a location gap beyond 7 s restarts accumulation. A shorter GPS dropout skips observations. The bounded buffer holds at most 64 epochs. Require at least five retained fixes spanning at least 75% of the configured period and a total observed span within 0.15 s of the target or longer.

Let m be the median ellipsoidal height, d the median effective reported noise, and q = 1.4826 median(|height − m|). Remove samples beyond max(4 m, 3.5 max(q,d)). For each remaining observation i with noise σᵢ, apply the following weight.

    wᵢ = min(1, 1.5 max(d,q) / max(0.001,|heightᵢ − m|)) / max(d/2, σᵢ)²
    z = Σ(wᵢ heightᵢ) / Σwᵢ
    n_eff = min((Σwᵢ)² / Σwᵢ², max(1, span_seconds / 5))
    σ_epoch = sqrt(Σ(wᵢ σᵢ²) / Σwᵢ)
    σ_point = max(1.5 m, max(SD,σ_epoch) sqrt(0.36 + 0.64/n_eff), shift/2)

SD is the retained height sample SD. Shift is the absolute difference between the early and late half-window medians. A 60% common noise component and 1.5 m minimum error limit how much averaging can improve the uncertainty. These are conservative engineering assumptions pending field calibration. A shift over 2σ_epoch, SD over 1.8σ_epoch or more than 25% rejected triggers up to eight extra seconds and a warning if instability persists. Insufficient valid samples can require waiting longer. The measured A reference replaces a potentially noisy first fix in the live filter.

Latitude uses the weighted mean and longitude uses a weighted circular mean across the dateline. Horizontal uncertainty is at least the weighted RMS reported horizontal accuracy and the RMS scatter around the center. A median of observed ellipsoid minus MSL offsets converts the endpoint for display where available. Relative differences always use ellipsoidal heights. The GPS-only result combines the two endpoint errors, placement allowance and optional closure terms. This model cannot detect a constant site-specific multipath bias.

Live GPS quality uses accepted fixes, current uncertainty and stability. No fix yields Insufficient Data. Warnings, over 10 m relative uncertainty, over 8 m fix noise or over 15 m horizontal error give Poor. Good requires verified stability, at least 10 s elapsed, at most 5 m uncertainty, 4 m fix noise and 8 m horizontal error. Other usable fixes give Moderate.

A completed GPS result is Poor if closure fails, any point warns or exceeds 8 m uncertainty, combined uncertainty exceeds 10 m, or the estimated 95% interval includes zero. Otherwise it is Moderate unless all points have verified stationarity, at least 10 fixes spanning at least 14.8 s and horizontal uncertainty at most 10 m. Good also requires |rise| ≥ 3σ and combined uncertainty at most 5 m. The rating addresses the direction and strength of the measured change. It cannot establish survey-grade absolute accuracy. Older saved results retain their original labels.

## Geometry and accumulation

Horizontal run D uses a user measurement or a haversine distance on a sphere of radius 6,371,008.8 m. Use D uncertainty σD = max(0.01 m,0.005D) for manual input, otherwise RSS of both horizontal errors. Suppress grade, angle and length when D ≤ max(0.01 m,2σD). For rise h,

    r = h/D                     σr = hypot(σh,r σD)/D
    grade = 100 r               σgrade = 100 σr
    angle = atan(r) × 180/π     σangle = σr/(1+r²) × 180/π
    length L = hypot(h,D)       σL = hypot(h σh,D σD)/L

This first-order independent-error model ignores covariance between GNSS axes. The length is a straight chord approximation over a local run, not terrain path length.

Continuous gain and loss use signed changes from the last accepted height. The deadband is max(0.5 m, 2 max(0.2 m,8.5 SD_hPa)) with pressure or twice the estimated uncertainty without it. Stable stationary changes below 0.8 m are ignored. Shocks, gaps and gated pressure bursts break the accumulation segment. Extremes carry the maximum observed uncertainty. Total uncertainties use RSS of accepted increments with √2 endpoint factor, with a floor at the extreme uncertainty. Thresholding can miss small stairs or reversals. Horizontal track distance uses jumps exceeding twice the combined position errors while motion is not classified as still. This can undercount curved or short routes. These thresholds and all process-noise constants require field tuning across devices.
