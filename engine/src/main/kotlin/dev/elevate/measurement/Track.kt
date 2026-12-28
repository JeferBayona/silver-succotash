package dev.elevate.measurement

import dev.elevate.*
import kotlinx.serialization.Serializable
import kotlin.math.*

@Serializable
data class Totals(val min: Double = 0.0, val max: Double = 0.0, val gain: Double = 0.0,
                  val loss: Double = 0.0, val distance: Double? = null, val seconds: Double = 0.0,
                  val extremeSigma: Double = 0.0, val sumSigma: Double = 0.0)

class Track {
    var totals = Totals()
        private set
    private var last = -1L
    private var mark: Double? = null
    private var point: Fix? = null
    private var blocked = false
    fun pause() {
        last = -1L
        mark = null
        point = null
    }
    fun add(f: Frame) {
        val dt = if (last < 0) 0.0 else f.ns.since(last)
        last = f.ns
        totals = totals.copy(seconds = totals.seconds + max(0.0,dt))
        val z = f.z
        if (z == null || f.sigma == null || f.motion.shock || f.warning?.startsWith("Pressure disturbance") == true) {
            blocked = true
            return
        }
        val previous = mark
        val step = z - (previous ?: z)
        val threshold = max(0.5, if (f.hpa != null) 2*max(0.2,(f.pressureSd ?: 0.0)*8.5) else f.sigma*2)
        val changed = !blocked && abs(step) >= threshold && !(f.stable && f.motion.still == true && abs(step) < 0.8)
        if (changed || previous == null || blocked) mark = z
        blocked = false
        var horizontal = totals.distance
        f.fix?.takeIf { it.horizontalGood }?.let { next ->
            if (horizontal == null) horizontal = 0.0
            val prev = point
            if (prev == null) point = next
            else if (next.ns > prev.ns) {
                val run = distance(prev,next)
                if (run > 2*hypot(prev.hAcc!!,next.hAcc!!) && f.motion.still != true) {
                    horizontal = horizontal + run
                    point = next
                }
            }
        }
        totals = totals.copy(min = min(totals.min,z),max = max(totals.max,z),
            gain = totals.gain + if (changed) max(0.0,step) else 0.0,
            loss = totals.loss + if (changed) max(0.0,-step) else 0.0, distance = horizontal,
            extremeSigma = max(totals.extremeSigma,f.sigma),
            sumSigma = if (changed) hypot(totals.sumSigma,sqrt(2.0)*f.sigma) else totals.sumSigma)
    }
}
