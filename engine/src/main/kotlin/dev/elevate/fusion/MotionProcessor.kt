package dev.elevate.fusion

import dev.elevate.*
import kotlin.math.*

/** Projection on world up is independent of magnetic north. */
class MotionProcessor(private val proximityLimit: Double?) {
    private val last = mutableMapOf<String, Raw>()
    private var stepNs = -10_000_000_000L
    private var shockNs = stepNs
    private var vertical: Double? = null
    private var tilt: Double? = null
    private var filteredG: List<Double>? = null
    private var quietSince: Long? = null
    private var lastMotion = stepNs
    private var activeSince = stepNs
    private fun List<Double>.norm() = sqrt(sumOf { it * it })
    private fun vector(key: String, t: Long) = last[key]?.takeIf { t.since(it.ns) in -0.05..0.45 }
        ?.values?.takeIf { it.size >= 3 }?.take(3)?.map { it.toDouble() }

    fun accept(r: Raw) {
        val t = r.ns
        val old = last[r.type]
        if (old != null && old.ns >= t) return
        last[r.type] = r
        when (r.type) {
            "Step" -> stepNs = t
            "Steps" -> if (old != null && r.values[0] > old.values[0]) stepNs = t
            "Gyroscope" -> if ((vector(r.type,t)?.norm() ?: 0.0) > 0.12) lastMotion = t
            "Accelerometer", "Linear acceleration" -> {
                if (r.type == "Linear acceleration" && vector("Accelerometer",t) != null) return
                val acc = vector("Accelerometer",t)
                if (acc != null) {
                    val before = filteredG ?: acc
                    val alpha = 1 - exp(-t.since(old?.ns ?: t).coerceIn(0.0, 1.0) / 0.9)
                    filteredG = List(3) { before[it] + alpha * (acc[it] - before[it]) }
                }
                val rotation = listOf("Rotation","Game rotation").firstNotNullOfOrNull { key ->
                    val (x,y,z) = vector(key,t) ?: return@firstNotNullOfOrNull null
                    val w = last[key]?.values?.getOrNull(3)?.toDouble() ?: sqrt(max(0.0,1-x*x-y*y-z*z))
                    listOf(2*(x*z-w*y),2*(y*z+w*x),1-2*(x*x+y*y))
                }
                val gravity = vector("Gravity",t)
                val axis = rotation ?: gravity ?: filteredG
                val length = axis?.norm() ?: 0.0
                val up = if (length > 0.1) axis?.map { it / length } else null
                tilt = up?.let { Math.toDegrees(acos(it[2].coerceIn(-1.0,1.0))) }
                val linear = vector("Linear acceleration",t) ?: if (acc != null && up != null)
                    List(3) { acc[it] - up[it] * (gravity?.norm() ?: 9.80665) } else null
                vertical = if (linear != null && up != null) (0..2).sumOf { linear[it]*up[it] } else null
                val mag = linear?.norm() ?: return
                if (mag > 4.5) shockNs = t
                if (mag > 0.25) lastMotion = t
                if (mag > 1.1) activeSince = t
                quietSince = if (t.since(lastMotion) < 0.25 || t.since(stepNs) < 1.0) null else quietSince ?: t
            }
        }
    }

    fun read(t: Long): Motion {
        val present = listOf("Accelerometer","Linear acceleration").any { key ->
            last[key]?.let { t.since(it.ns) in -0.05..0.6 } == true
        }
        val cover = last["Proximity"]?.values?.first()?.let { it < min(5.0,proximityLimit ?: 5.0) }
        return Motion(if (present) vertical else null,
            if (present) quietSince?.let { t.since(it) > 1.2 } == true else null,
            t.since(stepNs) < 1.6 || t.since(activeSince) < 0.65, t.since(shockNs) < 1.5,
            cover, if (present) tilt else null)
    }
}
