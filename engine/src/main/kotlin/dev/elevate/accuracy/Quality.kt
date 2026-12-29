package dev.elevate.accuracy

import dev.elevate.*
import kotlin.math.*

object Quality {
    fun classify(sigma: Double?, stable: Boolean, warning: Boolean, pressure: Boolean,
                 motionKnown: Boolean, duration: Double, fix: Fix?): String {
        if (sigma == null || !sigma.isFinite()) return "Insufficient Data"
        if (!pressure) {
            if (fix?.good != true) return "Insufficient Data"
            return when {
                warning || sigma > 10 || fix.noise > 8 || fix.hAcc!! > 15 -> "Poor"
                stable && motionKnown && duration >= 10 && sigma <= 5 && fix.noise <= 4 && fix.hAcc <= 8 -> "Good"
                else -> "Moderate"
            }
        }
        val limit = when {
            warning || sigma > 1.5 -> 3
            !motionKnown || !stable || sigma > 0.55 -> 2
            sigma > 0.24 || duration < 18 || (fix != null && (!fix.good || (fix.hAcc ?: 99.0) > 10)) -> 1
            else -> 0
        }
        return listOf("Excellent","Good","Moderate","Poor")[limit]
    }

    fun driftSigma(seconds: Double) = 0.10 * abs(seconds) / 60
    fun pressureSigma(sdHpa: Double, p: Double, kelvin: Double, seconds: Double): Double {
        val spread = AtmosphereScale * kelvin * sdHpa / p
        return hypot(0.10, spread / sqrt(max(1.0,seconds / 2)))
    }
    private const val AtmosphereScale = 287.05 / 9.80665
}
