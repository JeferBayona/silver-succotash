package dev.elevate.calibration

import dev.elevate.*
import dev.elevate.accuracy.Quality
import dev.elevate.fusion.Atmosphere
import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable
data class Calibration(val utc: Long, val kind: String, val elevation: Altitude,
                       val pressure: Double, val kelvin: Double) {
    fun at(p: Double, temp: Double, now: Long): Altitude {
        val rise = Atmosphere.height(pressure,p,(temp + kelvin)/2)
        val drift = Quality.driftSigma((now-utc)/1000.0)
        return elevation.copy(m = elevation.m + rise,
            sigma = hypot(hypot(elevation.sigma, drift), hypot(0.2,abs(rise)*0.04)))
    }
}
fun Fix.absolute(): Altitude? {
    if (!good) return null
    return if (msl != null) Altitude(msl, max(noise, mslAcc ?: noise+1),"MSL")
    else Altitude(ellipsoid!!,noise,"WGS84 ellipsoid")
}
