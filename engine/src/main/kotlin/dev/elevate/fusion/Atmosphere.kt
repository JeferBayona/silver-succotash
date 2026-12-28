package dev.elevate.fusion

import dev.elevate.*
import kotlin.math.*

object Atmosphere {
    const val R = 287.05
    const val G = 9.80665
    fun height(p1: Double, p2: Double, kelvin: Double): Double {
        require(p1 > 0 && p2 > 0 && kelvin > 0)
        return R * kelvin / G * ln(p1 / p2)
    }
    fun virtualK(c: Double, humidity: Double?, p: Double?): Double {
        val vapour = if (humidity != null && p != null)
            humidity / 100 * 6.112 * exp(17.67 * c / (c + 243.5)) else 0.0
        return (c + 273.15) / (1 - 0.378 * vapour / (p ?: 1013.25))
    }
}

class PressureFilter {
    private val recent = ArrayDeque<Pair<Long,Double>>()
    private val tails = ArrayDeque<Double>()
    var time = -10_000_000_000L
        private set
    var raw: Double? = null
        private set
    var filtered: Double? = null
        private set
    var disturbedUntil = 0L
        private set
    val sd get() = recent.map { it.second }.sd()
    // Least-squares trend in hPa/s. Constant-speed travel can look inertially quiet.
    val trend: Double get() {
        if (recent.size < 3) return Double.POSITIVE_INFINITY
        val center = recent.map { it.first.since(time) }.average()
        val mean = recent.map { it.second }.average()
        val variance = recent.sumOf { (it.first.since(time)-center).pow(2) }
        return recent.sumOf { (it.first.since(time)-center)*(it.second-mean) } / max(variance,1e-9)
    }
    fun stable(t: Long): Boolean = recent.size >= 3 && time.since(recent.first().first) >= 1.4 &&
        sd < 0.055 && abs(trend) < 0.020 && abs(recent.last().second - recent.first().second) < 0.075 && t > disturbedUntil

    fun accept(t: Long, p: Double) {
        if (t <= time || p !in 250.0..1150.0) return
        val dt = t.since(time)
        if (dt > 2.5) {
            tails.clear()
            recent.clear()
            filtered = null
        }
        raw = p
        if (tails.isNotEmpty() && abs(p - tails.median()) > 0.27 + 1.25 * dt)
            disturbedUntil = t + 5_000_000_000L
        tails.addLast(p)
        if (tails.size > 3) tails.removeFirst()
        val median = tails.median()
        val alpha = 1 - exp(-dt / 0.32)
        filtered = filtered?.let { it + alpha * (median - it) } ?: median
        time = t
        recent.add(t to median)
        while (t.since(recent.first().first) > 2.6) recent.removeFirst()
    }
}
