package dev.elevate.fusion

import dev.elevate.*
import dev.elevate.accuracy.Quality
import dev.elevate.calibration.*
import kotlin.math.*

/** Single-writer engine. All sensor times are elapsedRealtimeNanos. */
class FusionEngine(proximityLimit: Double? = null) {
    private val motion = MotionProcessor(proximityLimit)
    private val pressure = PressureFilter()
    private var filter = VerticalFilter()
    private var air: Double? = null
    private var humidity: Double? = null
    private var lastTick = -1L
    private var anchorP: Double? = null
    private var anchorZ = 0.0
    private var anchorT = 0.0
    private var gpsOrigin: Double? = null
    private var gpsNoise = 0.0
    private var lastFix: Fix? = null
    private var gpsRejected = false
    private var gpsTime = -10_000_000_000L
    private var pTime = gpsTime
    private var rejected = gpsTime
    private var start = -1L
    private var lastObservation = gpsTime
    private var altitudeAnchor: Calibration? = null

    /** A freshly observed reference replaces a noisy startup fix, preserving its error. */
    fun setGpsReference(height: Double, sigma: Double) {
        require(height.isFinite() && sigma.isFinite() && sigma > 0)
        gpsOrigin = height
        gpsNoise = sigma
        filter = VerticalFilter()
        gpsRejected = false
        lastObservation = lastTick
        anchorP = null
        start = lastTick
    }

    fun accept(r: Raw) {
        when (r.type) {
            "Pressure" -> pressure.accept(r.ns,r.values.first().toDouble())
            "Air temperature" -> air = r.values[0].toDouble().takeIf { it in -40.0..55.0 && r.status >= 1 }
            "Humidity" -> humidity = r.values[0].toDouble().takeIf { it in 0.0..100.0 && r.status >= 1 }
            else -> motion.accept(r)
        }
    }
    fun accept(f: Fix) {
        val old = lastFix
        if (old != null && (f.ns < old.ns || (f.ns.since(old.ns) < 0.8 &&
            old.good && (!f.good || f.noise >= old.noise)))) return
        lastFix = f
    }

    fun tick(ns: Long, utc: Long, settings: Settings, calibration: Calibration? = null): Frame {
        require(ns >= lastTick)
        val dt = if (lastTick < 0) 0.0 else ns.since(lastTick)
        lastTick = ns
        val m = motion.read(ns)
        val p = pressure.filtered?.takeIf { ns.since(pressure.time) in -0.05..2.5 }
        val fix = lastFix?.takeIf { settings.gps && ns.since(it.ns) in 0.0..7.0 }
        val sat = fix?.takeIf { it.good }
        val c = settings.temperatureC ?: air
        val temp = Atmosphere.virtualK(c ?: 15.0, if (c == null) null else humidity, p)
        val stableP = p != null && pressure.stable(ns)
        val stable = (stableP || (p == null && sat != null && (sat.speed ?: 0.0) < 0.7)) &&
            m.still != false && !m.shock
        if (start < 0 && (p != null || sat != null)) start = ns
        val elapsed = if (start >= 0) ns.since(start) else 0.0
        val recent = ns.since(lastObservation) < 2.5
        if (start >= 0) {
            if (!recent && p == null && sat == null) filter.coastStop(dt)
            else filter.predict(dt, if (recent && !m.shock) m.up else null, m.still != true)
        }
        if (p != null && anchorP == null) {
            anchorP = p
            anchorT = temp
            anchorZ = filter.height
        }
        val baro = p?.let { anchorZ + Atmosphere.height(anchorP!!,it,(anchorT+temp)/2) }
        val burst = ns < pressure.disturbedUntil
        val pressureSd = p?.let { pressure.sd }
        if (baro != null && pressure.time > pTime) {
            pTime = pressure.time
            val noise = 0.14 + min(0.7, (pressureSd ?: 0.0)*3) +
                (if (m.covered == true) 0.22 else 0.0) + (if (m.shock) 0.35 else 0.0)
            if (!burst && filter.pressure(baro, noise)) lastObservation = ns else rejected = ns
        }
        if (sat != null && sat.ns.since(gpsTime) >= (if (p == null) 0.8 else 5.0)) {
            if (gpsOrigin == null) {
                gpsOrigin = sat.ellipsoid!! - filter.height
                gpsNoise = sat.noise
            }
            gpsTime = sat.ns
            val obsNoise = hypot(sat.noise,gpsNoise) * (if (p != null) 2.5 else 1.0)
            filter.satellite(sat.ellipsoid!! - gpsOrigin!!, obsNoise)
            gpsRejected = filter.gnssGain == 0.0
            if (!gpsRejected) lastObservation = ns
            if (p != null && !burst && filter.gnssGain > 0) {
                val obs = sat.absolute()!!
                val old = altitudeAnchor
                val predicted = old?.at(p,temp,utc)
                if (old == null || (old.elevation.datum != "MSL" && obs.datum == "MSL")) {
                    altitudeAnchor = Calibration(utc,"GNSS",obs,p,temp)
                } else if (predicted != null && predicted.datum == obs.datum && utc-old.utc >= 60_000) {
                    val delta = obs.m - predicted.m
                    if (abs(delta) < 3.5*hypot(obs.sigma,predicted.sigma)) {
                        val weight = (predicted.sigma.pow(2)/(predicted.sigma.pow(2)+obs.sigma.pow(2))).coerceAtMost(0.25)
                        val blended = predicted.copy(m=predicted.m+weight*delta,
                            sigma=max(2.0,hypot((1-weight)*predicted.sigma,weight*obs.sigma)))
                        altitudeAnchor = Calibration(utc,"GNSS",blended,p,temp)
                    }
                }
            }
        }
        if (stable && m.still == true && abs(filter.speed) < 0.16 && (sat?.speed ?: 0.0) < 0.5 &&
            (p == null || abs(pressure.trend) < 0.010)) filter.stationary()
        val live = (p != null || sat != null) && ns.since(lastObservation) <= (if (p == null) 7.0 else 2.5)
        val absHeight = if (p != null) (calibration ?: altitudeAnchor)?.at(p,temp,utc) ?: sat?.absolute()
            else sat?.absolute()
        val warning = when {
            burst || ns.since(rejected) < 3 -> "Pressure disturbance or rejected innovation. Wait for fresh stable readings."
            p == null && sat == null -> "No usable pressure or vertical fix."
            m.shock -> "Sudden motion. Set the phone down."
            m.covered == true -> "Phone covered. Check the pressure port."
            p == null && sat != null && (sat.noise > 8 || sat.hAcc!! > 15) ->
                "Weak GPS fix. Move away from buildings and trees and wait for a clearer signal."
            p == null && sat != null && gpsRejected -> "GPS height jump rejected. Waiting for another fix."
            m.still == true && !stableP && (pressureSd ?: 0.0) > 0.08 ->
                "Pressure changing while still. Check ventilation, doors or lift motion."
            calibration != null && abs(utc - calibration.utc) > 3_600_000 -> "Check the age of the absolute pressure reference."
            else -> null
        }
        val sigma = if (!live) null else if (p == null) max(filter.sigma,hypot(gpsNoise,sat!!.noise))
            else hypot(hypot(filter.sigma,Quality.driftSigma(elapsed)),hypot(0.18,
                hypot(abs(baro!!-anchorZ) * (if (c == null) 0.05 else 0.02), if (warning != null) 0.8 else 0.0)))
        return Frame(ns,utc,pressure.raw.takeIf { p != null },p,pressureSd,temp,fix,m,baro,
            filter.height.takeIf { live },filter.speed.takeIf { live },sigma,absHeight,stable,warning,
            Quality.classify(sigma,stable,warning != null,p != null,m.still != null,elapsed,fix),
            if (p != null) filter.pressureGain else 0.0,if (sat != null) filter.gnssGain else 0.0,
            filter.drift,filter.bias,listOfNotNull(p?.let { "barometer" },sat?.source,m.up?.let { "imu" }).joinToString("+"),pressure.time.takeIf { p != null })
    }
}
