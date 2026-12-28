package dev.elevate.fusion

import kotlin.math.*

/** Linear error model [up, up speed, accelerometer bias, pressure height bias]. */
class VerticalFilter {
    private val x = DoubleArray(4)
    private var p = Array(4) { i -> DoubleArray(4) { j -> if (i == j) doubleArrayOf(1.0,1.0,0.05,0.01)[i] else 0.0 } }
    val height get() = x[0]
    val speed get() = x[1]
    val bias get() = x[2]
    val drift get() = x[3]
    val sigma get() = sqrt(max(0.0,p[0][0]))
    var pressureGain = 0.0
        private set
    var gnssGain = 0.0
        private set
    private var misses = 0

    fun coastStop(dt: Double) {
        x[1] = 0.0
        p[0][0] += 4*dt
        p[1][1] += dt
    }
    fun predict(dt: Double, acceleration: Double?, moving: Boolean) {
        if (dt <= 0) return
        if (dt > 1.5) {
            x[1] = 0.0
            p[0][0] += (dt * 2).pow(2)
            p[1][1] += 1
            return
        }
        val half = dt * dt / 2
        val a = if (acceleration == null) 0.0 else acceleration.coerceIn(-4.0,4.0) - x[2]
        x[0] += dt * x[1] + half * a
        x[1] += dt * a
        val f = Array(4) { i -> DoubleArray(4) { if (it == i) 1.0 else 0.0 } }
        f[0][1] = dt
        if (acceleration != null) {
            f[0][2] = -half
            f[1][2] = -dt
        }
        val fp = Array(4) { i -> DoubleArray(4) { j -> (0..3).sumOf { k -> f[i][k]*p[k][j] } } }
        p = Array(4) { i -> DoubleArray(4) { j -> (0..3).sumOf { k -> fp[i][k]*f[j][k] } } }
        val q = if (moving || acceleration == null) 1.5 else 0.18
        p[0][0] += q*dt*dt*dt/3
        p[0][1] += q*half
        p[1][0] += q*half
        p[1][1] += q*dt
        p[2][2] += 0.00008*dt
        p[3][3] += 0.00025*dt
    }

    private fun update(z: Double, h: DoubleArray, std: Double, gate: Double): Double? {
        val residual = z - h.indices.sumOf { h[it]*x[it] }
        val ph = DoubleArray(4) { i -> h.indices.sumOf { p[i][it]*h[it] } }
        val s = std*std + h.indices.sumOf { ph[it]*h[it] }
        if (s <= 0 || abs(residual) > gate * sqrt(s)) return null
        for (i in 0..3) {
            x[i] += ph[i]*residual/s
            for (j in 0..3) p[i][j] -= ph[i]*ph[j]/s
        }
        x[2] = x[2].coerceIn(-0.6,0.6)
        return ph[0]/s
    }
    fun pressure(z: Double, std: Double): Boolean {
        val h = doubleArrayOf(1.0,0.0,0.0,1.0)
        val k = update(z,h,std,4.5)
        pressureGain = k ?: 0.0
        if (k == null) {
            if (++misses >= 4) p[0][0] += max(1.0,(z-height-drift).pow(2)/4)
            return false
        }
        misses = 0
        return true
    }
    fun satellite(z: Double, std: Double) {
        gnssGain = update(z,doubleArrayOf(1.0,0.0,0.0,0.0),std,3.5) ?: 0.0
    }
    fun stationary() { update(0.0,doubleArrayOf(0.0,1.0,0.0,0.0),0.045,5.0) }
}
