package dev.elevate

import dev.elevate.fusion.*
import kotlin.math.*
import java.util.Random

data class Truth(val t: Double,val height: Double,val frame: Frame)
data class Scenario(
    val duration: Double = 40.0,
    val path: (Double) -> Double = { 0.0 },
    val pressure: (Double) -> Boolean = { true },
    val gps: (Double) -> Boolean = { false },
    val motion: (Double) -> Boolean = { true },
    val pressureNoise: Double = 0.012, val driftMPerMinute: Double = 0.0,
    val errors: (Double) -> Double = { 0.0 }, val gnssSigma: Double = 3.0,
    val shockHpa: (Double) -> Double = { 0.0 }, val accelBias: Double = 0.025,
    val seed: Long = 41, val hz: Int = 10
) {
    fun simulate(): Sequence<Truth> = sequence {
        val engine = FusionEngine()
        val settings = Settings(useLocation = true)
        val random = Random(seed)
        val dt = 1.0/hz
        for (i in 0..(duration*hz).toInt()) {
            val t = i*dt
            val ns = (t*1e9).roundToLong()+1_000_000_000L
            val utc = 1730000000000L+ns/1_000_000
            val h = path(t)
            fun sample(name: String, vararg values: Double) = engine.accept(Raw(ns,name,values.map { it.toFloat() },3))
            if (pressure(t)) sample("Pressure",1000*exp(-(h+driftMPerMinute*t/60)*9.80665/(287.05*288.15))+
                random.nextGaussian()*pressureNoise + shockHpa(t))
            if (motion(t)) {
                val a = ((path(t+dt)+path(t-dt)-2*h)/(dt*dt)).coerceIn(-3.0,3.0)
                sample("Gravity",0.0,0.0,9.80665)
                sample("Accelerometer",0.0,0.0,9.80665+a+accelBias+random.nextGaussian()*0.025)
            }
            if (gps(t) && i%hz == 0)
                engine.accept(Fix(ns,utc,"gps",40+t*0.00001,-71.0,100+h+random.nextGaussian()*gnssSigma+errors(t),3.0,gnssSigma,used=12,cn0=33.0))
            yield(Truth(t,h,engine.tick(ns,utc,settings)))
        }
    }
}
fun ramp(t: Double, height: Double, start: Double = 10.0, duration: Double = 10.0) =
    height*((t-start)/duration).coerceIn(0.0,1.0)

data class Metrics(val mae: Double,val rmse: Double,val peak: Double,val sd: Double,val coverage: Double) {
    companion object {
        fun evaluate(rows: List<Truth>): Metrics {
            val valid = rows.filter { it.frame.z != null }
            val err = valid.map { it.frame.z!!-it.height }
            return Metrics(err.map { abs(it) }.average(), sqrt(err.map { it*it }.average()),err.maxOf { abs(it) },
                err.sd(),valid.indices.count { abs(err[it]) <= 1.96*valid[it].frame.sigma!! }.toDouble()/err.size)
        }
    }
}
