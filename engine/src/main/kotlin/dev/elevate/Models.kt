package dev.elevate

import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable
enum class Mode(val label: String) {
    POINT("Point to point"), TRACK("Continuous"), PRECISION("Precision"), FLOOR("Building"), TERRAIN("Terrain")
}
@Serializable
enum class Profile(val label: String, val hz: Int, val locationMs: Long) {
    SAVER("Battery Saver", 12, 5000), BALANCED("Balanced", 25, 2000), HIGH("High Precision", 50, 1000)
}
@Serializable
enum class Units(val symbol: String, val scale: Double) {
    METRES("m",1.0), CENTIMETRES("cm",100.0), FEET("ft",3.280839895), INCHES("in",39.37007874)
}
@Serializable
data class Settings(
    val mode: Mode = Mode.POINT, val profile: Profile = Profile.BALANCED,
    val units: Units = Units.METRES, val window: Int = 10, val pressureMs: Int = 200,
    val heightA: Double = 0.0, val heightB: Double = 0.0, val run: Double? = null,
    val temperatureC: Double? = null, val useLocation: Boolean = false
) {
    val seconds get() = if (mode == Mode.PRECISION) max(20, window) else window
    val gps get() = mode != Mode.FLOOR && useLocation
}
@Serializable
data class Raw(val ns: Long, val type: String, val values: List<Float>, val status: Int)
@Serializable
data class Fix(
    val ns: Long, val utc: Long, val source: String, val lat: Double, val lon: Double,
    val ellipsoid: Double?, val hAcc: Double?, val vAcc: Double?, val speed: Double? = null,
    val bearing: Double? = null, val msl: Double? = null, val mslAcc: Double? = null,
    val used: Int? = null, val cn0: Double? = null
) {
    val horizontalGood get() = lat in -90.0..90.0 && lon in -180.0..180.0 && hAcc != null && hAcc > 0 && hAcc <= 35
    val good get() = horizontalGood && ellipsoid != null && ellipsoid.isFinite() && vAcc != null && vAcc > 0 && vAcc <= 20 &&
        (source != "gps" || ((used ?: 4) >= 4 && (cn0 ?: 25.0) >= 16))
    val noise get() = max(vAcc ?: 50.0, 2.0) * (if ((cn0 ?: 30.0) < 23) 1.6 else 1.0)
}
@Serializable
data class Altitude(val m: Double, val sigma: Double, val datum: String)
@Serializable
data class Motion(
    val up: Double? = null, val still: Boolean? = null, val walking: Boolean = false,
    val shock: Boolean = false, val covered: Boolean? = null, val tilt: Double? = null
)
@Serializable
data class Frame(
    val ns: Long, val utc: Long, val rawHpa: Double?, val hpa: Double?, val pressureSd: Double?,
    val tempK: Double, val fix: Fix?, val motion: Motion, val baro: Double?,
    val z: Double?, val velocity: Double?, val sigma: Double?, val absolute: Altitude?,
    val stable: Boolean, val warning: String?, val confidence: String, val pressureGain: Double,
    val gnssGain: Double, val drift: Double, val accelBias: Double, val sources: String, val pressureNs: Long? = null
)
fun Long.since(previous: Long) = (this - previous) * 1e-9
fun Collection<Double>.sd(): Double {
    if (size < 2) return 0.0
    val mean = average()
    return sqrt(sumOf { (it - mean).pow(2) } / (size - 1))
}
fun Collection<Double>.median(): Double {
    val v = sorted()
    return (v[v.size / 2] + v[(v.size - 1) / 2]) / 2
}
