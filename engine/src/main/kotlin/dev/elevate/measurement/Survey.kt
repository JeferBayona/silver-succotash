package dev.elevate.measurement

import dev.elevate.*
import dev.elevate.accuracy.Quality
import dev.elevate.fusion.Atmosphere
import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable
data class Endpoint(
    val ns: Long, val utc: Long, val pressure: Double?, val kelvin: Double, val fix: Fix?,
    val absolute: Altitude?, val fused: Double?, val sd: Double, val sigma: Double,
    val duration: Double, val samples: Int, val motionChecked: Boolean,
    val warning: Boolean, val drift: Double, val rejected: Int = 0, val shift: Double? = null
)

/** A window must be consecutive. A rejected sample restarts it. */
class Window(private val seconds: Int) {
    private val rows = ArrayList<Frame>()
    private val gps = GnssWindow(seconds)
    val fixes get() = gps.count
    val guidance get() = gps.message
    var progress = 0.0
        private set
    fun push(f: Frame): Endpoint? {
        if (f.hpa == null) {
            rows.clear()
            val endpoint = gps.push(f)
            progress = gps.progress
            return endpoint
        }
        gps.reset()
        val prev = rows.lastOrNull()
        if (!f.stable || f.z == null || f.motion.covered == true ||
            (prev != null && (f.ns.since(prev.ns) > 1.3))) {
            rows.clear()
            progress = 0.0
            return null
        }
        rows += f
        val first = rows.first()
        val duration = f.ns.since(first.ns)
        progress = (duration / seconds).coerceAtMost(1.0)
        if (duration < seconds) return null
        val fixes = rows.mapNotNull { it.fix }.filter { it.horizontalGood }.distinctBy { it.ns }
        val best = fixes.minByOrNull { it.hAcc!! }
        val good = fixes.filter { it.good }
        val fix = (good.minByOrNull { it.noise } ?: best)?.let { ref ->
            if (good.isEmpty()) ref else ref.copy(ellipsoid = good.map { it.ellipsoid!! }.average())
        }
        val kelvin = rows.map { it.tempK }.average()
        val raw = rows.distinctBy { it.pressureNs ?: it.ns }.mapNotNull { it.rawHpa }
        if (raw.isNotEmpty() && raw.size < 3) return null
        val p = raw.takeIf { it.isNotEmpty() }?.let {
            val center = it.median()
            it.filter { v -> abs(v - center) < 0.16 }.takeIf { v -> v.isNotEmpty() }?.average()
        }
        if (p == null && good.size < 2) return null
        val sd = if (p != null) raw.map { Atmosphere.height(p,it,kelvin) }.sd()
            else good.map { it.ellipsoid!! }.sd()
        val sigma = if (p != null) Quality.pressureSigma(raw.sd(),p,kelvin,duration)
            else max(sd,fix!!.noise)
        val alt = f.absolute?.let { target ->
            val values = rows.mapNotNull { it.absolute }.filter { it.datum == target.datum }
            target.copy(m = values.map { it.m }.average(), sigma = values.maxOf { it.sigma })
        }
        return Endpoint(first.ns+(f.ns-first.ns)/2,(first.utc+f.utc)/2,p,kelvin,fix,alt,
            rows.mapNotNull { it.z }.average(),sd,sigma,duration,if (p != null) raw.size else good.size,
            rows.all { it.motion.still == true },rows.any { it.warning != null }, rows.map { it.drift }.average())
    }
}

fun distance(a: Fix, b: Fix): Double {
    val u = sin(Math.toRadians(b.lat-a.lat)/2).pow(2) + cos(Math.toRadians(a.lat)) *
        cos(Math.toRadians(b.lat)) * sin(Math.toRadians(b.lon-a.lon)/2).pow(2)
    return 12_742_017.6 * asin(sqrt(u.coerceIn(0.0,1.0)))
}
@Serializable
data class Slope(val run: Double, val runSigma: Double, val grade: Double? = null,
                 val gradeSigma: Double? = null, val angle: Double? = null,
                 val length: Double? = null, val lengthSigma: Double? = null, val angleSigma: Double? = null)

fun slope(rise: Double, sigma: Double, run: Double, runSigma: Double): Slope {
    if (run <= max(0.01,2*runSigma)) return Slope(run,runSigma)
    val ratio = rise/run
    val error = hypot(sigma,ratio*runSigma)/run
    val length = hypot(rise,run)
    return Slope(run,runSigma,100*ratio,100*error,Math.toDegrees(atan(ratio)),length,
        hypot(sigma*rise,runSigma*run)/length,Math.toDegrees(error/(1+ratio*ratio)))
}
@Serializable
data class Result(
    val a: Endpoint, val b: Endpoint, val rise: Double, val sigma: Double,
    val confidence: String, val slope: Slope?, val seconds: Double, val correction: Double,
    val closure: Double? = null, val back: Endpoint? = null, val closureSigma: Double? = null,
    val pressureBased: Boolean, val explanation: String? = null
)

object Survey {
    private fun gpsAssessment(points: List<Endpoint>, rise: Double, sigma: Double, closureFailed: Boolean): Pair<String,String> {
        val ratio = abs(rise)/sigma
        return when {
            closureFailed -> "Poor" to "Return to A disagrees with the reference. No correction applied. Repeat in open sky."
            points.any { it.warning || it.sigma > 8 } || sigma > 10 ->
                "Poor" to "GPS drift or high uncertainty. Move away from walls and trees and repeat both points."
            ratio <= 1.96 -> "Poor" to "The estimated 95% interval includes zero. GPS cannot resolve the direction. Try a longer window or a larger rise."
            points.any { !it.motionChecked } -> "Moderate" to "Direction resolved, but stationary motion could not be verified."
            points.any { it.samples < 10 || it.duration < 14.8 || (it.fix?.hAcc ?: 99.0) > 10 } ->
                "Moderate" to "Direction resolved. Use Precision mode and open sky for a stronger check."
            ratio < 3 || sigma > 5 -> "Moderate" to "Direction resolved. Repeat at B or return to A to check drift."
            else -> "Good" to "Rise exceeds three estimated standard deviations with consistent fixes. Local GPS bias can remain."
        }
    }

    fun measure(a: Endpoint,b: Endpoint,s: Settings,back: Endpoint? = null): Result? {
        val elapsed = b.ns.since(a.ns)
        if (elapsed <= 0) return null
        val pressure = a.pressure != null && b.pressure != null
        fun delta(end: Endpoint): Double? = if (pressure && end.pressure != null)
            Atmosphere.height(a.pressure,end.pressure,(a.kelvin+end.kelvin)/2)
        else if (!pressure && a.fix?.ellipsoid != null && end.fix?.ellipsoid != null &&
            (a.pressure == null || a.fix.good) && (end.pressure == null || end.fix.good))
            end.fix.ellipsoid - a.fix.ellipsoid else null
        val raw = delta(b) ?: return null
        val closure = back?.let { delta(it) ?: return null }
        if (back != null && back.ns <= b.ns) return null
        // Never use pressure precision as the error of a location-only observation.
        fun uncertainty(e: Endpoint) = if (pressure || e.pressure == null) e.sigma else e.fix!!.noise
        val closureSigma = back?.let { hypot(uncertainty(a),uncertainty(it)) }
        val closureFailed = !pressure && closure != null && abs(closure) > 2.5*closureSigma!!
        val fraction = if (back != null && !closureFailed) elapsed/back.ns.since(a.ns) else 0.0
        val correction = when {
            closure != null -> fraction*closure
            pressure && elapsed > 90 -> (b.drift-a.drift).coerceIn(-elapsed/300,elapsed/300)
            else -> 0.0
        }
        val rise = raw - correction + s.heightA - s.heightB
        val drift = if (pressure) Quality.driftSigma(elapsed) else 0.0
        val base = hypot(uncertainty(a),uncertainty(b))
        val extra = if (pressure) hypot(drift,abs(raw)*(if (s.temperatureC != null) 0.02 else 0.05)) else 0.0
        val disturbance = a.warning || b.warning || back?.warning == true || abs(closure ?: 0.0) > 0.8
        val sigma = hypot(hypot(base,extra),hypot((closureSigma ?: 0.0)*fraction,
            hypot(abs(closure ?: 0.0)*0.25,if (disturbance && pressure) 0.6 else 0.05)))
        val line = when {
            s.run != null -> slope(rise,sigma,s.run,max(0.01,s.run*0.005))
            a.fix?.horizontalGood == true && b.fix?.horizontalGood == true ->
                slope(rise,sigma,distance(a.fix,b.fix),hypot(a.fix.hAcc!!,b.fix.hAcc!!))
            else -> null
        }
        val gps = if (pressure) null else gpsAssessment(listOfNotNull(a,b,back),rise,sigma,closureFailed)
        return Result(a,b,rise,sigma,gps?.first ?: Quality.classify(sigma,true,disturbance,true,
            a.motionChecked && b.motionChecked,min(a.duration,b.duration),b.fix),
            line,elapsed,correction,closure,back,closureSigma,pressure,gps?.second)
    }
}
